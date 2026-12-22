package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A whole run round a course, fix by fix: what the screen shows and what the voice says. */
class DriverRunTest {
    private val sandown = OverpassCourses.parse(
        requireNotNull(javaClass.getResourceAsStream("/drivermode/sandown-overpass.json")).readBytes().decodeToString(),
    ).single()

    /** Laps of Sandown at [speed] up to [laps] laps' distance plus [extra] metres, one fix a second, from the line. */
    private fun twoLaps(run: DriverRun, speed: Double, extra: Double = 50.0): List<Pair<Double, DriverStep>> {
        val path = CoursePath.of(sandown)
        var state = run.start
        val out = mutableListOf<Pair<Double, DriverStep>>()
        var s = 0.0
        var t = 0L
        while (s <= 2 * sandown.lengthMetres + extra) {
            val i = path.indexAt(s)
            val step = run.step(state, GpsFix(path.toLatLng(path.xs[i], path.ys[i]), t, speedMps = speed))
            state = step.state
            out += s to step
            s += speed
            t += 1_000
        }
        return out
    }

    @Test
    fun `round Sandown every call is said once a lap, before its corner`() {
        val run = DriverRun(sandown, GradeScale.ONE_TO_SIX)
        val notes = run.notes
        assertTrue(notes.size >= 6, "${notes.size} calls")
        for (speed in listOf(15.0, 35.0)) {
            // Stopping short of the line, so the third lap's first call isn't counted.
            val said = twoLaps(run, speed, extra = -200.0).filter { it.second.say != null }
            // Merged calls say two at once, so count calls rather than utterances.
            val calls = said.sumOf { it.second.said.size }
            assertEquals(2 * notes.size, calls, "at $speed m/s: ${said.map { it.second.say }}")
            for ((at, step) in said) {
                step.said.forEach { due -> assertTrue(due.distanceMetres > 0, "late at $at: ${step.say}") }
                // Never further ahead than the lead time (plus merging) allows, and never under the minimum when slow.
                assertTrue(step.said.first().distanceMetres <= maxOf(speed * 4.0, 40.0) + speed, "early at $at: ${step.say}")
            }
        }
    }

    @Test
    fun `the screen shows the next two calls, and the lap`() {
        val run = DriverRun(sandown, GradeScale.ONE_TO_SIX)
        val steps = twoLaps(run, 30.0).map { it.second }
        steps.forEach { assertEquals(2, it.frame.next.size) }
        assertEquals(1, steps.first().frame.lap)
        assertEquals(3, steps.last().frame.lap)
        assertTrue(steps.last().frame.lastLapMillis != null)
        assertEquals(steps.first().frame.next.map { it.text }, run.notes.take(2).map { PaceNotes.text(it, GradeScale.ONE_TO_SIX) })
    }

    @Test
    fun `off the course nothing is called`() {
        val run = DriverRun(sandown, GradeScale.ONE_TO_SIX)
        val far = GpsFix(app.calm.maps.core.geo.LatLng(-37.90, 145.10), 0L, speedMps = 30.0)
        val step = run.step(run.start, far)
        assertEquals(null, step.say)
        assertTrue(!step.frame.onCourse)
    }
}
