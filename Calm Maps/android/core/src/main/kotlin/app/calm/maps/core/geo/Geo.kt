package app.calm.maps.core.geo

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Mean Earth radius (WGS 84), the one radius every distance in `:core` uses. */
const val EARTH_RADIUS_METRES = 6_371_008.8

/** Metres in one degree of latitude on that sphere (about 111.2 km). */
const val METRES_PER_DEGREE = EARTH_RADIUS_METRES * PI / 180.0

/** Great-circle distance and bearing on the WGS 84 sphere (mean radius); good to a few metres at city scale. */
object Geo {
    /** Haversine distance between [a] and [b]. */
    fun distanceMetres(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).let { it * it }
        return 2 * EARTH_RADIUS_METRES * atan2(sqrt(h), sqrt(1 - h))
    }

    /** Initial bearing from [from] to [to], 0–360 degrees clockwise from north. */
    fun bearingDegrees(from: LatLng, to: LatLng): Double {
        val p1 = Math.toRadians(from.lat)
        val p2 = Math.toRadians(to.lat)
        val dLng = Math.toRadians(to.lng - from.lng)
        val y = sin(dLng) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    private val compass = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

    /** The 8-point compass name for a bearing (`N`, `NE`… `NW`). */
    fun compass8(bearing: Double): String = compass[(((bearing % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]
}
