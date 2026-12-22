package app.calm.maps.data.index.gnaf

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream

/** Bytes that can be read from any offset: a file on disk, or a web file whose host answers HTTP `Range` requests. */
interface ByteRanges {
    val length: Long

    /** Bytes `from` up to `toExclusive`. */
    fun open(from: Long, toExclusive: Long): InputStream
}

class FileRanges(private val file: File) : ByteRanges {
    override val length: Long get() = file.length()

    override fun open(from: Long, toExclusive: Long): InputStream {
        val raf = RandomAccessFile(file, "r")
        raf.seek(from)
        var left = toExclusive - from
        return object : InputStream() {
            override fun read(): Int = if (left <= 0) -1 else raf.read().also { if (it >= 0) left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = raf.read(b, off, minOf(len.toLong(), left).toInt())
                if (n > 0) left -= n
                return n
            }
            override fun close() = raf.close()
        }
    }
}

/** A web file read by `Range` requests. [probe] says whether the host supports them, and how big the file is. */
class HttpRanges(private val url: String, override val length: Long, private val userAgent: String) : ByteRanges {
    /** A long range read that picks up where it stopped when the connection drops (up to [RETRIES] times). */
    override fun open(from: Long, toExclusive: Long): InputStream = object : InputStream() {
        private var pos = from
        private var stream: InputStream? = null
        private var retries = 0

        private fun current(): InputStream = stream ?: connect(pos, toExclusive).also { stream = it }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= toExclusive) return -1
            while (true) {
                try {
                    val n = current().read(b, off, minOf(len.toLong(), toExclusive - pos).toInt())
                    if (n < 0) throw EOFException("Range ended early at $pos")
                    pos += n
                    return n
                } catch (e: IOException) {
                    runCatching { stream?.close() }
                    stream = null
                    if (++retries > RETRIES) throw e
                    Thread.sleep(1_000L * retries)
                }
            }
        }

        override fun close() {
            runCatching { stream?.close() }
        }
    }

    private fun connect(from: Long, toExclusive: Long): InputStream {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        c.setRequestProperty("User-Agent", userAgent)
        c.setRequestProperty("Range", "bytes=$from-${toExclusive - 1}")
        if (c.responseCode != HttpURLConnection.HTTP_PARTIAL) {
            c.disconnect()
            throw IOException("Range request answered ${c.responseCode}")
        }
        return c.inputStream
    }

    companion object {
        private const val TIMEOUT_MS = 30_000
        private const val RETRIES = 5

        /** The file's size if its host answers a one-byte `Range` request with 206; null if it doesn't. */
        fun probe(url: String, userAgent: String): HttpRanges? {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Range", "bytes=0-0")
            return try {
                if (c.responseCode != HttpURLConnection.HTTP_PARTIAL) return null
                // Content-Range: bytes 0-0/1729231216
                val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: return null
                HttpRanges(c.url.toString(), total, userAgent)
            } finally {
                c.disconnect()
            }
        }
    }
}

/** One file inside a zip, as its central directory lists it. */
data class ZipEntryInfo(val name: String, val method: Int, val compressedSize: Long, val size: Long, val localHeaderOffset: Long)

/**
 * Reads a zip's central directory from its end, then opens only the entries asked for, each by one range read. This
 * is how the phone takes one state's files out of G-NAF's national zip (about 1.7 GB) without downloading the rest
 * (ADR 0005 decision 5). Zip64 is read too.
 */
class RangedZip(private val bytes: ByteRanges) {
    val entries: List<ZipEntryInfo> by lazy { readCentralDirectory() }

    fun open(entry: ZipEntryInfo): InputStream {
        val dataStart = dataStart(entry)
        return unpack(entry, bytes.open(dataStart, dataStart + entry.compressedSize))
    }

