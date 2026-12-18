package app.calm.maps.core.place

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Great-circle distance and bearing on the WGS 84 sphere (mean radius); good to a few metres at city scale. */
object Geo {
    private const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceMetres(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing from [from] to [to], 0–360 degrees clockwise from north. */
    fun bearingDegrees(from: LatLon, to: LatLon): Double {
        val p1 = Math.toRadians(from.lat)
        val p2 = Math.toRadians(to.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val y = sin(dLon) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    private val compass = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    /** The 8-point compass name for a bearing (`N`, `NE`… `NW`). */
    fun compass8(bearing: Double): String = compass[(((bearing % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]
}
