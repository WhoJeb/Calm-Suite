package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix

/** One call as the screen shows it: its words and how far ahead it is. */
data class ShownCall(val text: String, val distanceMetres: Double)

/** What the Driver mode screen draws after a fix (mockup "10 · Driver mode"). */
data class DriverFrame(
    /** The next two calls, nearest first. */
    val next: List<ShownCall>,
    val onCourse: Boolean,
    val located: Boolean,
    val speedMps: Double,
    val lap: Int,
    val lapStartMillis: Long?,
    val lastLapMillis: Long?,
    val bestLapMillis: Long?,
    val finished: Boolean,
    val timeMillis: Long,
)

/** What a run keeps between fixes. */
data class DriverRunState(val progress: CourseProgress, val caller: CallerState)

/** One fix's worth: the state to keep, the frame to draw, and the line to say (null most of the time). */
data class DriverStep(val state: DriverRunState, val frame: DriverFrame, val said: List<Due>, val say: String?)

/**
 * A run round [course]: the course's calls ([PaceNotes]), where the car is ([CourseTracker]) and when to say what
 * ([PaceCaller]), put together so the app only feeds it fixes. Off the course, nothing is said.
 */
class DriverRun(val course: Course, private val scale: GradeScale) {
    val notes: List<PaceNote> = PaceNotes.forCourse(course)
    private val tracker = CourseTracker(CoursePath.of(course))
    private val caller = PaceCaller(notes, course.lengthMetres, course.closed)

    val start: DriverRunState = DriverRunState(tracker.start, CallerState.START)

    fun step(state: DriverRunState, fix: GpsFix): DriverStep {
        val progress = tracker.update(state.progress, fix)
        val call = if (progress.onCourse && !progress.finished) caller.update(state.caller, progress.progressMetres, progress.speedMps)
        else CallStep(state.caller, emptyList())
        val next = if (progress.located) caller.ahead(progress.progressMetres).map { ShownCall(PaceNotes.text(it.note, scale), it.distanceMetres) }
        else emptyList()
        val frame = DriverFrame(
            next = next, onCourse = progress.onCourse, located = progress.located, speedMps = progress.speedMps,
            lap = progress.lap, lapStartMillis = progress.lapStartMillis, lastLapMillis = progress.lastLapMillis,
            bestLapMillis = progress.bestLapMillis, finished = progress.finished, timeMillis = progress.timeMillis,
        )
        val say = call.said.takeIf { it.isNotEmpty() }?.let { caller.spoken(it, scale) }
        return DriverStep(DriverRunState(progress, call.state), frame, call.said, say)
    }
}
