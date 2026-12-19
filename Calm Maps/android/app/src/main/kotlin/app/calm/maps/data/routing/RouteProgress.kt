package app.calm.maps.data.routing

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route

/**
 * A point some distance along a route's shape, for the demo drive (until Ferrostar reports real progress, ADR 0004
 * decision 3) and anything else that walks a route.
 */
class RouteProgress(private val route: Route) {
    private val shape = route.geometry
    /** Distance from the start to each shape point. */
    private val cumulative: DoubleArray = DoubleArray(shape.size).also { acc ->
        for (i in 1 until shape.size) acc[i] = acc[i - 1] + Geo.distanceMetres(shape[i - 1], shape[i])
    }

    /** The shape's own length, which can differ a little from the router's stated distance. */
    val shapeLengthMetres: Double get() = cumulative.lastOrNull() ?: 0.0

    /** The point [alongMetres] from the start, clamped to the ends. */
    fun pointAt(alongMetres: Double): LatLng? {
        if (shape.isEmpty()) return null
        if (alongMetres <= 0.0 || shape.size == 1) return shape.first()
        if (alongMetres >= shapeLengthMetres) return shape.last()
        val i = segmentAt(alongMetres)
        val a = shape[i]
        val b = shape[i + 1]
        val length = cumulative[i + 1] - cumulative[i]
        val t = if (length <= 0.0) 0.0 else (alongMetres - cumulative[i]) / length
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    /** The direction of travel at [alongMetres], degrees clockwise from north; null on a shape of under two points. */
    fun bearingAt(alongMetres: Double): Double? {
        if (shape.size < 2) return null
        val i = segmentAt(alongMetres.coerceIn(0.0, shapeLengthMetres))
        return Geo.bearingDegrees(shape[i], shape[i + 1])
    }

    private fun segmentAt(along: Double): Int {
        // The last segment whose start is at or before [along].
        var lo = 0
        var hi = shape.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= along) lo = mid else hi = mid - 1
        }
        return lo
    }

    companion object {
        /**
         * Which manoeuvre is next at [progressMetres] (by the router's distances): the first one still ahead, skipping
         * the depart. Null once past the arrival.
         */
        fun nextManeuverIndex(route: Route, progressMetres: Double): Int? {
            val maneuvers = route.maneuvers
            return maneuvers.indices.firstOrNull { i ->
                maneuvers[i].type != ManeuverType.DEPART && maneuvers[i].distanceAlongRouteMetres > progressMetres
            }
        }
    }
}
