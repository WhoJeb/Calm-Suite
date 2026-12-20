package app.calm.maps.drivermode

import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.CourseSource
import app.calm.maps.core.drivermode.DriverFrame
import app.calm.maps.core.drivermode.SightingLap
import kotlin.math.roundToInt

/** The words and numbers Driver mode shows: lap times, speeds, distances and the notification's two lines. */
object DriverModeText {
    data class Lines(val title: String, val text: String)

    /** Tracks near you, with location not allowed (an Allow button follows). */
    const val ALLOW_LOCATION = "Allow location to find tracks near you."

    /** Tracks near you, with location allowed but no fix yet: the picker keeps trying. */
    const val FINDING_YOU = "Finding where you are\u2026"

    /** A lap time to a tenth: "1:42.3", "58.0". */
    fun lapTime(millis: Long): String {
        val tenths = (millis + 50) / 100
        val minutes = tenths / 600
        val seconds = (tenths % 600) / 10
        val tenth = tenths % 10
        return if (minutes > 0) "$minutes:${seconds.toString().padStart(2, '0')}.$tenth" else "$seconds.$tenth"
    }

    /** Whole km/h. */
    fun kmh(speedMps: Double): String = (speedMps * 3.6).roundToInt().coerceAtLeast(0).toString()

    /** How far a call is, as the screen shows it: 10 m steps up close, 50 m steps beyond 200 m. */
    fun distance(metres: Double): String = when {
        metres < 200 -> "${((metres / 10).roundToInt() * 10).coerceAtLeast(0)} m"
        metres < 1_000 -> "${(metres / 50).roundToInt() * 50} m"
        else -> "%.1f km".format(java.util.Locale.ROOT, metres / 1_000)
    }

    /** A call as the peach card shows it: the first corner big, then the corners chained to it ("into 3 left"). */
    fun callParts(text: String): Pair<String, String?> {
        val at = listOf(" into ", " and ").map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return text to null
        return text.substring(0, at) to text.substring(at + 1)
    }

    /** A course's line in the picker: "3.15 km circuit · 13 km away", "640 m circuit · sighting lap". */
    fun courseLine(course: Course, awayMetres: Double?): String {
        val length = if (course.lengthMetres < 1_000) "${(course.lengthMetres / 10).roundToInt() * 10} m"
        else "%.${if (course.lengthMetres < 10_000) 2 else 1}f km".format(java.util.Locale.ROOT, course.lengthMetres / 1_000).replace(Regex("(\\.\\d)0 km$"), "$1 km")
        val kind = if (course.closed) "circuit" else "point to point"
        val where = when {
            awayMetres != null -> "${(awayMetres / 1_000).roundToInt().coerceAtLeast(1)} km away"
            course.source == CourseSource.SIGHTING_LAP -> "sighting lap"
            else -> "OpenStreetMap"
        }
        return "$length $kind · $where"
    }

    /** "Lap 3", or "Out lap" before the line. */
    fun lap(frame: DriverFrame): String = if (frame.lap == 0) "Out lap" else "Lap ${frame.lap}"

    /** The ongoing notification: what is running, and the lap or how much has been recorded. */
    fun notification(run: DriverMode.Run?, frame: DriverFrame?, lap: SightingLap): Lines = when (run) {
        is DriverMode.Run.Recording -> Lines("Recording a sighting lap", "${distance(lap.travelledMetres)} so far")
        is DriverMode.Run.Driving -> {
            val detail = when {
                frame == null || !frame.located -> "Waiting for GPS"
                !frame.onCourse -> "Off the course"
                frame.finished -> "Finished"
                else -> listOfNotNull(lap(frame), frame.bestLapMillis?.let { "best ${lapTime(it)}" }).joinToString(" · ")
            }
            Lines("Driver mode · ${run.course.name}", detail)
        }
        null -> Lines("Driver mode", "")
    }
}
