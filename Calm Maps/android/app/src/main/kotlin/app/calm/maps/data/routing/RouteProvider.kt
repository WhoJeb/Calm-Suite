package app.calm.maps.data.routing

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

    /**
     * One route for a car already under way at [start], moving towards [heading] (degrees from north; null when it is
     * stopped or that isn't known), so it isn't sent back the way it came when it could carry on.
     */
    suspend fun reroute(start: LatLng, trip: Trip, departure: LocalDateTime, heading: Double?): List<Route> =
        routes(start, trip, departure, choices = false)
}

/** A route request that failed, with a message fit to show ("No route found between these places"). */
class RoutingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The online router's address: a setting, not hard-coded (ADR 0007 decision 1; FOSSGIS asks apps not to hard-code its
 * URLs). Until a settings store exists the default is used.
 */
data class RoutingSettings(
    /** FOSSGIS's public Valhalla; fair use is at most one request a second. */
    val valhallaBaseUrl: String = DEFAULT_VALHALLA_BASE_URL,
) {
    companion object {
        const val DEFAULT_VALHALLA_BASE_URL = "https://valhalla1.openstreetmap.de"
    }
}
