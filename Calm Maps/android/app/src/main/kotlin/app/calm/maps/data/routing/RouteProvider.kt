package app.calm.maps.data.routing

import androidx.compose.runtime.staticCompositionLocalOf
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Trip
import java.time.LocalDateTime

/**
 * Where routes come from: one call turns a [Trip] and a departure time into `:core` [Route]s (ADR 0007).
 *
 * The trip's stops don't include where you are (GLOSSARY "Trip": the trip starts where you are), so the start is
 * passed in. [departure] is the trip's departure resolved to a clock time ("now" is sent as the actual time, ADR 0007
 * decision 4), in the first stop's local time.
 */
interface RouteProvider {
    /**
     * The routes for [trip] from [start], best first. With [choices], a single-stop trip may get up to three route
     * choices (ADR 0004 "Route choices"); without, or for a multi-stop trip, exactly one.
     *
     * @throws RoutingException when no route can be found or the router can't be reached.
     */
    suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean = true): List<Route>
}

/** A route request that failed, with a message fit to show ("No route found between these places"). */
class RoutingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Where the base URL for the online router lives until a settings store exists (ADR 0007: an address, not hard-coded). */
data class RoutingSettings(
    /** FOSSGIS's public Valhalla; fair use is at most one request a second. */
    val valhallaBaseUrl: String = DEFAULT_VALHALLA_BASE_URL,
) {
    companion object {
        const val DEFAULT_VALHALLA_BASE_URL = "https://valhalla1.openstreetmap.de"
    }
}

/**
 * The route provider the screens use. Defaults to [FakeRouteProvider] so the route preview and navigation screens
 * demo with no network and no GPS.
 *
 * TODO(routing): AppContainer should provide [ValhallaOnlineRouteProvider] (and later on-phone Valhalla) through
 * this local once location exists; until then the start point is the map's centre, which makes online routes
 * meaningless.
 */
val LocalRouteProvider = staticCompositionLocalOf<RouteProvider> { FakeRouteProvider() }

/**
 * Hands the route chosen on the route preview to the navigation screen. `Screen.Navigation` carries only the trip,
 * and the navigation foreground service that should own the drive (ADR 0004 decision 5) doesn't exist yet.
 *
 * TODO(navigation service): replace with the service's active trip.
 */
object ChosenRoute {
    @Volatile private var chosen: Pair<Trip, Route>? = null

    fun set(trip: Trip, route: Route) {
        chosen = trip to route
    }

    /** The route chosen for [trip], or null if another trip (or none) was chosen. */
    fun forTrip(trip: Trip): Route? = chosen?.takeIf { it.first == trip }?.second
}
