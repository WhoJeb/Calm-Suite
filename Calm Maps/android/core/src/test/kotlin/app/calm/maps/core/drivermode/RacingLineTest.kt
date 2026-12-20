package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The racing line round a course: where it runs, what colour it is, and the track drawn round it (ADR 0009 amendment). */
class RacingLineTest {
    private val usable = RacingLines.TRACK_HALF_WIDTH_METRES - RacingLines.CAR_HALF_WIDTH_METRES

    /** A course measured against its own centreline: how far left of it, and how far along, a point is. */
    private class Measure(course: Course) {
        val path = CoursePath.of(course)

        fun offset(point: LatLng): Double {
            val k = nearestIndex(point)
            val (x, y) = path.toLocal(point)
            val h = path.headingAt(k)
            return (x - path.xs[k]) * -sin(h) + (y - path.ys[k]) * cos(h)
        }

        fun along(point: LatLng): Double = path.alongOf(nearestIndex(point))

        fun distance(point: LatLng): Double {
            val (x, y) = path.toLocal(point)
            val k = nearestIndex(point)
            return hypot(x - path.xs[k], y - path.ys[k])
        }

        private fun nearestIndex(point: LatLng): Int {
            val (x, y) = path.toLocal(point)
            return (0 until path.size).minByOrNull { hypot(path.xs[it] - x, path.ys[it] - y) }!!
        }
    }

    private fun linePoints(line: RacingLine) = line.parts.flatMap { it.points }

    /** Each part with where it starts and ends along the course. */
    private fun spans(line: RacingLine, measure: Measure) =
        line.parts.map { Triple(it.phase, measure.along(it.points.first()), measure.along(it.points.last())) }

    @Test
    fun `on a straight the line keeps to the middle, all throttle, with no corners`() {
        val course = Shapes().straight(500.0).course()
        val line = RacingLines.of(course)
        val measure = Measure(course)
        assertTrue(linePoints(line).all { abs(measure.offset(it)) < 0.01 })
        assertEquals(listOf(LinePhase.THROTTLE), line.parts.map { it.phase })
        assertEquals(emptyList(), line.kerbs)
        assertEquals(emptyList(), line.apexes)
    }

    @Test
    fun `round a left-hander the line runs wide, clips the inside at the apex and runs wide again`() {
        val course = Shapes().straight(300.0).left(45.0, 90.0).straight(300.0).course()
        val line = RacingLines.of(course)
        val measure = Measure(course)
        val arcStart = 300.0
        val arcEnd = 300.0 + 45.0 * PI / 2

        val apex = line.apexes.single()
        assertTrue(measure.offset(apex) > 0.8 * usable, "apex on the inside (left): ${measure.offset(apex)}")
        assertTrue(measure.along(apex) in arcStart..arcEnd, "apex within the corner: ${measure.along(apex)}")
        val points = linePoints(line)
        val entry = points.filter { measure.along(it) in arcStart - 80..arcStart }.minOf { measure.offset(it) }
        val exit = points.filter { measure.along(it) in arcEnd..arcEnd + 80 }.minOf { measure.offset(it) }
        assertTrue(entry < -0.7 * usable, "turns in from the outside (right): $entry")
        assertTrue(exit < -0.7 * usable, "runs out to the outside: $exit")

        val spans = spans(line, measure)
        val apexAlong = measure.along(apex)
        assertTrue(spans.any { (phase, from, _) -> phase == LinePhase.BRAKE && from < arcStart }, "brakes before: $spans")
        assertTrue(spans.any { (phase, from, to) -> phase == LinePhase.CORNER && apexAlong in from..to }, "corners round the apex: $spans")
        assertEquals(listOf(LinePhase.THROTTLE, LinePhase.BRAKE, LinePhase.CORNER, LinePhase.THROTTLE), spans.map { it.first })
        assertTrue(spans.any { (phase, _, to) -> phase == LinePhase.THROTTLE && to > apexAlong && to > arcEnd }, "throttle after: $spans")

        val kerb = line.kerbs.single()
        assertTrue(kerb.all { point -> line.leftEdge.any { hypot(it.lat - point.lat, it.lng - point.lng) < 1e-9 } }, "kerb on the left edge")
        assertTrue(kerb.all { abs(measure.along(it) - apexAlong) <= RacingLines.KERB_HALF_LENGTH_METRES + 8 }, "kerb round the apex")
    }

