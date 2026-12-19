package app.calm.maps.core.offline

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** PMTiles v3 compression codes (header bytes 97 and 98). Only none and gzip can be read or written here. */
enum class Compression(val code: Int) {
    UNKNOWN(0), NONE(1), GZIP(2), BROTLI(3), ZSTD(4);

    fun compress(bytes: ByteArray): ByteArray = when (this) {
        NONE -> bytes
        GZIP -> ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        else -> throw MalformedArchive("Can't write $name-compressed directories")
    }

    fun decompress(bytes: ByteArray): ByteArray = when (this) {
        NONE -> bytes
        GZIP -> GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        else -> throw MalformedArchive("Can't read $name-compressed directories")
    }

    companion object {
        fun of(code: Int): Compression = entries.firstOrNull { it.code == code } ?: throw MalformedArchive("Unknown compression $code")
    }
}

/**
 * One directory entry. A tile entry says [runLength] tiles from [tileId] on all have the bytes at [offset] (from the
 * start of the tile data) for [length]. With [runLength] 0 it points at a leaf directory instead, at [offset] from the
 * start of the leaf directories, holding the entries from [tileId] up to the next entry's.
 */
data class Entry(val tileId: Long, val offset: Long, val length: Int, val runLength: Int) {
    val isLeaf: Boolean get() = runLength == 0

    /** One past the last tile ID this tile entry covers. */
    val endId: Long get() = tileId + runLength
}

/** A directory's bytes, as the PMTiles v3 spec lays them out: columns of varints, then the archive's compression. */
object Directory {
    fun encode(entries: List<Entry>, compression: Compression): ByteArray {
        val out = ByteArrayOutputStream(entries.size * 6 + 8)
        Varint.write(out, entries.size.toLong())
        var lastId = 0L
        for (e in entries) {
            Varint.write(out, e.tileId - lastId)
            lastId = e.tileId
        }
        for (e in entries) Varint.write(out, e.runLength.toLong())
        for (e in entries) Varint.write(out, e.length.toLong())
        for ((i, e) in entries.withIndex()) {
            val follows = i > 0 && e.offset == entries[i - 1].offset + entries[i - 1].length
            Varint.write(out, if (follows) 0 else e.offset + 1)
        }
        return compression.compress(out.toByteArray())
    }

    fun decode(bytes: ByteArray, compression: Compression): List<Entry> {
        val reader = Varint.Reader(compression.decompress(bytes))
        val count = reader.next()
        if (count < 0 || count > Int.MAX_VALUE) throw MalformedArchive("Directory claims $count entries")
        val n = count.toInt()
        val ids = LongArray(n)
        var lastId = 0L
        for (i in 0 until n) {
            lastId += reader.next()
            ids[i] = lastId
        }
        val runs = IntArray(n) { reader.next().toInt() }
        val lengths = IntArray(n) { reader.next().toInt() }
        val offsets = LongArray(n)
        for (i in 0 until n) {
            val v = reader.next()
            offsets[i] = if (v == 0L) {
                if (i == 0) throw MalformedArchive("First directory entry has no offset")
                offsets[i - 1] + lengths[i - 1]
            } else v - 1
        }
        return List(n) { Entry(ids[it], offsets[it], lengths[it], runs[it]) }
    }
}
