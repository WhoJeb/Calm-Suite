package app.calm.maps.core.trip

import app.calm.maps.core.driving.formatAlertDistance
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.geo.projectOntoRoute
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A place found along the route ahead (spec "Search along the route").
 *
 * @property aheadMetres how far along the route from the car to where the place leaves it (route-shape metres).
 * @property offRouteMetres how far the place is to the side of the route, in a straight line.
 * @property detourSeconds the time the place adds to the trip: from [AlongRoute.detourSeconds], or from the router
 *   once [refined].
 */
data class AlongRoutePlace(
    val place: Place,
    val aheadMetres: Double,
    val offRouteMetres: Double,
    val detourSeconds: Double,
    val refined: Boolean = false,
) {
    val detourMinutes: Int get() = AlongRoute.minutes(detourSeconds)
}

/**
 * Finding places along the road ahead rather than around a point: "servo", "toilets" or "coffee" within a corridor
 * either side of the route, ranked by the minutes each adds (spec "More features to plan in", ADR 0006 search layers).
 *
 * The detour model is deliberately simple: leaving the route, reaching the place and coming back is twice the
 * straight-line distance off the route, stretched by [ROAD_FACTOR] because side roads aren't straight, at side-road
 * speed, plus [TURN_IN_SECONDS] for slowing, turning in and pulling out. The app may refine the best few with a real
 * route each. Every number is a named constant, to tune on real drives.
 *
 * Distances along the route are route-shape metres, as the drive's progress is.
 */
object AlongRoute {
    /** Half-width of the corridor in town. */
    const val TOWN_CORRIDOR_METRES = 500.0

    /** Half-width of the corridor on highways, where a roadhouse a couple of kilometres off is still worth it. */
    const val HIGHWAY_CORRIDOR_METRES = 2_000.0

    /** A known limit at or above this means a highway. */
    const val HIGHWAY_LIMIT_KMH = 80

    /** With no limit known, a stretch with this much road between manoeuvres counts as a highway. */
    const val HIGHWAY_TURN_GAP_METRES = 3_000.0

    /** How far ahead to look by default. */
    const val LOOK_AHEAD_METRES = 100_000.0

    /** Side roads are longer than the straight line. */
    const val ROAD_FACTOR = 1.4

    /** Side-street speed in town (30 km/h). */
    const val TOWN_SIDE_ROAD_MPS = 30.0 / 3.6

    /** Off a highway the side roads are faster (60 km/h). */
    const val HIGHWAY_SIDE_ROAD_MPS = 60.0 / 3.6

    /** Slowing down, turning in and pulling back out, even for a place right on the road. */
    const val TURN_IN_SECONDS = 45.0

    const val MAX_RESULTS = 20

    /** How many of the best the app may check with a real route each. */
    const val REFINE_TOP = 3

    /** The minutes a detour adds, as shown ("+3 min"): rounded to the nearest minute, and never "+0". */
    fun minutes(seconds: Double): Int = max(1, (seconds / 60.0).roundToInt())

    /** The modelled seconds a place [offRouteMetres] to the side adds, on a highway or in town. */
    fun detourSeconds(offRouteMetres: Double, highway: Boolean): Double {
        val speed = if (highway) HIGHWAY_SIDE_ROAD_MPS else TOWN_SIDE_ROAD_MPS
        return TURN_IN_SECONDS + 2 * offRouteMetres.coerceAtLeast(0.0) * ROAD_FACTOR / speed
    }

    /**
     * Whether the route is a highway at [shapeAlong]: the limit there, when known, else how far apart its manoeuvres
     * are. [limitAt] takes route-shape metres.
     */
    fun isHighwayAt(route: Route, shapeAlong: Double, limitAt: (Double) -> Int? = { null }): Boolean {
        limitAt(shapeAlong)?.let { return it >= HIGHWAY_LIMIT_KMH }
        val shapeLength = shapeLength(route.geometry)
        val scale = if (route.distanceMetres > 0 && shapeLength > 0) route.distanceMetres / shapeLength else 1.0
        val along = shapeAlong * scale
        val maneuvers = route.maneuvers
        val current = maneuvers.lastOrNull { it.distanceAlongRouteMetres <= along } ?: return false
        return current.distanceToNextMetres >= HIGHWAY_TURN_GAP_METRES
    }

