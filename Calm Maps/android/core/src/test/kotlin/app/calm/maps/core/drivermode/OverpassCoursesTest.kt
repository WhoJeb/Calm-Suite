package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Circuits near you from OpenStreetMap: Overpass's raceway ways joined into courses (ADR 0009 decision 5). */
class OverpassCoursesTest {
    private fun sample(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/drivermode/$name")) { "missing sample $name" }.readBytes().decodeToString()

    @Test
    fun `Sandown's three named ways join into one 3 point 15 km circuit, driven the way they point`() {
        val courses = OverpassCourses.parse(sample("sandown-overpass.json"))
        // The pit lane and the disused private loop are left out.
        assertEquals(listOf("Sandown Motor Circuit"), courses.map { it.name })
        val sandown = courses.single()
        assertTrue(sandown.closed)
        assertEquals(CourseSource.OSM, sandown.source)
        assertTrue(sandown.lengthMetres in 3_130.0..3_180.0, "length ${sandown.lengthMetres}")
        // Starts where the first way (25927060, the main straight) starts, and runs as its oneway says.
        assertEquals(LatLng(-37.9477921, 145.1644201), sandown.points.first())
        assertEquals(LatLng(-37.9503894, 145.1696361), sandown.points[45])
        assertEquals("osm-25927060", sandown.id)
    }

    private fun way(id: Long, tags: String, vararg points: Pair<Double, Double>) =
        """{"type":"way","id":$id,"tags":{$tags},"geometry":[${points.joinToString(",") { """{"lat":${it.first},"lon":${it.second}}""" }}]}"""

    private fun overpass(vararg ways: String) = """{"version":0.6,"elements":[${ways.joinToString(",")}]}"""

    // About 111 m per 0.001 degree of latitude.
    private val a = -37.900 to 145.000
    private val b = -37.902 to 145.000
    private val c = -37.902 to 145.003
    private val d = -37.900 to 145.003

    @Test
    fun `ways that aren't oneway are turned round to join, and an unnamed kart track gets a plain name`() {
        val json = overpass(
            way(1, """"highway":"raceway","sport":"karting"""", a, b),
            way(2, """"highway":"raceway","sport":"karting"""", d, c), // drawn backwards
            way(3, """"highway":"raceway","sport":"karting"""", c, b), // drawn backwards too
            way(4, """"highway":"raceway","sport":"karting"""", d, a),
        )
        val course = OverpassCourses.parse(json).single()
        assertTrue(course.closed)
        assertEquals("Karting track", course.name)
        assertEquals(listOf(a, b, c, d).map { LatLng(it.first, it.second) }, course.points)
    }

    @Test
    fun `an open chain is a point-to-point course, like a hill climb`() {
        val json = overpass(
            way(7, """"highway":"raceway","name":"Rob Roy Hill Climb"""", a, b),
            way(8, """"highway":"raceway","name":"Rob Roy Hill Climb"""", b, c),
        )
        val course = OverpassCourses.parse(json).single()
        assertTrue(!course.closed)
        assertEquals("Rob Roy Hill Climb", course.name)
        assertEquals(3, course.points.size)
    }

    @Test
    fun `other sports, pit lanes, disused ways and scraps under 200 m are left out`() {
        val json = overpass(
            way(1, """"highway":"raceway","sport":"bmx"""", a, b, c, d, a),
            way(2, """"highway":"raceway","sport":"rc_car"""", a, b, c, d, a),
            way(3, """"highway":"raceway","name":"Pit lane"""", a, b, c),
            way(4, """"highway":"raceway","disused":"yes"""", a, b, c),
            way(5, """"highway":"raceway","raceway":"pit_lane"""", a, b, c),
            way(6, """"highway":"raceway","name":"Stub"""", a, -37.9005 to 145.0),
            way(7, """"leisure":"track","sport":"athletics"""", a, b, c, d, a),
        )
        assertEquals(emptyList(), OverpassCourses.parse(json))
    }

    @Test
    fun `where a pit lane joins without a name of its own, the straightest way on is followed`() {
        // Main loop a-b-c-d-a; a spur leaves b sharply to the north-west, unnamed.
        val json = overpass(
            way(1, """"highway":"raceway","oneway":"yes"""", a, b),
            way(9, """"highway":"raceway","oneway":"yes"""", b, -37.9015 to 144.999),
            way(2, """"highway":"raceway","oneway":"yes"""", b, -37.904 to 145.0, c),
            way(3, """"highway":"raceway","oneway":"yes"""", c, d),
            way(4, """"highway":"raceway","oneway":"yes"""", d, a),
        )
        val course = OverpassCourses.parse(json).single()
        assertTrue(course.closed, "the loop, not the spur")
    }

    @Test
    fun `a motor-sport leisure track counts, and bad JSON gives nothing`() {
        val json = overpass(way(1, """"leisure":"track","sport":"motor","name":"Kart club"""", a, b, c, d, a))
        assertEquals(listOf("Kart club"), OverpassCourses.parse(json).map { it.name })
        assertEquals(emptyList(), OverpassCourses.parse("<html>busy</html>"))
    }
}
