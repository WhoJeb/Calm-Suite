package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where the car is on the course, and its laps (ADR 0009 decisions 3 and 4). */
class CourseTrackerTest {
    /** A rounded-rectangle circuit, about 1.39 km, starting at the start of its long front straight. */
    private val circuit = Shapes().straight(400.0).left(30.0, 90.0).straight(200.0).left(30.0, 90.0)
        .straight(400.0).left(30.0, 90.0).straight(200.0).left(30.0, 90.0).course(closed = true)
    private val path = CoursePath.of(circuit)
    private val length = path.lengthMetres

    /** A fix at [along] metres round the course (laps wrap), [side] metres to its left, at [timeMillis]. */
    private fun fixAt(along: Double, timeMillis: Long, speed: Double = 20.0, side: Double = 0.0, on: CoursePath = path): GpsFix {
        val i = on.indexAt(along)
        val h = on.headingAt(i)
        val x = on.xs[i] - kotlin.math.sin(h) * side
        val y = on.ys[i] + kotlin.math.cos(h) * side
        return GpsFix(on.toLatLng(x, y), timeMillis, speedMps = speed)
    }

    /** Drives from [from] to [to] metres (counting laps) at [speed], one fix a second. */
    private fun drive(tracker: CourseTracker, from: Double, to: Double, speed: Double, on: CoursePath = path): List<CourseProgress> {
        var p = tracker.start
        val out = mutableListOf<CourseProgress>()
        var s = from
        var t = 0L
        while (s <= to) {
            p = tracker.update(p, fixAt(s, t, speed, on = on))
            out += p
            s += speed
            t += 1_000
        }
        return out
    }

    @Test
    fun `progress follows the car and keeps counting through the laps`() {
        val tracker = CourseTracker(path)
        val trace = drive(tracker, 0.0, 3 * length, 20.0)
        trace.forEach { assertTrue(it.onCourse) }
        // Each fix is 20 m on: progress keeps step, including across the line.
        trace.zipWithNext { a, b -> assertTrue(abs(b.progressMetres - a.progressMetres - 20.0) < 3.0, "${a.progressMetres} -> ${b.progressMetres}") }
        val driven = kotlin.math.floor(3 * length / 20.0) * 20.0
        assertTrue(abs(trace.last().progressMetres - driven) < 3.0, "progress ${trace.last().progressMetres}, driven $driven")
        assertTrue(abs(trace.last().alongMetres - (driven - 2 * length)) < 3.0)
    }

    @Test
    fun `starting on the line starts lap 1, and each time round counts a lap with its time`() {
        val tracker = CourseTracker(path)
        val trace = drive(tracker, 0.0, 2 * length + 100, 20.0)
        assertEquals(1, trace.first().lap)
        assertEquals(3, trace.last().lap)
        // 1 388 m at 20 m/s: about 69.4 s a lap, to within GPS's one-second steps.
        val lap = trace.last().lastLapMillis!!
        assertTrue(abs(lap - length / 20.0 * 1_000) < 300, "lap $lap")
        assertEquals(trace.last().bestLapMillis, minOf(lap, trace.first { it.lap == 3 }.lastLapMillis!!))
    }

    @Test
    fun `joining mid-lap is an untimed out lap until the line`() {
        val tracker = CourseTracker(path)
        val trace = drive(tracker, 700.0, length + 200, 20.0)
        assertEquals(0, trace.first().lap)
        assertNull(trace.first().lapStartMillis)
        assertEquals(1, trace.last().lap)
        assertNull(trace.last().lastLapMillis)
    }

    @Test
    fun `GPS wobbling back and forth over the line counts one lap, not several`() {
        val tracker = CourseTracker(path)
        var p = drive(tracker, 0.0, length - 10, 20.0).last()
        var t = 100_000L
        for (along in listOf(length + 5, length - 5, length + 8, length - 3, length + 15, length + 30)) {
            p = tracker.update(p, fixAt(along, t))
            t += 1_000
        }
        assertEquals(2, p.lap)
    }

    @Test
    fun `off the course the car isn't on it, and progress waits where it was`() {
        val tracker = CourseTracker(path)
        val on = drive(tracker, 0.0, 200.0, 20.0).last()
        val off = tracker.update(on, fixAt(220.0, 20_000, side = 80.0))
        assertTrue(!off.onCourse)
        assertEquals(on.progressMetres, off.progressMetres)
        val back = tracker.update(off, fixAt(240.0, 21_000))
        assertTrue(back.onCourse)
        assertTrue(abs(back.progressMetres - 240.0) < 3.0)
    }

    @Test
    fun `where the course runs back close beside itself, the car stays on its own stretch`() {
        // Out 300 m, a hairpin, and back 14 m away: a fix beside the way out mustn't jump to the way back.
        val hairpin = CoursePath.of(Shapes().straight(300.0).left(7.0, 180.0).straight(300.0).course())
        val tracker = CourseTracker(hairpin)
        var p = tracker.start
        var t = 0L
        for (along in listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0)) {
            val i = hairpin.indexAt(along)
            val h = hairpin.headingAt(i)
            // Drifting 8 m to the left after the first fix: 6 m from the way back, which is nearer, but not where the car is.
            val side = if (along == 0.0) 0.0 else 8.0
            val point = hairpin.toLatLng(hairpin.xs[i] - kotlin.math.sin(h) * side, hairpin.ys[i] + kotlin.math.cos(h) * side)
            p = tracker.update(p, GpsFix(point, t, speedMps = 20.0))
            t += 1_000
        }
        assertTrue(abs(p.progressMetres - 100.0) < 5.0, "still on the way out: ${p.progressMetres}")
    }

    @Test
    fun `a point-to-point course finishes at its end`() {
        val sprint = CoursePath.of(Shapes().straight(300.0).right(40.0, 90.0).straight(300.0).course())
        val tracker = CourseTracker(sprint)
        val trace = drive(tracker, 0.0, sprint.lengthMetres, 10.0, on = sprint)
        assertTrue(!trace.first().finished)
        assertTrue(trace.last().finished)
        assertEquals(0, trace.last().lap)
    }
}
