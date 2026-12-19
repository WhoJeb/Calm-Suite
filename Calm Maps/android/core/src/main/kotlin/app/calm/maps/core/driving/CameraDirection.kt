package app.calm.maps.core.driving

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Which way a camera watches, so a camera on the other carriageway doesn't chime (ADR 0008 point 1, ROADMAP
 * "Accuracy fixes").
 *
 * None of the state lists has a bearing field; OpenStreetMap's enforcement relations do ([Alert.travelBearing]), and
 * it is used first. What they do have, checked against the saved lists on 2026-12-19:
 * - **Words in the description**: "Hume Freeway, Northbound" (VIC), "M1 Princes Motorway (Southbound)" (NSW),
 *   "TUGGERANONG PARKWAY NEAR COTTER ROAD OVERPASS, NORTHBOUND" (ACT), "Princes Freeway, Melbourne Bound" (VIC: the
 *   direction is towards that city). A direction that belongs to a ramp ("M4 Westbound On Ramp", NSW red-light
 *   cameras) names the ramp, not the camera, and is ignored.
 * - **Victoria's camera codes** end in the direction of travel after the site number: `H99N`, `M11S`, `D60W`,
 *   `W33WB`, `D36SW`. Pairs at the same intersection (`D50N` / `D50S` on Rosanna Road) sit on the matching sides.
 *   A code with no number before the letters (`EB`, EastLink's Wellington Road camera, southbound) is not a direction.
 *
 * With a direction, a camera counts only when the route heads within [OPPOSITE_DEGREES] of it. Without one, a camera
 * more than [OTHER_CARRIAGEWAY_METRES] to the right of the route is taken to be on the other carriageway (Australia
 * drives on the left, so the opposite carriageway of a divided road lies to the right). Both numbers are to tune.
 */
object CameraDirection {
    /** A route heading more than this far from the camera's direction is going the other way. */
    const val OPPOSITE_DEGREES = 90.0

    /**
     * A camera with no direction this far to the right of the route is on the other carriageway. Undivided roads put
     * cameras a few metres either side of the centre line; divided roads' carriageways are 15–30 m apart.
     */
    const val OTHER_CARRIAGEWAY_METRES = 12.0

    private val COMPASS = mapOf(
        "north" to 0.0, "east" to 90.0, "south" to 180.0, "west" to 270.0,
        "nb" to 0.0, "eb" to 90.0, "sb" to 180.0, "wb" to 270.0,
    )

    private val CODE_LETTERS = mapOf(
        "N" to 0.0, "NE" to 45.0, "E" to 90.0, "SE" to 135.0, "S" to 180.0, "SW" to 225.0, "W" to 270.0, "NW" to 315.0,
        "NB" to 0.0, "EB" to 90.0, "SB" to 180.0, "WB" to 270.0,
    )

    /** "<city> Bound": the direction is towards the city's centre. */
    private val CITIES = mapOf(
        "melbourne" to LatLng(-37.8136, 144.9631),
        "geelong" to LatLng(-38.1499, 144.3617),
        "sydney" to LatLng(-33.8688, 151.2093),
        "canberra" to LatLng(-35.2809, 149.1300),
        "brisbane" to LatLng(-27.4698, 153.0251),
    )

    private val COMPASS_WORDS = Regex(
        """\b(north|south|east|west)\s*-?\s*bound\b(?!\s+(on|off)\b|\s+(on|off)?-?\s*ramp|\s+exit)""",
        RegexOption.IGNORE_CASE,
    )
    private val SHORT_WORDS = Regex("""[\[(\s,](NB|SB|EB|WB)[\])\s,]|[\[(\s,](NB|SB|EB|WB)$""")
    private val CITY_WORDS = Regex("""\b([a-z]+)\s+bound\b""", RegexOption.IGNORE_CASE)
    private val VIC_CODE = Regex("""^vic-fixed:.*\d([NSEW]{1,2}|[NSEW]B)$""")

    /** The direction of travel the camera watches, degrees clockwise from north; null when its list doesn't say. */
    fun travelBearing(alert: Alert): Double? {
        alert.travelBearing?.let { return it }
        val label = alert.label
        COMPASS_WORDS.find(label)?.let { return COMPASS.getValue(it.groupValues[1].lowercase()) }
        SHORT_WORDS.find(label)?.let { m -> return COMPASS.getValue((m.groupValues[1] + m.groupValues[2]).lowercase()) }
        CITY_WORDS.findAll(label).forEach { m ->
            val city = CITIES[m.groupValues[1].lowercase()] ?: return@forEach
            val from = (alert.shape as? AlertShape.Point)?.at ?: return@forEach
            return Geo.bearingDegrees(from, city)
        }
        VIC_CODE.find(alert.id)?.let { return CODE_LETTERS[it.groupValues[1]] }
        return null
    }

    /** Whether direction counts for this kind of Alert: cameras do; hazards and RBT markers apply both ways. */
    fun isDirectional(type: AlertType): Boolean = when (type) {
        AlertType.CRASH, AlertType.ROADWORKS, AlertType.FLOOD, AlertType.FIRE, AlertType.CLOSURE, AlertType.RBT_MARKER -> false
        else -> true
    }

    /**
     * Whether a camera [rightMetres] to the right of a route heading [routeBearing] (negative: to the left) watches
     * the traffic on that route.
     */
    fun watchesRoute(alert: Alert, routeBearing: Double, rightMetres: Double): Boolean {
        if (!isDirectional(alert.type)) return true
        val facing = travelBearing(alert)
        if (facing != null) return angleBetween(facing, routeBearing) <= OPPOSITE_DEGREES
        return rightMetres <= OTHER_CARRIAGEWAY_METRES
    }

    internal fun angleBetween(a: Double, b: Double): Double {
        val d = abs(((a - b) % 360 + 360) % 360)
        return if (d > 180) 360 - d else d
    }
}

/** Where a point falls on one segment of a route: along it, to the side (right positive), and the segment's heading. */
internal data class SidedProjection(val alongMetres: Double, val sideMetres: Double, val rightMetres: Double, val bearing: Double)

/** Projects [point] onto every segment of [route] (flat earth per segment), keeping which side it is on. */
internal fun sidedProjections(route: List<LatLng>, point: LatLng): List<SidedProjection> {
    val out = mutableListOf<SidedProjection>()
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
        val length = sqrt(lengthSq)
        val t = if (lengthSq == 0.0) 0.0 else ((px * bx + py * by) / lengthSq).coerceIn(0.0, 1.0)
        val side = hypot(px - t * bx, py - t * by)
        // x east, y north: a negative cross product is to the right of the direction of travel.
        val cross = if (length == 0.0) 0.0 else (bx * py - by * px) / length
        out += SidedProjection(travelled + t * length, side, -cross, Geo.bearingDegrees(a, b))
        travelled += length
    }
    return out
}
