package app.calm.maps.data.index.osm

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * The raw extract's download (search index and route files): stopped part-way, by the job or a dropped connection, it
 * carries on from the bytes already on disk with an HTTP `Range` request, and starts over if the file on the server has
 * changed since (a new weekly extract), rather than gluing two files together.
 */
class ResumingDownloadTest {
    private var content = Random(7).nextBytes(3_000_000)
    private var etag = "\"v1\""

    /** Where the server's latest answer started in the file. */
    @Volatile private var lastStart = -1L
    /** A one-file web server on a local socket that answers `Range` and `If-Range` as BBBike's does. */
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val serving = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            socket.use { s ->
                val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                input.readLine() ?: return@use
                val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }
                    .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
                val from = headers["range"]?.removePrefix("bytes=")?.substringBefore('-')?.toLong()
                val ifRange = headers["if-range"]
                val partial = from != null && (ifRange == null || ifRange == etag)
                val start = if (partial) from!! else 0L
                val head = buildString {
                    append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                    append("ETag: $etag\r\nAccept-Ranges: bytes\r\nConnection: close\r\n")
                    if (partial) append("Content-Range: bytes $start-${content.size - 1}/${content.size}\r\n")
                    append("Content-Length: ${content.size - start}\r\n\r\n")
                }
                lastStart = start
                val output = s.getOutputStream()
                output.write(head.toByteArray(Charsets.ISO_8859_1))
                runCatching {
                    output.write(content, start.toInt(), (content.size - start).toInt())
                    output.flush()
                }
            }
        }
    }
    private val url = "http://127.0.0.1:${server.localPort}/x.osm.pbf"
    private val dir = Files.createTempDirectory("download").toFile()
    private val out = File(dir, "x.osm.pbf")

    @After
    fun stop() = server.close()

    /** Downloads until about [fraction] of the file is in, then stops as a stopped job would. */
    private fun stopAt(fraction: Float): Boolean = OsmSearchBuilder.downloadResuming(url, out, progress = { last = it }, shouldStop = { last >= fraction })

    private var last = 0f

    @Test
    fun `a stopped download carries on from the bytes on disk`() {
        assertFalse("stopped", stopAt(0.4f))
        assertFalse(out.exists())
        val kept = File(out.path + ".part").length()
        assertTrue(kept > 0)

        assertTrue(OsmSearchBuilder.downloadResuming(url, out, progress = {}))
        assertArrayEquals(content, out.readBytes())
        assertEquals("only the rest was asked for", kept, lastStart)
    }

    @Test
    fun `a file that changed on the server since is fetched again from the start`() {
        assertFalse(stopAt(0.4f))
        content = Random(8).nextBytes(2_500_000)
        etag = "\"v2\""

        assertTrue(OsmSearchBuilder.downloadResuming(url, out, progress = {}))
        assertArrayEquals(content, out.readBytes())
    }

    @Test
    fun `a finished file isn't fetched again`() {
        assertTrue(OsmSearchBuilder.downloadResuming(url, out, progress = {}))
        lastStart = -1
        assertTrue(OsmSearchBuilder.downloadResuming(url, out, progress = {}))
        assertEquals("no request", -1L, lastStart)
    }
}
