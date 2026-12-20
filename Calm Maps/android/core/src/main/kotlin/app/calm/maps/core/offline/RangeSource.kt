package app.calm.maps.core.offline

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Somewhere bytes of a PMTiles archive can be read from by position: a remote build or a file. Blocking. */
fun interface RangeSource {
    /**
     * [length] bytes from [offset], or fewer if the archive ends first. Throws [IOException] when the source can't
     * be reached (no signal, a timeout, an error answer).
     */
    fun read(offset: Long, length: Long): ByteArray
}

/**
 * A remote archive read by HTTP range requests over HTTPS (the Protomaps daily build, ADR 0005 decision 2.1).
 * Each read is one `Range: bytes=a-b` request; the server must answer 206 with exactly those bytes.
 * Plain `HttpURLConnection`, so it runs the same on the phone and in a JVM tool on the Mac.
 */
class HttpRangeSource(
    private val url: String,
    private val userAgent: String = USER_AGENT,
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 60_000,
) : RangeSource {
    init {
        require(url.startsWith("https://")) { "Map builds are read over HTTPS only: $url" }
    }

    override fun read(offset: Long, length: Long): ByteArray {
        require(offset >= 0 && length > 0) { "bad range $offset+$length" }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Range", "bytes=$offset-${offset + length - 1}")
            // Byte ranges of a compressed transfer would be meaningless.
            connection.setRequestProperty("Accept-Encoding", "identity")
            val code = connection.responseCode
            if (!connection.url.toString().startsWith("https://")) throw IOException("Redirected off HTTPS: ${connection.url}")
            if (code == 416) return ByteArray(0)
            if (code == 404 || code == 410) throw SourceGone(url)
            if (code != 206) throw IOException("Map build answered $code to a range request")
            val out = ByteArrayOutputStream(length.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > length) throw IOException("Map build sent more than the $length bytes asked for")
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** Names the app only, no personal details. */
        const val USER_AGENT = "CalmMaps/0.1 (personal offline maps; Android)"
    }
}

/**
 * The archive isn't on the server any more (404 or 410): a dated Protomaps daily build is deleted after about a week.
 * An [IOException], so callers that only retry still do; a download that knows better plans again against a build that
 * is there.
 */
class SourceGone(url: String) : IOException("$url is no longer on the server")

/** A PMTiles archive on disk, for checking a finished download. */
class FileRangeSource(private val file: java.io.File) : RangeSource {
    override fun read(offset: Long, length: Long): ByteArray = java.io.RandomAccessFile(file, "r").use { f ->
        if (offset >= f.length()) return ByteArray(0)
        val n = minOf(length, f.length() - offset).toInt()
        ByteArray(n).also { f.seek(offset); f.readFully(it) }
    }
}
