package app.calm.maps.data.routing

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.CrossingTurns
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.ViaPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import kotlin.math.abs

/**
 * Routes from an online Valhalla (`POST {base}/route`), by default FOSSGIS's public instance (ADR 0007 decision 1).
 *
 * Route choices with a departure time: Valhalla's own `alternates` are asked for, but FOSSGIS sent none back when
 * `date_time` was set (sample of 2026-12-19, see the routing tests). When fewer than three come back for a single-stop
 * trip, the choices are filled with variant requests, each time-dependent: no motorways, then no tolls (ADR 0004
 * "Route choices", ADR 0007 decision 11).
 *
 * With [Avoid.RIGHT_TURNS], the best route's right turns across traffic and U-turns are each tried again by going
 * around the block ([CrossingTurns]), at most [choiceDetours] times when choosing a route and [quickDetours] otherwise; a
 * way around is kept only when it is worth its extra time. Every request waits its turn through one [RateLimiter] (at most one a
 * second, FOSSGIS fair use).
 *
 * TODO(core): ADR 0007 puts the request builder and the rate limiter in `:core`; they live here until `:core` has them.
 */
class ValhallaOnlineRouteProvider(
    private val settings: RoutingSettings = RoutingSettings(),
    private val limiter: RateLimiter = RateLimiter.shared,
    private val post: suspend (url: String, body: String) -> String = ValhallaHttp::post,
    private val choiceDetours: Int = 2,
    private val quickDetours: Int = 0,
) : RouteProvider {

    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
        val stopNames = trip.stops.map { it.name }
        val wantChoices = choices && trip.stops.size == 1
        val first = fetch(start, trip, departure, alternates = if (wantChoices) 2 else 0, avoid = trip.avoid, stopNames)
        val best = first.firstOrNull()?.let { aroundTheBlock(it, start, trip, departure, null, stopNames, if (choices) choiceDetours else quickDetours) }
        if (!wantChoices) return listOfNotNull(best)

        val found = first.toMutableList()
        if (best != null && found.none { it.sameAs(best) }) found.add(1, best)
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
        // The way around the block sits second, so it stays among the choices however slow it is.
        return found.take(MAX_CHOICES).sortedBy { it.durationSeconds }
    }

    override suspend fun reroute(start: LatLng, trip: Trip, departure: LocalDateTime, heading: Double?): List<Route> {
        val stopNames = trip.stops.map { it.name }
        val first = fetch(start, trip, departure, 0, trip.avoid, stopNames, heading).firstOrNull() ?: return emptyList()
        // The car is moving and waiting for this: one more try at most online, and only for a U-turn.
        val tries = if (quickDetours > 0) quickDetours else if (CrossingTurns.of(first).any { it.uTurn }) 1 else 0
        return listOf(aroundTheBlock(first, start, trip, departure, heading, stopNames, tries))
    }

    /** [route], or a better one that goes around the block instead of some of its turns across traffic. */
    private suspend fun aroundTheBlock(
        route: Route,
        start: LatLng,
        trip: Trip,
        departure: LocalDateTime,
        heading: Double?,
        stopNames: List<String?>,
        tries: Int,
    ): Route {
        if (Avoid.RIGHT_TURNS !in trip.avoid || trip.mode != TravelMode.DRIVING) return route
        var best = route
        var vias = emptyList<Pair<Int, ViaPoint>>()
        val tried = mutableSetOf<LatLng>()
        repeat(tries) {
            val turn = CrossingTurns.of(best).filter { it.via != null && it.location !in tried }
                .minByOrNull { if (it.uTurn) 0 else 1 } ?: return best
            tried += turn.location
            // In driving order: a via tried after another on the same leg may come before it.
            val with = (vias + (turn.legIndex to turn.via!!)).sortedBy { (leg, via) -> alongOf(best, leg, via) }
            val candidate = try {
                fetch(start, trip, departure, 0, trip.avoid, stopNames, heading, with).firstOrNull()
            } catch (e: RoutingException) {
                null // no way around there
            }
            if (candidate != null && candidate.legs.size == route.legs.size && CrossingTurns.isBetter(candidate, best, route.durationSeconds)) {
                best = candidate
                vias = with
            }
        }
        return best
    }

    /** Which point of [route]'s leg a via is nearest, for putting vias in driving order. */
    private fun alongOf(route: Route, leg: Int, via: ViaPoint): Int {
        val shape = route.legs[leg].geometry
        return shape.indices.minByOrNull { Geo.distanceMetres(shape[it], via.point) } ?: 0
    }

    private suspend fun fetch(
        start: LatLng,
        trip: Trip,
        departure: LocalDateTime,
        alternates: Int,
        avoid: Set<Avoid>,
        stopNames: List<String?>,
        heading: Double? = null,
        vias: List<Pair<Int, ViaPoint>> = emptyList(),
    ): List<Route> {
        val body = ValhallaJson.request(start, trip, departure, alternates, avoid, heading, vias).toString()
        val answer = limiter.throttle { post(settings.valhallaBaseUrl.trimEnd('/') + "/route", body) }
        // A long route's answer is a lot of JSON and shape to read: not on the main thread (the route preview asks here).
        return withContext(Dispatchers.Default) { ValhallaJson.routes(answer, stopNames) }
    }

    companion object {
        const val MAX_CHOICES = 3

        /** Two answers are the same route when their length and time agree to within a few metres and seconds. */
        private fun Route.sameAs(other: Route) =
            abs(distanceMetres - other.distanceMetres) < 5.0 && abs(durationSeconds - other.durationSeconds) < 5.0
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
