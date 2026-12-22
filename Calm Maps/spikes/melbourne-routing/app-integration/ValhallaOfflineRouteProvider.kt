// SPIKE ONLY: not compiled into the app (it lives outside Calm Maps/android). Shows how RouteProvider would be backed
// by Valhalla running on the phone, through valhalla-mobile's raw JSON entry point. To try it, add
// `implementation("io.github.rallista:valhalla-mobile:<version>")` to :app and copy this file into data/routing/.
package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Trip
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.ValhallaException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.time.LocalDateTime

/**
 * Routes from a city download's own route files, on the phone (ADR 0005 decision 6, ADR 0007 decision 1).
 *
 * The request and the answer are the very same JSON the online router uses: [ValhallaJson.request] builds it and
 * [ValhallaJson.routes] reads Valhalla's native answer, so this is only a different `post`. Route choices, the
 * no-motorways / no-tolls variants and `date_time` all come from [ValhallaOnlineRouteProvider] unchanged; the rate
 * limiter is switched off because nothing leaves the phone.
 *
 * [configPath] is the city download's `valhalla.json`, whose `mjolnir.tile_extract` points at that city's
 * `routes.tar` and `mjolnir.timezone` at the bundled `tz.sqlite`. One native actor is held per city download and
 * reused (valhalla-mobile opens the tar once per actor).
 */
class ValhallaOfflineRouteProvider(configPath: String) : RouteProvider, Closeable {
    private val valhalla = Valhalla(configPath)

    private val delegate = ValhallaOnlineRouteProvider(
        limiter = RateLimiter(intervalMillis = 0),
        post = { _, body ->
            withContext(Dispatchers.Default) {
                try {
                    valhalla.routeRaw(body)
                } catch (e: ValhallaException) {
                    // valhalla-mobile 0.6 reports engine errors as "ValhallaError(code=442, ...)"; hand that back as the
                    // error envelope the online router sends, so ValhallaJson maps 442 etc. to "No route found".
                    val code = CODE.find(e.message.orEmpty())?.groupValues?.get(1) ?: "0"
                    """{"error_code":$code,"error":${quote(e.message)}}"""
                }
            }
        },
    )

    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> =
        delegate.routes(start, trip, departure, choices)

    override fun close() = valhalla.close()

    private companion object {
        val CODE = Regex("""code=(\d+)""")
        fun quote(s: String?) = "\"" + (s ?: "error").replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
