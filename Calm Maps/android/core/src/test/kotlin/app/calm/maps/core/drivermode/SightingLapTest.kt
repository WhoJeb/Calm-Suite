package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.GpsFix
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Recording a sighting lap: the line driven becomes a course (ADR 0009 decision 4). */
class SightingLapTest {
    /** A cone course in a paddock: about 640 m round. */
    private val loop = Shapes().straight(150.0).left(20.0, 90.0).straight(80.0).left(20.0, 90.0)
        .straight(150.0).left(20.0, 90.0).straight(80.0).left(20.0, 90.0).course(closed = true)
    private val path = CoursePath.of(loop)

    /** Fixes every [step] metres round the loop from [from] to [to] (laps wrap), at 8 m/s, one every step / 8 s. */
    private fun fixes(from: Double, to: Double, step: Double = 8.0, accuracy: Double = 5.0, reverse: Boolean = false): List<GpsFix> {
        val out = mutableListOf<GpsFix>()
        var s = from
        var t = 0L
        while (s <= to) {
            val along = if (reverse) -s else s
            val i = path.indexAt(along)
            val h = path.headingAt(i)
            out += GpsFix(path.toLatLng(path.xs[i], path.ys[i]), t, speedMps = 8.0,
                bearingDegrees = (90 - Math.toDegrees(h) + (if (reverse) 180 else 0) + 360) % 360, accuracyMetres = accuracy)
            s += step
            t += (step / 8.0 * 1000).toLong()
        }
        return out
    }

    private fun record(fixes: List<GpsFix>) = fixes.fold(SightingLap.START) { lap, fix -> lap.add(fix) }

    @Test
    fun `driving once round closes the lap by itself, as a circuit of the length driven`() {
        val lap = record(fixes(0.0, path.lengthMetres + 100))
        assertTrue(lap.closed)
        val course = lap.course(id = "lap-1", name = "Paddock", createdAtMillis = 5L)!!
        assertTrue(course.closed)
        assertEquals(CourseSource.SIGHTING_LAP, course.source)
        assertTrue(abs(course.lengthMetres - path.lengthMetres) < 20, "length ${course.lengthMetres} vs ${path.lengthMetres}")
        // Fixes after it closed don't add to it.
        assertEquals(course.points.size, lap.add(fixes(200.0, 210.0).first()).course("lap-1", "Paddock", 5L)!!.points.size)
    }

    @Test
    fun `passing near the start too soon, or the other way, doesn't close it`() {
        assertTrue(!record(fixes(0.0, 200.0)).closed)
        // Out and back past the start, heading the opposite way.
        val outAndBack = record(fixes(0.0, 200.0) + fixes(0.0, 200.0, reverse = true).reversed().map { it.copy(timeMillis = it.timeMillis + 60_000) })
        assertTrue(!outAndBack.closed)
    }

    @Test
    fun `finished by hand, the line so far is a point-to-point course`() {
        val lap = record(fixes(0.0, 300.0))
        val course = lap.course("lap-2", "Sprint", 0L)!!
        assertTrue(!course.closed)
        assertTrue(abs(course.lengthMetres - 300.0) < 15)
    }

    @Test
    fun `fixes too close together or too rough are left out, and a few metres is no course`() {
        val jittery = record(fixes(0.0, 100.0, step = 1.0))
        assertTrue(jittery.points.size <= 100 / 3 + 2, "points ${jittery.points.size}")
        assertEquals(0, record(fixes(0.0, 100.0, accuracy = 40.0)).points.size)
        assertNull(record(fixes(0.0, 30.0)).course("x", "x", 0L))
    }

    @Test
    fun `points keep the driven order`() {
        val lap = record(fixes(0.0, 100.0))
        assertEquals(LatLng(path.toLatLng(path.xs[0], path.ys[0]).lat, path.toLatLng(path.xs[0], path.ys[0]).lng), lap.points.first())
    }
}
