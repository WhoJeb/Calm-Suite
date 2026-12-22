package app.calm.maps.data.driving

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One request for a published camera list. [ifNoneMatch] and [ifModifiedSince] make it conditional. */
data class FeedCall(
    val url: String,
    val postJson: String? = null,
    val ifNoneMatch: String? = null,
    val ifModifiedSince: String? = null,
)

/** The answer: 200 with a body, 304 (unchanged since the copy we have), or any other code. */
class FeedResponse(val code: Int, val body: ByteArray, val etag: String?, val lastModified: String?)

/** How the phone reaches the states' servers. Blocking; call it off the main thread. */
fun interface FeedHttp {
    /** Throws [IOException] when the server can't be reached. */
    fun execute(call: FeedCall): FeedResponse
}

/**
 * [FeedHttp] over the platform's HttpURLConnection: HTTPS only, plain timeouts, and a size cap so a wrong or hostile
 * answer can't fill the phone. No cookies, no account, no key.
 */
class UrlConnectionFeedHttp(
    private val maxBytes: Long = 30L * 1024 * 1024,
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 60_000,
    private val userAgent: String = USER_AGENT,
) : FeedHttp {
    override fun execute(call: FeedCall): FeedResponse {
        if (!call.url.startsWith("https://")) throw IOException("Camera lists are fetched over HTTPS only: ${call.url}")
        val connection = URL(call.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", "*/*")
            call.ifNoneMatch?.let { connection.setRequestProperty("If-None-Match", it) }
            call.ifModifiedSince?.let { connection.setRequestProperty("If-Modified-Since", it) }
            if (call.postJson != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(call.postJson.toByteArray()) }
            }
            val code = connection.responseCode
            // A redirect to plain HTTP would arrive here as the final URL; refuse it.
            if (!connection.url.toString().startsWith("https://")) throw IOException("Redirected off HTTPS: ${connection.url}")
            val body = if (code in 200..299) readCapped(connection) else ByteArray(0)
            return FeedResponse(code, body, connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"))
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(connection: HttpURLConnection): ByteArray {
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw IOException("Camera list larger than ${maxBytes / (1024 * 1024)} MB")
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val USER_AGENT = "CalmMaps/0.1 (personal maps app; Android)"
    }
}