    /** The corridor's half-width at [shapeAlong]. */
    fun corridorMetres(route: Route, shapeAlong: Double, limitAt: (Double) -> Int? = { null }): Double =
        if (isHighwayAt(route, shapeAlong, limitAt)) HIGHWAY_CORRIDOR_METRES else TOWN_CORRIDOR_METRES

    /**
     * The [places] within the corridor between [progressMetres] and [lookAheadMetres] further on, best first: fewest
     * minutes added, then soonest. A place the route passes twice counts where it is closest to the road.
     */
    fun find(
        route: Route,
        progressMetres: Double,
        places: List<Place>,
        limitAt: (Double) -> Int? = { null },
        lookAheadMetres: Double = LOOK_AHEAD_METRES,
    ): List<AlongRoutePlace> {
        val horizon = progressMetres + lookAheadMetres
        return places.mapNotNull { place ->
            val best = nearestPasses(route.geometry, place.point)
                .filter { it.alongMetres >= progressMetres && it.alongMetres <= horizon }
                .filter { it.sideMetres <= corridorMetres(route, it.alongMetres, limitAt) }
                .minByOrNull { it.sideMetres }
                ?: return@mapNotNull null
            AlongRoutePlace(
                place = place,
                aheadMetres = best.alongMetres - progressMetres,
                offRouteMetres = best.sideMetres,
                detourSeconds = detourSeconds(best.sideMetres, isHighwayAt(route, best.alongMetres, limitAt)),
            )
        }
            .sortedWith(ORDER)
            .take(MAX_RESULTS)
    }

    /**
     * Where the route passes closest to [point]: projections that are nearer than on the segments either side. A
     * projection pinned to the end of a segment the place lies beyond is never one, so a place just behind the car
     * doesn't count as "ahead" at the start of the next segment.
     */
    private fun nearestPasses(shape: List<LatLng>, point: LatLng) = projectOntoRoute(shape, point).let { all ->
        all.filterIndexed { i, p ->
            (i == 0 || p.sideMetres <= all[i - 1].sideMetres) && (i == all.lastIndex || p.sideMetres <= all[i + 1].sideMetres)
        }
    }

    /** Fewest whole minutes added, then soonest. */
    val ORDER: Comparator<AlongRoutePlace> = compareBy<AlongRoutePlace> { it.detourMinutes }.thenBy { it.aheadMetres }

    /**
     * Points every [spacingMetres] along [shape] from [progressMetres] to [lookAheadMetres] further (or the end), the
     * first at the car: where to ask an index for nearby places.
     */
    fun samplePoints(shape: List<LatLng>, progressMetres: Double, lookAheadMetres: Double, spacingMetres: Double): List<LatLng> {
        val line = ShapeLine(shape)
        val end = minOf(progressMetres + lookAheadMetres, line.length)
        val start = progressMetres.coerceIn(0.0, line.length)
        if (shape.isEmpty()) return emptyList()
        val out = mutableListOf<LatLng>()
        var at = start
        while (at <= end + 1e-6) {
            out += line.pointAt(at)
            at += spacingMetres
        }
        return out
    }

    /**
     * Boxes to ask an online search for, one per [chunkMetres] of the route ahead, each grown by [marginMetres] (the
     * corridor), nearest first and at most [maxBoxes]. Chunks are counted from the route's start, so as the car moves
     * the same boxes come up again and answers can be cached.
     */
    fun searchBoxes(
        shape: List<LatLng>,
        progressMetres: Double,
        lookAheadMetres: Double,
        chunkMetres: Double,
        marginMetres: Double,
        maxBoxes: Int,
    ): List<Bbox> {
        if (shape.size < 2) return emptyList()
        val line = ShapeLine(shape)
        val end = minOf(progressMetres + lookAheadMetres, line.length)
        val boxes = mutableListOf<Bbox>()
        var chunk = (progressMetres.coerceAtLeast(0.0) / chunkMetres).toInt()
        while (boxes.size < maxBoxes && chunk * chunkMetres < end) {
            val from = chunk * chunkMetres
            val to = minOf((chunk + 1) * chunkMetres, line.length)
            val points = line.pointsBetween(from, to)
            val dLat = marginMetres / METRES_PER_DEGREE
            val dLng = dLat / cos(Math.toRadians(points.first().lat)).coerceAtLeast(0.01)
            boxes += Bbox(
                west = (points.minOf { it.lng } - dLng).coerceAtLeast(-180.0),
                south = (points.minOf { it.lat } - dLat).coerceAtLeast(-90.0),
                east = (points.maxOf { it.lng } + dLng).coerceAtMost(180.0),
                north = (points.maxOf { it.lat } + dLat).coerceAtMost(90.0),
            )
            chunk++
        }
        return boxes
    }

