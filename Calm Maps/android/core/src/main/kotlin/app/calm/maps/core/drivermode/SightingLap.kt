package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.GpsFix
import kotlin.math.abs

/**
 * A sighting lap being recorded (GLOSSARY "Sighting lap", ADR 0009 decision 4): the line driven, thinned to a point
 * every [MIN_STEP_METRES] or more and without rough fixes. It closes by itself when the car comes back to where it
 * started, heading the same way, after at least [MIN_LOOP_METRES] and [MIN_LOOP_MILLIS]; otherwise the driver ends it
 * by hand and it becomes a point-to-point course.
 *
 * Immutable: start from [START] and keep what each [add] returns.
 */
data class SightingLap(
    val points: List<LatLng>,
    val closed: Boolean,
    val travelledMetres: Double,
    private val startMillis: Long?,
    private val lastMillis: Long?,
    /** The direction the car set off in, once it has gone far enough to tell. */
    private val startHeading: Double?,
) {
    fun add(fix: GpsFix): SightingLap {
        if (closed) return this
        val accuracy = fix.accuracyMetres
        if (accuracy != null && accuracy > MAX_ACCURACY_METRES) return this
        val p = fix.position
        if (points.isEmpty()) return copy(points = listOf(p), startMillis = fix.timeMillis, lastMillis = fix.timeMillis)
        val step = Geo.distanceMetres(points.last(), p)
        if (step < MIN_STEP_METRES) return this
        val travelled = travelledMetres + step
        val heading = startHeading ?: points.first().takeIf { Geo.distanceMetres(it, p) >= HEADING_METRES }?.let { Geo.bearingDegrees(it, p) }
        val elapsed = fix.timeMillis - (startMillis ?: fix.timeMillis)
        val moving = fix.bearingDegrees ?: Geo.bearingDegrees(points.last(), p)
        val backAtStart = heading != null && travelled >= MIN_LOOP_METRES && elapsed >= MIN_LOOP_MILLIS &&
            Geo.distanceMetres(p, points.first()) <= CLOSE_METRES && turn(moving, heading) <= CLOSE_DEGREES
        // Closing: the start point stands for this one, so the loop joins up there.
        return if (backAtStart) copy(closed = true, travelledMetres = travelled, lastMillis = fix.timeMillis, startHeading = heading)
        else copy(points = points + p, travelledMetres = travelled, lastMillis = fix.timeMillis, startHeading = heading)
    }

    /** The recorded line as a course: a circuit if it closed, else point-to-point; null if it's too short to drive. */
    fun course(id: String, name: String, createdAtMillis: Long): Course? {
        if (points.size < 2) return null
        val course = Course(id, name, points, closed, CourseSource.SIGHTING_LAP, createdAtMillis)
        return course.takeIf { it.lengthMetres >= MIN_COURSE_METRES }
    }

    private fun turn(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    companion object {
        val START = SightingLap(emptyList(), closed = false, travelledMetres = 0.0, startMillis = null, lastMillis = null, startHeading = null)

        const val MIN_STEP_METRES = 3.0
        const val MAX_ACCURACY_METRES = 25.0
        const val HEADING_METRES = 15.0
        const val MIN_LOOP_METRES = 300.0
        const val MIN_LOOP_MILLIS = 30_000L
        const val CLOSE_METRES = 25.0
        const val CLOSE_DEGREES = 45.0
        /** Shorter than this, there's nothing to call. */
        const val MIN_COURSE_METRES = 50.0
    }
}
