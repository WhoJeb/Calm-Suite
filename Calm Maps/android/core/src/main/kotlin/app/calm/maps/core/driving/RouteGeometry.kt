package app.calm.maps.core.driving

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

private const val EARTH_RADIUS_METRES = 6_371_008.8
private const val METRES_PER_DEGREE = EARTH_RADIUS_METRES * PI / 180.0

/** Where a point falls on a route: how far along it, and how far to the side. */
internal data class RouteProjection(val alongMetres: Double, val sideMetres: Double)

/**
 * Projects [point] onto every segment of [route] (flat-earth per segment, fine at road scale) and
 * returns each projection, so a route that passes a spot twice gives both.
 */
internal fun projectOntoRoute(route: List<LatLng>, point: LatLng): List<RouteProjection> {
    val result = mutableListOf<RouteProjection>()
    var travelled = 0.0
    for (i in 0 until route.size - 1) {
        val a = route[i]
        val b = route[i + 1]
        val cosLat = cos(a.lat * PI / 180.0)
        val bx = (b.lng - a.lng) * cosLat * METRES_PER_DEGREE
        val by = (b.lat - a.lat) * METRES_PER_DEGREE
        val px = (point.lng - a.lng) * cosLat * METRES_PER_DEGREE
        val py = (point.lat - a.lat) * METRES_PER_DEGREE
        val lengthSq = bx * bx + by * by
        val t = if (lengthSq == 0.0) 0.0 else ((px * bx + py * by) / lengthSq).coerceIn(0.0, 1.0)
        val side = hypot(px - t * bx, py - t * by)
        val length = sqrt(lengthSq)
        result += RouteProjection(alongMetres = travelled + t * length, sideMetres = side)
        travelled += length
    }
    return result
}

/** The along-route distances at which [point] lies on [route], within [toleranceMetres] to the side. */
internal fun positionsOnRoute(route: List<LatLng>, point: LatLng, toleranceMetres: Double): List<Double> =
    projectOntoRoute(route, point).filter { it.sideMetres <= toleranceMetres }.map { it.alongMetres }