    /**
     * The stops still ahead of [progressMetres] on [route], given [routeStops], the stops its legs end at (one per leg,
     * in order).
     */
    fun stopsAhead(route: Route, routeStops: List<Stop>, progressMetres: Double): List<Stop> {
        require(routeStops.size == route.legs.size) { "${routeStops.size} stops for ${route.legs.size} legs" }
        return routeStops.drop(legAt(route, progressMetres))
    }

    /**
     * The stops ahead with [result]'s place added as a stop before the one that ends the leg it is on, so the trip
     * goes there on the way rather than doubling back (ADR 0007 decision 3: every route is a trip of stops).
     */
    fun stopsWith(route: Route, routeStops: List<Stop>, progressMetres: Double, result: AlongRoutePlace): List<Stop> {
        val current = legAt(route, progressMetres)
        val ahead = stopsAhead(route, routeStops, progressMetres)
        val at = (legAt(route, progressMetres + result.aheadMetres) - current).coerceIn(0, maxOf(0, ahead.size - 1))
        return ahead.toMutableList().apply { add(at, Stop(result.place)) }
    }

    /** Which leg [shapeAlong] falls on: leg ends scaled from the router's distances to the shape's length. */
    private fun legAt(route: Route, shapeAlong: Double): Int {
        val shapeLength = shapeLength(route.geometry)
        val scale = if (route.distanceMetres > 0 && shapeLength > 0) shapeLength / route.distanceMetres else 1.0
        var end = 0.0
        route.legs.forEachIndexed { i, leg ->
            end += leg.distanceMetres * scale
            if (shapeAlong < end) return i
        }
        return maxOf(0, route.legs.size - 1)
    }

    /** Where [point] is along [shape] (route-shape metres): the projection closest to the road. */
    fun alongOf(shape: List<LatLng>, point: LatLng): Double? =
        projectOntoRoute(shape, point).minByOrNull { it.sideMetres }?.alongMetres

    /** The length of a route shape, in metres. */
    fun shapeLength(shape: List<LatLng>): Double = ShapeLine(shape).length
}

/** A route shape with distances, for walking along it. */
private class ShapeLine(private val shape: List<LatLng>) {
    private val cumulative = DoubleArray(shape.size).also { acc ->
        for (i in 1 until shape.size) acc[i] = acc[i - 1] + Geo.distanceMetres(shape[i - 1], shape[i])
    }
    val length: Double get() = cumulative.lastOrNull() ?: 0.0

    fun pointAt(along: Double): LatLng {
        if (shape.size == 1 || along <= 0.0) return shape.first()
        if (along >= length) return shape.last()
        val i = segmentAt(along)
        val span = cumulative[i + 1] - cumulative[i]
        val t = if (span <= 0.0) 0.0 else (along - cumulative[i]) / span
        val a = shape[i]
        val b = shape[i + 1]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    /** The shape points between [from] and [to], with the two ends themselves. */
    fun pointsBetween(from: Double, to: Double): List<LatLng> =
        listOf(pointAt(from)) + shape.indices.filter { cumulative[it] > from && cumulative[it] < to }.map { shape[it] } + pointAt(to)

    private fun segmentAt(along: Double): Int {
        var lo = 0
        var hi = shape.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= along) lo = mid else hi = mid - 1
        }
        return lo
    }
}

/** The words of an along-the-route result: "Shell Coburg · 2.1 km ahead · +3 min". */
object AlongRouteLines {
    /** The place's name with its suburb ("Shell Coburg"), unless the name already says it. */
    fun title(place: Place): String {
        val name = place.label ?: place.name ?: place.brand ?: place.category?.let(Categories::displayName)
            ?: place.address.street ?: "Place"
        val suburb = place.address.locality?.trim().orEmpty()
        return if (suburb.isEmpty() || name.contains(suburb, ignoreCase = true)) name else "$name $suburb"
    }

    /** "2.1 km ahead · +3 min". */
    fun detail(result: AlongRoutePlace): String =
        "${formatAlertDistance(result.aheadMetres)} ahead · +${result.detourMinutes} min"

    fun line(result: AlongRoutePlace): String = "${title(result.place)} · ${detail(result)}"
}
