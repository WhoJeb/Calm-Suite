package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Saved courses: one small JSON file each, so a course can be driven again with no signal (ADR 0009 decision 5). */
class CourseFileTest {
    private val course = Course(
        id = "lap-20261219-1",
        name = "Paddock \"B\" course",
        points = listOf(LatLng(-37.9477921, 145.1644201), LatLng(-37.9503894, 145.1696361), LatLng(-37.95, 145.17)),
        closed = true,
        source = CourseSource.SIGHTING_LAP,
        createdAtMillis = 1_766_000_000_000,
    )

    @Test
    fun `a course reads back exactly as it was saved`() {
        assertEquals(course, CourseFile.decode(CourseFile.encode(course)))
    }

    @Test
    fun `a damaged or foreign file reads as nothing rather than a broken course`() {
        assertNull(CourseFile.decode(""))
        assertNull(CourseFile.decode("{\"id\":\"x\"}"))
        assertNull(CourseFile.decode(CourseFile.encode(course).replace("145.1644201", "999.0")))
    }
}
