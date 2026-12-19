package app.calm.maps.data.routing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Posting JSON to an online Valhalla, with failures turned into calm messages fit for the route preview
 * ([RoutingFailure]). Every caller goes through the shared [RateLimiter] first.
 */
object ValhallaHttp {
    suspend fun post(url: String, body: String): String = withContext(Dispatchers.IO) {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw RoutingException(RoutingFailure.NO_SIGNAL, e)
        }
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("User-Agent", "CalmMaps/0.1 (personal Android app)")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code == 429) throw RoutingException(RoutingFailure.BUSY)
            if (code >= 500) throw RoutingException(RoutingFailure.DOWN)
            // Valhalla answers its own errors as JSON too (400 with error_code), so read whichever stream has the body.
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                ?: throw RoutingException(RoutingFailure.DOWN)
            stream.bufferedReader().use { it.readText() }
        } catch (e: RoutingException) {
            throw e
        } catch (e: IOException) {
            throw RoutingException(RoutingFailure.forIo(e), e)
        } finally {
            connection.disconnect()
        }
    }
}

/** The calm words for a router that can't be used right now. */
object RoutingFailure {
    /** No network at all (ADR 0007 decision 1's wording, as no trip is in a downloaded city yet). */
    const val NO_SIGNAL = "No signal, and this trip isn't in a downloaded city. Try again when you have signal."
    const val SLOW = "The router is taking a while to answer. Try again in a moment."
    const val DOWN = "The router isn't answering just now. Try again in a moment."
    const val BUSY = "The router is busy. Try again in a moment."

    /** The phone's own router couldn't open a downloaded city's route files (it falls back to online). */
    const val OFFLINE_UNAVAILABLE = "This city's route files couldn't be opened. Updating the city builds them again."

    fun forIo(e: IOException): String = when (e) {
        is UnknownHostException, is ConnectException -> NO_SIGNAL
        is SocketTimeoutException -> SLOW
        is SSLException -> DOWN
        else -> NO_SIGNAL
    }
}
