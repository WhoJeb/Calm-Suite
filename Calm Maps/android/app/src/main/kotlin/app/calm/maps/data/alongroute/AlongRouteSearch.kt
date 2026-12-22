package app.calm.maps.data.alongroute

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.core.trip.AlongRoute
import app.calm.maps.core.trip.AlongRoutePlace
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.routing.RouteProvider
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.search.CandidateSource
import app.calm.maps.data.search.OnlineStatus
import app.calm.maps.data.search.OnlineUnavailable
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDateTime

/** What one search along the route found. */
data class AlongRouteOutcome(
    val text: String,
    val results: List<AlongRoutePlace>,
    /** Whether Photon was asked for the stretches outside city downloads, and whether it answered. */
    val online: OnlineStatus = OnlineStatus.NOT_ASKED,
)

/**
 * Search along the route (spec "Search along the route"): candidates from the layers, kept to a corridor around the
 * road ahead and ranked by the minutes they add by `:core`'s [AlongRoute].
 *
 * - **Own places** are asked once.
 * - **The on-phone index** is asked around points every [SAMPLE_SPACING_METRES] along the road ahead (its category
 *   search is a ring of grid cells around a point, nearest first), at most [MAX_SAMPLES] points.
 * - **Photon** is asked only for the stretches no city download [covers]: one box per fixed chunk of the route, at most
 *   [MAX_ONLINE_BOXES] per search, cached and spaced by [PhotonAlongRoute].
 *
 * `:core`'s [Search.rank] gates the candidates (category, brand, words, "with a toilet") and merges duplicates from
 * different layers; [AlongRoute.find] then measures and orders them. [refine] can check the best few with a real
 * route each.
 */
class AlongRouteSearch(
    private val search: Search,
    private val ownPlaces: CandidateSource,
    private val index: CandidateSource,
    private val covers: (LatLng) -> Boolean,
    private val online: PhotonAlongRoute?,
    private val routes: RouteProvider?,
) {
    /**
     * Places for [text] along [route] ahead of [progressMetres] (route-shape metres). [limitAt] gives the speed limit at
     * a distance along the shape, when known, which widens the corridor on highways.
     */
    suspend fun find(
        text: String,
        route: Route,
        progressMetres: Double,
        now: Instant,
        limitAt: (Double) -> Int? = { null },
        lookAheadMetres: Double = AlongRoute.LOOK_AHEAD_METRES,
    ): AlongRouteOutcome {
        val trimmed = text.trim()
        val query = search.parse(trimmed)
        if (query.isEmpty || route.geometry.size < 2) return AlongRouteOutcome(trimmed, emptyList())

        val ahead = minOf(lookAheadMetres, AlongRoute.shapeLength(route.geometry) - progressMetres).coerceAtLeast(0.0)
        val spacing = maxOf(SAMPLE_SPACING_METRES, ahead / MAX_SAMPLES)
        val samples = AlongRoute.samplePoints(route.geometry, progressMetres, lookAheadMetres, spacing)
        val car = samples.first()

        val candidates = ArrayList<Candidate>()
        candidates += ownPlaces.find(query, car)
        for (point in samples) candidates += index.find(query, point)

        var status = OnlineStatus.NOT_ASKED
        val uncovered = samples.filterNot(covers)
        if (online != null && uncovered.isNotEmpty()) {
            val boxes = AlongRoute.searchBoxes(
                route.geometry, progressMetres, lookAheadMetres,
                chunkMetres = ONLINE_CHUNK_METRES, marginMetres = AlongRoute.HIGHWAY_CORRIDOR_METRES,
                maxBoxes = Int.MAX_VALUE,
            ).filter { box -> uncovered.any { it in box } }.take(MAX_ONLINE_BOXES)
            status = OnlineStatus.ANSWERED
            for (box in boxes) {
                try {
                    candidates += online.find(query, box).map { Candidate(it, SearchLayer.ONLINE) }
                } catch (_: OnlineUnavailable) {
                    status = OnlineStatus.UNAVAILABLE
                    break
                }
            }
        }

        val places = search.rank(query, candidates, car, now).map { it.place }
        return AlongRouteOutcome(trimmed, AlongRoute.find(route, progressMetres, places, limitAt, lookAheadMetres), status)
    }

    /**
     * The best [AlongRoute.REFINE_TOP] of [results] checked with the router: the trip from [here] through each place to
     * the stops ahead, against the trip without it, one request each through the router's own limiter. [routeStops] are
     * the stops [route]'s legs end at; [trip] gives the travel mode and what to avoid. A place the router can't answer
     * for keeps its modelled minutes. The list comes back re-ordered.
     */
    suspend fun refine(
        results: List<AlongRoutePlace>,
        here: LatLng,
        route: Route,
        routeStops: List<Stop>,
        progressMetres: Double,
        trip: Trip,
        departure: LocalDateTime,
    ): List<AlongRoutePlace> {
        val router = routes ?: return results
        if (results.isEmpty() || routeStops.size != route.legs.size) return results
        val ahead = AlongRoute.stopsAhead(route, routeStops, progressMetres)
        if (ahead.isEmpty()) return results
        val baseline = durationOf(router, here, trip.copy(stops = ahead, departure = null), departure) ?: return results
        val refined = results.mapIndexed { i, result ->
            if (i >= AlongRoute.REFINE_TOP) return@mapIndexed result
            val via = trip.copy(stops = AlongRoute.stopsWith(route, routeStops, progressMetres, result), departure = null)
            val with = durationOf(router, here, via, departure) ?: return@mapIndexed result
            result.copy(detourSeconds = (with - baseline).coerceAtLeast(0.0) + AlongRoute.TURN_IN_SECONDS, refined = true)
        }
        return refined.sortedWith(AlongRoute.ORDER)
    }

    private suspend fun durationOf(router: RouteProvider, here: LatLng, trip: Trip, departure: LocalDateTime): Double? = try {
        router.routes(here, trip, departure, choices = false).firstOrNull()?.durationSeconds
    } catch (e: CancellationException) {
        throw e
    } catch (_: RoutingException) {
        null
    }

    companion object {
        /** How often along the road ahead the on-phone index is asked. */
        const val SAMPLE_SPACING_METRES = 1_500.0

        /** At most this many index lookups per search; a longer look-ahead spaces them out. */
        const val MAX_SAMPLES = 60

        /** The length of route one Photon box covers. */
        const val ONLINE_CHUNK_METRES = 15_000.0

        /** At most this many Photon requests per search (fair use). */
        const val MAX_ONLINE_BOXES = 4
    }
}
