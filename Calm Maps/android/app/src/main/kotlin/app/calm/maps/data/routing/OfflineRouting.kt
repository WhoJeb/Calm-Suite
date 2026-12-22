package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.util.Collections
import java.util.WeakHashMap

/**
 * A route area on the phone that can route with no signal (ADR 0005 decisions 1 and 4): its `routes.tar`, the area
 * its city downloads cover, and when it was built.
 */
data class OfflineRouteArea(val id: String, val area: Bbox, val tarPath: String, val builtAt: Long)

/**
 * Which router answers (ADR 0007 decision 1): the phone's own, when every point of the trip (the start and every
 * stop) lies inside one route area; else online. Where route areas overlap, the newest build wins.
 */
object OfflineRouteChoice {
    fun areaFor(areas: List<OfflineRouteArea>, points: List<LatLng>): OfflineRouteArea? {
        if (points.isEmpty()) return null
        return areas.filter { a -> points.all { it in a.area } }.maxByOrNull { it.builtAt }
    }

    /** The points a route was asked for: where it starts and where each leg ends. */
    fun pointsOf(route: Route): List<LatLng> =
        listOfNotNull(route.geometry.firstOrNull()) + route.legs.mapNotNull { it.geometry.lastOrNull() }
}

/**
 * Routes on the phone from a route area's own files (ADR 0007 decision 1). The request and the answer are the very
 * JSON the online router uses ([ValhallaJson]), so this is [ValhallaOnlineRouteProvider] with its `post` swapped for
 * the on-phone router and no rate limit (nothing leaves the phone). Route choices, the no-motorways / no-tolls
 * variants and `date_time` (so timed turn bans and the time-of-week speeds) behave exactly as online.
 *
 * [call] is the open router: `call("route", body)` answers Valhalla's JSON.
 */
class ValhallaOfflineRouteProvider(private val call: suspend (action: String, body: String) -> String) : RouteProvider {
    private val delegate = ValhallaOnlineRouteProvider(
        limiter = RateLimiter(intervalMillis = 0),
        post = { _, body -> call("route", body) },
        choiceDetours = 6,
        quickDetours = 3,
    )

    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> =
        delegate.routes(start, trip, departure, choices)

    override suspend fun reroute(start: LatLng, trip: Trip, departure: LocalDateTime, heading: Double?): List<Route> =
        delegate.reroute(start, trip, departure, heading)
}

/**
 * The app's router: the phone's own when the whole trip is inside one downloaded route area, else online
 * ([OfflineRouteChoice]). If the phone can't find a path (the route would leave the downloaded area) it asks online;
 * if that fails too (no signal), the phone's own answer is the one shown.
 *
 * Reroutes go through here too, with the current time, so they work with no signal and keep timed rules.
 */
class OfflineFirstRouteProvider(
    private val areas: () -> List<OfflineRouteArea>,
    private val offline: (OfflineRouteArea) -> RouteProvider?,
    private val online: RouteProvider,
) : RouteProvider {
    /** The routes that came from the phone, so the route preview can say "Offline route". Weak: routes come and go. */
    private val fromPhone: MutableSet<Route> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> =
        phoneFirst(start, trip) { it.routes(start, trip, departure, choices) }

    override suspend fun reroute(start: LatLng, trip: Trip, departure: LocalDateTime, heading: Double?): List<Route> =
        phoneFirst(start, trip) { it.reroute(start, trip, departure, heading) }

    private suspend fun phoneFirst(start: LatLng, trip: Trip, ask: suspend (RouteProvider) -> List<Route>): List<Route> {
        val area = OfflineRouteChoice.areaFor(areas(), listOf(start) + trip.stops.map { it.position })
        val router = area?.let(offline) ?: return ask(online)
        val failure = try {
            return ask(router).onEach { fromPhone += it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoutingException) {
            e
        }
        return try {
            ask(online)
        } catch (e: RoutingException) {
            throw failure
        }
    }

    /** Whether [route] came from the phone's own router (the route preview's "Offline route" note). */
    fun isOffline(route: Route): Boolean = route in fromPhone
}

/**
 * Speed limits along a route (ADR 0008 point 5): from the phone's own route files when the route lies in one
 * downloaded route area, so the ring works with no signal; else (or if the phone has none) from online Valhalla.
 */
class OfflineFirstSpeedLimits(
    private val areas: () -> List<OfflineRouteArea>,
    private val offline: (OfflineRouteArea) -> SpeedLimitProvider?,
    private val online: SpeedLimitProvider,
) : SpeedLimitProvider {
    override suspend fun limits(route: Route, mode: TravelMode): RouteSpeedLimits {
        val area = OfflineRouteChoice.areaFor(areas(), OfflineRouteChoice.pointsOf(route))
        val fromPhone = area?.let(offline)?.limits(route, mode) ?: RouteSpeedLimits.NONE
        return if (fromPhone.stretches.isNotEmpty()) fromPhone else online.limits(route, mode)
    }
}
