package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The calls for a road route (ADR 0009 amendment 2026-12-19): its bends, found on the route's full shape as on a
 * course, and its junction turns, called by how far they turn ("square left", "keep right", "roundabout, exit 2").
 * A bend at a junction is the junction. There is no finish call: the drive says when you've arrived.
 */
object RoutePaceNotes {
    /** A bend whose tightest point is within this of a junction turn is that turn. */
    const val JUNCTION_METRES = 25.0
    /** A junction's turn is measured between the road this far before it and this far after. */
    const val ARM_METRES = 30.0
    /**
     * Roads are mapped with sparser points than circuits (a bend on the Black Spur is a few points 20–40 m apart), so
     * their heading is smoothed as much as a recorded lap's, or one bend reads as a string of kinks.
     */
    const val ROAD_SMOOTHING_METRES = Course.RECORDED_SMOOTHING_METRES

    fun build(route: Route, smoothingMetres: Double = ROAD_SMOOTHING_METRES): List<PaceNote> =
        build(route, CoursePath.of(route.geometry, closed = false), smoothingMetres)

    fun build(route: Route, path: CoursePath, smoothingMetres: Double = ROAD_SMOOTHING_METRES): List<PaceNote> =
        PaceNotes.build(corners(route, path, smoothingMetres), path.lengthMetres, closed = false).filterNot { it.isFinish }

    /** Bends and junction turns along [route], in driving order. */
    fun corners(route: Route, path: CoursePath, smoothingMetres: Double = ROAD_SMOOTHING_METRES): List<Corner> {
        val junctions = junctions(route, path)
        val bends = Corners.find(path, smoothingMetres).filterNot { bend ->
            junctions.any { it.absorbs(bend) }
        }
        return (bends + junctions).sortedBy { it.startMetres }
    }

    /**
     * Whether [bend] is really this junction's turn: its tightest point is at the junction. A keep is only the slight
     * swerve onto the fork; a real bend just after it (a ramp's loop) is still called.
     */
    private fun Corner.absorbs(bend: Corner): Boolean {
        if (bend.apexMetres !in startMetres - JUNCTION_METRES..endMetres + JUNCTION_METRES) return false
        return junction != Junction.KEEP || bend.angleDegrees < Junction.EASY_DEGREES
    }

    /** Each junction turn as a corner. */
    private fun junctions(route: Route, path: CoursePath): List<Corner> {
        val maneuvers = route.maneuvers
        val scale = if (route.distanceMetres > 0) path.lengthMetres / route.distanceMetres else 1.0
        val at = maneuvers.map { locate(path, it, it.distanceAlongRouteMetres * scale) }
        return maneuvers.indices.mapNotNull { i ->
            val m = maneuvers[i]
            val along = at[i]
            val degrees = turnDegrees(path, along)
            val side = sideOf(m.modifier) ?: if (degrees >= 0) Turn.LEFT else Turn.RIGHT
            val geometric = if (degrees >= 0) Turn.LEFT else Turn.RIGHT
            val junction = when (m.type) {
                ManeuverType.TURN, ManeuverType.END_OF_ROAD, ManeuverType.CONTINUE -> when (m.modifier) {
                    null, ManeuverModifier.STRAIGHT -> return@mapNotNull null
                    ManeuverModifier.UTURN -> Junction.UTURN
                    else -> Junction.byAngle(abs(degrees))
                }
                ManeuverType.FORK, ManeuverType.ON_RAMP, ManeuverType.OFF_RAMP ->
                    if (sideOf(m.modifier) == null) return@mapNotNull null else Junction.KEEP
                ManeuverType.ROUNDABOUT -> Junction.ROUNDABOUT
                else -> return@mapNotNull null
            }
            // A roundabout runs to where the route leaves it.
            val end = if (junction == Junction.ROUNDABOUT) {
                (i + 1 until maneuvers.size).firstOrNull { maneuvers[it].type == ManeuverType.EXIT_ROUNDABOUT }?.let { at[it] } ?: along
            } else {
                along
            }
            val turn = if (junction == Junction.KEEP || abs(degrees) < SIDE_FROM_SHAPE_DEGREES) side else geometric
            Corner(
                startMetres = along, lengthMetres = end - along, apexMetres = along, turn = turn,
                radiusMetres = Double.POSITIVE_INFINITY, angleDegrees = abs(degrees),
                junction = junction, exit = if (junction == Junction.ROUNDABOUT) m.exitNumber else null,
            )
        }
    }

    /** Where [m] is along [path]: the nearest point to its location near where the router says it is. */
    private fun locate(path: CoursePath, m: Maneuver, expected: Double): Double {
        val window = maxOf(LOCATE_WINDOW_METRES, expected * LOCATE_WINDOW_FRACTION)
        return path.nearest(m.location, expected - window, expected + window).first
    }

    /** How far the road turns at [along], degrees, left positive. */
    private fun turnDegrees(path: CoursePath, along: Double): Double {
        val i = path.indexAt(along)
        val a = path.indexAt(along - ARM_METRES)
        val b = path.indexAt(along + ARM_METRES)
        if (a == i || b == i) return 0.0
        val before = atan2(path.ys[i] - path.ys[a], path.xs[i] - path.xs[a])
        val after = atan2(path.ys[b] - path.ys[i], path.xs[b] - path.xs[i])
        var d = after - before
        while (d > PI) d -= 2 * PI
        while (d < -PI) d += 2 * PI
        return d * 180 / PI
    }

    private fun sideOf(modifier: ManeuverModifier?): Turn? = when (modifier) {
        ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.LEFT, ManeuverModifier.SHARP_LEFT -> Turn.LEFT
        ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.RIGHT, ManeuverModifier.SHARP_RIGHT -> Turn.RIGHT
        else -> null
    }

    /** Under this, the shape can't tell left from right; the router's word is used. */
    private const val SIDE_FROM_SHAPE_DEGREES = 10.0
    private const val LOCATE_WINDOW_METRES = 150.0
    private const val LOCATE_WINDOW_FRACTION = 0.05
}
