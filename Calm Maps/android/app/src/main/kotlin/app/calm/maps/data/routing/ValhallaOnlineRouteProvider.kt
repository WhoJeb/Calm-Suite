package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import kotlin.math.abs

/**
 * Routes from an online Valhalla (`POST {base}/route`), by default FOSSGIS's public instance (ADR 0007 decision 1).
 *
 * Route choices with a departure time: Valhalla's own `alternates` are asked for, but FOSSGIS sent none back when
 * `date_time` was set (sample of 2026-12-19, see the routing tests). When fewer than three come back for a single-stop
 * trip, the choices are filled with variant requests, each time-dependent: no motorways, then no tolls (ADR 0004
 * "Route choices", ADR 0007 decision 11). Every request waits its turn through one [RateLimiter] (at most one a
 * second, FOSSGIS fair use).
 *
 * TODO(core): ADR 0007 puts the request builder and the rate limiter in `:core`; they live here until `:core` has them.
 */
class ValhallaOnlineRouteProvider(
    private val settings: RoutingSettings = RoutingSettings(),
    private val limiter: RateLimiter = RateLimiter.shared,
    private val post: suspend (url: String, body: String) -> String = ::httpPost,
) : RouteProvider {

    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
        val stopNames = trip.stops.map { it.name }
        val wantChoices = choices && trip.stops.size == 1
        val first = fetch(start, trip, departure, alternates = if (wantChoices) 2 else 0, avoid = trip.avoid, stopNames)
        if (!wantChoices) return first.take(1)

        val found = first.toMutableList()
        if (trip.mode == TravelMode.DRIVING) {
            for (extra in listOf(Avoid.MOTORWAYS, Avoid.TOLLS)) {
                if (found.size >= MAX_CHOICES) break
                if (extra in trip.avoid) continue
                val variant = try {
                    fetch(start, trip, departure, alternates = 0, avoid = trip.avoid + extra, stopNames).firstOrNull()
                } catch (e: RoutingException) {
                    null // a variant that fails just isn't offered
                }
                if (variant != null && found.none { it.sameAs(variant) }) found += variant
            }
        }
        return found.sortedBy { it.durationSeconds }.take(MAX_CHOICES)
    }

    private suspend fun fetch(
        start: LatLng,
        trip: Trip,
        departure: LocalDateTime,
        alternates: Int,
        avoid: Set<Avoid>,
        stopNames: List<String?>,
    ): List<Route> {
        val body = ValhallaJson.request(start, trip, departure, alternates, avoid).toString()
        val answer = limiter.throttle { post(settings.valhallaBaseUrl.trimEnd('/') + "/route", body) }
        return ValhallaJson.routes(answer, stopNames)
    }

    companion object {
        const val MAX_CHOICES = 3

        /** Two answers are the same route when their length and time agree to within a few metres and seconds. */
        private fun Route.sameAs(other: Route) =
            abs(distanceMetres - other.distanceMetres) < 5.0 && abs(durationSeconds - other.durationSeconds) < 5.0

        private suspend fun httpPost(url: String, body: String): String = withContext(Dispatchers.IO) {
            val connection = try {
                URL(url).openConnection() as HttpURLConnection
            } catch (e: IOException) {
                throw RoutingException("Can't reach the router", e)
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
                // Valhalla answers errors as JSON too (400 with error_code), so read whichever stream has the body.
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    ?: throw RoutingException("The router answered $code")
                stream.bufferedReader().use { it.readText() }
            } catch (e: IOException) {
                throw RoutingException("Can't reach the router", e)
            } finally {
                connection.disconnect()
            }
        }
    }
}

/**
 * At most one request per [intervalMillis] across everything that shares it: a caller waits until the interval since
 * the last request has passed. The clock and the wait are injected so tests run instantly.
 */
class RateLimiter(
    private val intervalMillis: Long = 1_000,
    private val now: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var last: Long? = null

    suspend fun <T> throttle(block: suspend () -> T): T = mutex.withLock {
        last?.let { previous ->
            val waitFor = previous + intervalMillis - now()
            if (waitFor > 0) wait(waitFor)
        }
        last = now()
        block()
    }

    companion object {
        /** The one limiter every online Valhalla request shares (FOSSGIS: one request a second). */
        val shared = RateLimiter()
    }
}