    /**
     * Saves [entry]'s stored (compressed) bytes into [to], carrying on from what [to] already holds, so an entry cut off
     * by a dropped connection or a stopped job is finished where it stopped rather than fetched again. Returns true once
     * [to] holds the whole entry, false if [shouldStop] stopped it first; a dropped connection is thrown as an
     * [IOException] (with [HttpRanges], after its own retries). Read it with [openSaved].
     */
    fun save(entry: ZipEntryInfo, to: File, shouldStop: () -> Boolean = { false }): Boolean {
        val have = if (to.isFile) to.length() else 0L
        if (have > entry.compressedSize) to.delete()
        val from = if (have > entry.compressedSize) 0L else have
        if (from == entry.compressedSize) return true
        val dataStart = dataStart(entry)
        bytes.open(dataStart + from, dataStart + entry.compressedSize).use { input ->
            FileOutputStream(to, from > 0).use { output ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    if (shouldStop()) return false
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                }
            }
        }
        if (to.length() != entry.compressedSize) throw IOException("${entry.name} ended early at ${to.length()} of ${entry.compressedSize} bytes")
        return true
    }

    /** [entry]'s contents from a file [save] finished. */
    fun openSaved(entry: ZipEntryInfo, file: File): InputStream = unpack(entry, file.inputStream().buffered(BUFFER))

    /** Where [entry]'s stored bytes start: after its local header, whose name and extra field may differ from the central directory's. */
    private fun dataStart(entry: ZipEntryInfo): Long {
        val header = bytes.open(entry.localHeaderOffset, entry.localHeaderOffset + LOCAL_HEADER).use { it.readExactly(LOCAL_HEADER) }
        require(u32(header, 0) == LOCAL_SIG) { "Not a zip entry: ${entry.name}" }
        return entry.localHeaderOffset + LOCAL_HEADER + u16(header, 26) + u16(header, 28)
    }

    private fun unpack(entry: ZipEntryInfo, raw: InputStream): InputStream = when (entry.method) {
        0 -> raw
        8 -> InflaterInputStream(raw, Inflater(true), BUFFER)
        else -> {
            raw.close()
            throw IOException("Unsupported zip method ${entry.method} for ${entry.name}")
        }
    }

    private fun readCentralDirectory(): List<ZipEntryInfo> {
        val tailLength = minOf(bytes.length, 0xFFFFL + 22 + 20)
        val tailStart = bytes.length - tailLength
        val tail = bytes.open(tailStart, bytes.length).use { it.readExactly(tailLength.toInt()) }
        val eocd = (tail.size - 22 downTo 0).firstOrNull { u32(tail, it) == EOCD_SIG } ?: throw IOException("No zip end record")
        var count = u16(tail, eocd + 10).toLong()
        var cdSize = u32(tail, eocd + 12)
        var cdOffset = u32(tail, eocd + 16)
        if (cdOffset == 0xFFFFFFFFL || count == 0xFFFFL || cdSize == 0xFFFFFFFFL) {
            val locator = eocd - 20
            require(locator >= 0 && u32(tail, locator) == ZIP64_LOCATOR_SIG) { "Zip64 locator missing" }
            val z64Offset = u64(tail, locator + 8)
            val z64 = bytes.open(z64Offset, z64Offset + 56).use { it.readExactly(56) }
            require(u32(z64, 0) == ZIP64_EOCD_SIG) { "Zip64 end record missing" }
            count = u64(z64, 32)
            cdSize = u64(z64, 40)
            cdOffset = u64(z64, 48)
        }
        val cd = bytes.open(cdOffset, cdOffset + cdSize).use { it.readExactly(cdSize.toInt()) }
        val out = ArrayList<ZipEntryInfo>(count.toInt())
        var p = 0
        while (p + 46 <= cd.size && u32(cd, p) == CENTRAL_SIG) {
            val method = u16(cd, p + 10)
            var csize = u32(cd, p + 20)
            var usize = u32(cd, p + 24)
            val nameLen = u16(cd, p + 28)
            val extraLen = u16(cd, p + 30)
            val commentLen = u16(cd, p + 32)
            var offset = u32(cd, p + 42)
            val name = String(cd, p + 46, nameLen, Charsets.UTF_8)
            // Zip64 extra field: the values that overflowed, in this order.
            var e = p + 46 + nameLen
            val extraEnd = e + extraLen
            while (e + 4 <= extraEnd) {
                val id = u16(cd, e)
                val len = u16(cd, e + 2)
                if (id == 0x0001) {
                    var q = e + 4
                    if (usize == 0xFFFFFFFFL) { usize = u64(cd, q); q += 8 }
                    if (csize == 0xFFFFFFFFL) { csize = u64(cd, q); q += 8 }
                    if (offset == 0xFFFFFFFFL) { offset = u64(cd, q) }
                }
                e += 4 + len
            }
            out += ZipEntryInfo(name, method, csize, usize, offset)
            p += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    companion object {
        private const val LOCAL_SIG = 0x04034b50L
        private const val CENTRAL_SIG = 0x02014b50L
        private const val EOCD_SIG = 0x06054b50L
        private const val ZIP64_LOCATOR_SIG = 0x07064b50L
        private const val ZIP64_EOCD_SIG = 0x06064b50L
        private const val LOCAL_HEADER = 30
        private const val BUFFER = 64 * 1024

        private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        private fun u32(b: ByteArray, i: Int): Long = (u16(b, i).toLong()) or (u16(b, i + 2).toLong() shl 16)
        private fun u64(b: ByteArray, i: Int): Long = u32(b, i) or (u32(b, i + 4) shl 32)
    }
}

private fun InputStream.readExactly(n: Int): ByteArray {
    val out = ByteArray(n)
    var got = 0
    while (got < n) {
        val r = read(out, got, n - got)
        if (r < 0) throw EOFException("Wanted $n bytes, got $got")
        got += r
    }
    return out
}

/**
 * Hands each wanted entry of a zip to [use], from whichever source works: a [RangedZip] reads only those entries; a
 * plain stream (the host doesn't do ranges) is read start to end with [ZipInputStream], skipping the rest.
 */
object ZipWalk {
    fun ranged(zip: RangedZip, wanted: (String) -> Boolean, use: (name: String, size: Long, stream: InputStream) -> Unit) {
        for (e in zip.entries.filter { !it.name.endsWith("/") && wanted(it.name) }) {
            zip.open(e).use { use(e.name, e.size, it) }
        }
    }

    /**
     * Like [ranged], but each entry is first saved into [dir] ([RangedZip.save], resuming what an earlier run left
     * there) and read from disk, then deleted. A stop or a dropped connection costs only the bytes since the last
     * one written, and an entry cut off while it was being used is used again without fetching it. [checkStopped] is
     * called as bytes arrive and stops the walk by throwing.
     */
    fun rangedViaDisk(
        zip: RangedZip,
        dir: File,
        wanted: (String) -> Boolean,
        checkStopped: () -> Unit,
        use: (name: String, size: Long, stream: InputStream) -> Unit,
    ) {
        dir.mkdirs()
        for (e in zip.entries.filter { !it.name.endsWith("/") && wanted(it.name) }) {
            val saved = File(dir, e.name.substringAfterLast('/') + ".z")
            zip.save(e, saved) { checkStopped(); false }
            zip.openSaved(e, saved).use { use(e.name, e.size, it) }
            saved.delete()
        }
    }

    fun streamed(input: InputStream, wanted: (String) -> Boolean, use: (name: String, size: Long, stream: InputStream) -> Unit) {
        ZipInputStream(input.buffered(1 shl 16)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && wanted(e.name)) use(e.name, e.size, NoClose(z))
                z.closeEntry()
            }
        }
    }

    private class NoClose(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }
}

/** Reads a small stream whole (authority tables, the CKAN answer). */
internal fun InputStream.readAllText(): String {
    val out = ByteArrayOutputStream()
    copyTo(out)
    return out.toString(Charsets.UTF_8.name())
}
