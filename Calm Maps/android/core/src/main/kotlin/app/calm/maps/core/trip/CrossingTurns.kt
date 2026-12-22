package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** A point the route must pass through without stopping, travelling towards [heading] (degrees from north). */
data class ViaPoint(val point: LatLng, val heading: Int)

/** A turn worth going around the block for: leg [legIndex]'s manoeuvre at [location]. */
data class CrossingTurn(val legIndex: Int, val location: LatLng, val uTurn: Boolean, val via: ViaPoint?)

/**
 * Turning across traffic, and avoiding it (ADR 0007 amendment 2026-12-22). Valhalla has no option for it, so routes
 * are compared here: each right turn across traffic counts as [RIGHT_TURN_SECONDS] extra and each U-turn as
 * [U_TURN_SECONDS]. The way around the block is asked for with a [ViaPoint] just before the junction on the road being
 * turned onto, already facing the way the route goes: the car then meets the junction straight on.
 *
 * Right turns count only where traffic keeps left and the app knows it (Australia and New Zealand); U-turns count
 * everywhere. A right turn with its own green arrow counts too: the router's answer doesn't say which have one.
 */
object CrossingTurns {
    /** How much longer a route may take to save one right turn across traffic. */
    const val RIGHT_TURN_SECONDS = 120.0

    /** How much longer a route may take to save one U-turn. */
    const val U_TURN_SECONDS = 240.0

    /** The most a whole trip may take over its fastest route to save turns, however many it saves. */
    const val MAX_EXTRA_SECONDS = 600.0

    /** How far before the junction the via point sits: past the junction itself, short of the next street. */
    private const val VIA_BACK_METRES = 35.0

    /** How far along the new road its direction is read, past the curve of the turn. */
    private const val DIRECTION_METRES = 30.0

    fun keepsLeft(p: LatLng): Boolean = p.lat in -48.0..-9.0 && p.lng in 112.0..180.0

    fun of(route: Route): List<CrossingTurn> = route.legs.flatMapIndexed { i, leg ->
        leg.maneuvers.filter { isUTurn(it) || isRightAcrossTraffic(it) }
            .map { CrossingTurn(i, it.location, isUTurn(it), viaBefore(leg.geometry, it.location)) }
    }

    /** Right turns across traffic; U-turns aren't counted. */
    fun rightTurns(route: Route): Int = route.maneuvers.count(::isRightAcrossTraffic)

    /** The route's time with its unwanted turns added on: lower is better. */
    fun cost(route: Route): Double =
        route.durationSeconds + rightTurns(route) * RIGHT_TURN_SECONDS + route.maneuvers.count(::isUTurn) * U_TURN_SECONDS

    /** Whether [route] is better than [than] by [cost], within [MAX_EXTRA_SECONDS] of the trip's [fastestSeconds]. */
    fun isBetter(route: Route, than: Route, fastestSeconds: Double): Boolean =
        cost(route) < cost(than) && route.durationSeconds <= fastestSeconds + MAX_EXTRA_SECONDS

    private fun isUTurn(m: Maneuver) = m.modifier == ManeuverModifier.UTURN

    private fun isRightAcrossTraffic(m: Maneuver) =
        (m.type == ManeuverType.TURN || m.type == ManeuverType.END_OF_ROAD) &&
            (m.modifier == ManeuverModifier.RIGHT || m.modifier == ManeuverModifier.SHARP_RIGHT) && keepsLeft(m.location)

    private fun viaBefore(shape: List<LatLng>, at: LatLng): ViaPoint? {
        val start = shape.indexOf(at).takeIf { it >= 0 } ?: return null
        val cosLat = cos(at.lat * PI / 180.0)
        var travelled = 0.0
        var ahead = at
        for (i in start + 1 until shape.size) {
            travelled += hypot((shape[i].lng - ahead.lng) * cosLat, shape[i].lat - ahead.lat) * METRES_PER_DEGREE
            ahead = shape[i]
            if (travelled >= DIRECTION_METRES) break
        }
        val east = (ahead.lng - at.lng) * cosLat
        val north = ahead.lat - at.lat
        val length = hypot(east, north)
        if (length == 0.0) return null
        val back = VIA_BACK_METRES / METRES_PER_DEGREE
        val heading = (Math.toDegrees(atan2(east, north)) + 360.0).toInt() % 360
        return ViaPoint(LatLng(at.lat - north / length * back, at.lng - east / length * back / cosLat), heading)
    }
}
