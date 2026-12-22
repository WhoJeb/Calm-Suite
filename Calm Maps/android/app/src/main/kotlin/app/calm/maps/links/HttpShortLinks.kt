package app.calm.maps.links

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * One hop of a short link over the network: a GET that doesn't follow redirects, sends no cookies and a User-Agent
 * naming only the app, and reads the `Location` header without reading the page.
 */
object HttpShortLinks {
    private const val TIMEOUT_MS = 8_000

    fun expander(userAgent: String) = ShortLinks { url -> location(url, userAgent) }

    suspend fun location(url: String, userAgent: String): String? = withContext(Dispatchers.IO) {
        val connection = try {
            URL(url).openConnection() as? HttpURLConnection ?: return@withContext null
        } catch (e: IOException) {
            return@withContext null
        } catch (e: IllegalArgumentException) {
            return@withContext null
        }
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", "text/html")
            if (connection.responseCode !in 300..399) return@withContext null
            connection.getHeaderField("Location")?.let { URL(URL(url), it).toString() }
        } catch (e: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
