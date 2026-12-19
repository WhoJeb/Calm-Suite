package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng

/**
 * Where a course came from (ADR 0009 decision 5). A navigation route isn't a course: pace notes on the road ride along
 * with the drive instead ([RoutePace], ADR 0009 amendment).
 */
enum class CourseSource { OSM, SIGHTING_LAP }

/**
 * A closed course Driver mode can call: its line, in driving order. A [closed] course is a circuit whose last point
 * joins back to its first (the start line); otherwise it runs from start to finish.
 */
data class Course(
    val id: String,
    val name: String,
    val points: List<LatLng>,
    val closed: Boolean,
    val source: CourseSource,
    /** When it was saved or recorded, in epoch milliseconds; 0 when not known. */
    val createdAtMillis: Long = 0,
) {
    /** The line's length, including the join back to the start on a circuit. */
    val lengthMetres: Double by lazy {
        val open = points.zipWithNext { a, b -> Geo.distanceMetres(a, b) }.sum()
        if (closed && points.size > 1) open + Geo.distanceMetres(points.last(), points.first()) else open
    }

    /** How much the heading is smoothed before measuring corners: recorded GPS lines are rougher than mapped ones. */
    val smoothingMetres: Double get() = if (source == CourseSource.SIGHTING_LAP) RECORDED_SMOOTHING_METRES else MAPPED_SMOOTHING_METRES

    companion object {
        const val MAPPED_SMOOTHING_METRES = 6.0
        const val RECORDED_SMOOTHING_METRES = 10.0
    }
}