    @Test
    fun `a right-hander mirrors a left-hander`() {
        for (shape in listOf(
            { left: Boolean -> Shapes().straight(300.0).arc(45.0, 90.0, left).straight(300.0) },
            { left: Boolean -> Shapes().straight(300.0).arc(15.0, 180.0, left).straight(300.0) },
        )) {
            val leftCourse = shape(true).course()
            val rightCourse = shape(false).course()
            val left = RacingLines.of(leftCourse)
            val right = RacingLines.of(rightCourse)
            val leftOffsets = linePoints(left).map { Measure(leftCourse).offset(it) }
            val rightOffsets = linePoints(right).map { Measure(rightCourse).offset(it) }
            assertEquals(leftOffsets.size, rightOffsets.size)
            leftOffsets.zip(rightOffsets).forEach { (l, r) -> assertTrue(abs(l + r) < 0.05, "mirrored: $l, $r") }
            assertEquals(left.parts.map { it.phase }, right.parts.map { it.phase })
            assertTrue(Measure(leftCourse).offset(left.apexes.single()) > 0.8 * usable)
            assertTrue(Measure(rightCourse).offset(right.apexes.single()) < -0.8 * usable)
            val rightKerb = right.kerbs.single()
            assertTrue(rightKerb.all { point -> right.rightEdge.any { hypot(it.lat - point.lat, it.lng - point.lng) < 1e-9 } })
        }
    }

    @Test
    fun `the line never leaves the usable track, and the edges are the half width out`() {
        val shapes = listOf(
            Shapes().straight(100.0).left(15.0, 180.0).straight(60.0).right(30.0, 120.0).straight(40.0).left(80.0, 60.0).straight(100.0).course(),
            stadium().course(closed = true),
        )
        for (course in shapes) {
            val line = RacingLines.of(course)
            val measure = Measure(course)
            // Smoothing the centreline pulls a 15 m hairpin's middle in by about 0.3 m.
            linePoints(line).forEach { assertTrue(measure.distance(it) <= usable + 0.4, "inside the track: ${measure.distance(it)}") }
            for (edge in listOf(line.leftEdge, line.rightEdge)) {
                edge.forEach { assertTrue(abs(measure.distance(it) - RacingLines.TRACK_HALF_WIDTH_METRES) < 0.6, "edge: ${measure.distance(it)}") }
            }
            assertTrue(line.leftEdge.all { measure.offset(it) > 0 } && line.rightEdge.all { measure.offset(it) < 0 })
        }
    }

    @Test
    fun `round a stadium circuit the line covers the lap, with an apex and a kerb on the inside of each end`() {
        val course = stadium().course(closed = true)
        val line = RacingLines.of(course)
        val measure = Measure(course)
        assertEquals(line.parts.first().points.first(), line.parts.last().points.last(), "back to the start")
        line.parts.zipWithNext { a, b -> assertEquals(a.points.last(), b.points.first(), "parts join") }
        val drawn = line.parts.sumOf { part -> part.points.zipWithNext { a, b -> distance(a, b) }.sum() }
        assertTrue(abs(drawn - course.lengthMetres) < 0.1 * course.lengthMetres, "a whole lap: $drawn of ${course.lengthMetres}")
        assertEquals(setOf(LinePhase.BRAKE, LinePhase.CORNER, LinePhase.THROTTLE), line.parts.map { it.phase }.toSet())

        assertEquals(2, line.apexes.size)
        assertEquals(2, line.kerbs.size)
        // An anticlockwise lap: the inside is on the left, toward the middle.
        assertTrue(line.apexes.all { measure.offset(it) > 0.8 * usable })
        assertTrue(line.kerbs.flatten().all { measure.offset(it) > 0 })
        assertEquals(line.leftEdge.first(), line.leftEdge.last())
        assertEquals(line.rightEdge.first(), line.rightEdge.last())
    }

