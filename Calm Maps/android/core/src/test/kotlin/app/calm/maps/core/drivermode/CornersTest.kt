package app.calm.maps.core.drivermode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Corners found from a course's shape: where they are, which way, and how tight (ADR 0009 decision 1). */
class CornersTest {
    private fun corners(shape: Shapes, closed: Boolean = false) = Corners.find(CoursePath.of(shape.course(closed)))

    private fun assertNear(expected: Double, actual: Double, tolerance: Double, what: String) =
        assertTrue(kotlin.math.abs(actual - expected) <= tolerance * expected, "$what: expected about $expected, got $actual")

    @Test
    fun `one arc between straights is one corner of that radius and angle`() {
        val found = corners(Shapes().straight(200.0).left(45.0, 90.0).straight(200.0))
        assertEquals(1, found.size)
        val corner = found.single()
        assertEquals(Turn.LEFT, corner.turn)
        assertNear(45.0, corner.radiusMetres, 0.12, "radius")
        assertNear(90.0, corner.angleDegrees, 0.08, "angle")
        assertTrue(corner.startMetres in 180.0..215.0, "starts near the end of the first straight: ${corner.startMetres}")
    }

    @Test
    fun `radius is measured from tight hairpins to fast sweepers, and right-handers turn right`() {
        for ((radius, degrees) in listOf(15.0 to 180.0, 30.0 to 90.0, 80.0 to 60.0, 200.0 to 40.0)) {
            val corner = corners(Shapes().straight(150.0).right(radius, degrees).straight(150.0)).single()
            assertEquals(Turn.RIGHT, corner.turn, "R $radius")
            assertNear(radius, corner.radiusMetres, 0.15, "R $radius radius")
            assertNear(degrees, corner.angleDegrees, 0.08, "R $radius angle")
        }
    }

    @Test
    fun `a straight and a gentle bend have no corners`() {
        assertEquals(emptyList(), corners(Shapes().straight(500.0)))
        assertEquals(emptyList(), corners(Shapes().straight(200.0).left(300.0, 10.0).straight(200.0)), "10 degrees is noise")
        assertEquals(emptyList(), corners(Shapes().straight(200.0).left(600.0, 40.0).straight(200.0)), "600 m radius is a straight")
    }

    @Test
    fun `two bends the same way close together are one corner, apart they are two`() {
        assertEquals(1, corners(Shapes().straight(150.0).left(40.0, 45.0).straight(10.0).left(40.0, 45.0).straight(150.0)).size)
        assertEquals(2, corners(Shapes().straight(150.0).left(40.0, 45.0).straight(60.0).left(40.0, 45.0).straight(150.0)).size)
    }

    @Test
    fun `a left then a right are two corners in order`() {
        val found = corners(Shapes().straight(150.0).left(50.0, 70.0).straight(40.0).right(25.0, 90.0).straight(150.0))
        assertEquals(listOf(Turn.LEFT, Turn.RIGHT), found.map { it.turn })
        assertTrue(found[0].endMetres < found[1].startMetres)
    }

    @Test
    fun `on a circuit a corner across the start line is one corner, and the turns add up to a full circle`() {
        // A 4-corner rounded square, starting halfway round its first corner.
        val shape = Shapes().left(40.0, 45.0).straight(200.0).left(40.0, 90.0).straight(200.0).left(40.0, 90.0)
            .straight(200.0).left(40.0, 90.0).straight(200.0).left(40.0, 45.0)
        val found = corners(shape, closed = true)
        assertEquals(4, found.size)
        assertTrue(found.all { it.turn == Turn.LEFT })
        assertNear(360.0, found.sumOf { it.angleDegrees }, 0.05, "total turn")
        assertNear(40.0, found.minOf { it.radiusMetres }, 0.15, "radius")
    }

    @Test
    fun `a corner whose last third is much tighter tightens, the other way round it opens`() {
        val tightening = Shapes().straight(150.0).right(120.0, 30.0).right(60.0, 30.0).right(25.0, 50.0).straight(150.0)
        val corner = corners(tightening).single()
        assertTrue(corner.tightens, "tightens: $corner")
        assertTrue(!corner.opens)
        val opening = Shapes().straight(150.0).right(25.0, 50.0).right(60.0, 30.0).right(120.0, 30.0).straight(150.0)
        assertTrue(corners(opening).single().opens)
        assertTrue(!corners(Shapes().straight(150.0).right(45.0, 90.0).straight(150.0)).single().let { it.tightens || it.opens })
    }

    @Test
    fun `turning 100 degrees or more is long`() {
        assertTrue(corners(Shapes().straight(150.0).left(150.0, 120.0).straight(150.0)).single().long)
        assertTrue(!corners(Shapes().straight(150.0).left(150.0, 60.0).straight(150.0)).single().long)
    }

    @Test
    fun `a corner with a later part of the course just inside its apex says don't cut`() {
        // A cone-course spiral: round three lefts, then a last leg running east about 9 m inside the first corner.
        val spiral = Shapes().straight(100.0).left(20.0, 90.0).straight(60.0).left(20.0, 90.0).straight(40.0)
            .left(20.0, 90.0).straight(48.0).left(20.0, 90.0).straight(48.0)
        val found = corners(spiral)
        assertEquals(4, found.size)
        assertEquals(listOf(true, false), found.take(2).map { it.dontCut })
        val open = corners(Shapes().straight(150.0).left(40.0, 90.0).straight(150.0))
        assertTrue(!open.single().dontCut)
    }

    @Test
    fun `Sandown as mapped in OpenStreetMap reads like Sandown`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/drivermode/sandown-overpass.json")).readBytes().decodeToString()
        val sandown = OverpassCourses.parse(text).single()
        val found = Corners.find(CoursePath.of(sandown), sandown.smoothingMetres)
        assertTrue(found.size in 10..16, "corners: ${found.size}")
        // An anticlockwise lap (as its oneway ways run): the lefts outweigh the rights by one full turn.
        val net = found.sumOf { if (it.turn == Turn.LEFT) it.angleDegrees else -it.angleDegrees }
        assertNear(360.0, net, 0.06, "net turn")
        assertTrue(found.any { it.turn == Turn.RIGHT })
        // Its slow corners are tight (radius 10-25 m); the long straights hold no corner at all.
        assertTrue(found.minOf { it.radiusMetres } in 10.0..25.0)
        assertTrue(found.count { GradeScale.ONE_TO_SIX.grade(it.radiusMetres) <= 2 } >= 4)
        val gaps = found.zipWithNext { a, b -> b.startMetres - a.endMetres }
        assertTrue(gaps.count { it > 600 } >= 2, "two long straights: $gaps")
    }
}