    @Test
    fun `Sandown gets an apex and a kerb on most of its corners`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/drivermode/sandown-overpass.json")).readBytes().decodeToString()
        val sandown = OverpassCourses.parse(text).single()
        val line = RacingLines.of(sandown)
        assertTrue(line.apexes.size in 6..16, "apexes: ${line.apexes.size}")
        assertEquals(line.apexes.size, line.kerbs.size)
        assertTrue(line.parts.count { it.phase == LinePhase.BRAKE } >= 4)
    }

    @Test
    fun `odd courses don't break it`() {
        val origin = LatLng(-37.95, 145.16)
        val odd = listOf(
            Course("tiny", "Tiny", listOf(origin, LatLng(-37.95, 145.16005)), closed = false, source = CourseSource.OSM),
            Course("tiny-loop", "Tiny loop", listOf(origin, LatLng(-37.95, 145.16005), LatLng(-37.95005, 145.16)), closed = true, source = CourseSource.OSM),
            Course("dupes", "Duplicates", Shapes().straight(100.0).left(30.0, 90.0).straight(100.0).points().flatMap { listOf(it, it) }, closed = false, source = CourseSource.OSM),
            circle(60.0, 0.0, 0).course(),
            noisyLap(),
        )
        for (course in odd) {
            val line = RacingLines.of(course)
            val all = linePoints(line) + line.leftEdge + line.rightEdge + line.kerbs.flatten() + line.apexes
            assertTrue(all.isNotEmpty() && all.all { !it.lat.isNaN() && !it.lng.isNaN() }, course.name)
            assertTrue(line.parts.isNotEmpty(), course.name)
            val measure = Measure(course)
            linePoints(line).forEach { assertTrue(measure.distance(it) <= usable + 1.0, "${course.name}: ${measure.distance(it)}") }
        }
    }

    @Test
    fun `a 5 km wiggly circuit is worked out quickly`() {
        val course = circle(800.0, 30.0, 25).course()
        assertTrue(course.lengthMetres > 5000)
        RacingLines.of(course) // warm up
        val started = System.nanoTime()
        val line = RacingLines.of(course)
        val millis = (System.nanoTime() - started) / 1e6
        println("racing line round ${course.lengthMetres.toInt()} m: ${"%.1f".format(millis)} ms, ${line.parts.size} parts, ${line.apexes.size} apexes")
        assertTrue(millis < 1000, "took $millis ms")
        assertTrue(line.apexes.isNotEmpty())
    }

    /** A rounded rectangle, anticlockwise: two 250 m straights and two 180° ends of radius 40 m. */
    private fun stadium() = Shapes().straight(125.0).left(40.0, 180.0).straight(250.0).left(40.0, 180.0).straight(125.0)

    /** A closed loop of [radius] metres, its radius wiggling by [wiggle] metres [waves] times round. */
    private fun circle(radius: Double, wiggle: Double, waves: Int): Loop = Loop { t -> radius + wiggle * sin(waves * t) }

    /** A recorded lap round the stadium: a point every 8 m or so, each up to 2 m off. */
    private fun noisyLap(): Course {
        val random = java.util.Random(7)
        val points = stadium().points().filterIndexed { i, _ -> i % 3 == 0 }.map {
            LatLng(it.lat + (random.nextDouble() - 0.5) * 4 / METRES_PER_DEGREE, it.lng + (random.nextDouble() - 0.5) * 4 / METRES_PER_DEGREE)
        }
        return Course("lap", "Noisy lap", points, closed = true, source = CourseSource.SIGHTING_LAP)
    }

    /** A closed loop round a middle near Sandown, its radius a function of the angle round. */
    private class Loop(private val radiusAt: (Double) -> Double) {
        fun course(): Course {
            val origin = LatLng(-37.95, 145.16)
            val points = (0 until 2000).map { k ->
                val t = 2 * PI * k / 2000
                val r = radiusAt(t)
                LatLng(origin.lat + r * sin(t) / METRES_PER_DEGREE, origin.lng + r * cos(t) / (METRES_PER_DEGREE * cos(origin.lat * PI / 180)))
            }
            return Course("loop", "Loop", points, closed = true, source = CourseSource.OSM)
        }
    }

    private fun distance(a: LatLng, b: LatLng) = app.calm.maps.core.geo.Geo.distanceMetres(a, b)
}
