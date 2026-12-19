package app.calm.maps.drivermode

import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.CourseSource
import app.calm.maps.core.drivermode.DriverFrame
import app.calm.maps.core.drivermode.SightingLap
import app.calm.maps.core.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

/** What Driver mode's screen and notification say (mockups 10–12). */
class DriverModeTextTest {
    @Test
    fun `lap times read to a tenth`() {
        assertEquals("1:42.3", DriverModeText.lapTime(102_340))
        assertEquals("58.0", DriverModeText.lapTime(57_960))
        assertEquals("2:00.0", DriverModeText.lapTime(119_980))
    }

    @Test
    fun `a call splits into its first corner, big, and the corners chained to it`() {
        assertEquals("4 left" to "into 3 right into 3 left", DriverModeText.callParts("4 left into 3 right into 3 left"))
        assertEquals("long 8 right, don't cut" to null, DriverModeText.callParts("long 8 right, don't cut"))
        assertEquals("2 right" to "and 1 left", DriverModeText.callParts("2 right and 1 left"))
    }

    @Test
    fun `a course's line says how long, what kind and how far`() {
        val loop = Course("a", "Sandown", listOf(LatLng(-37.95, 145.16), LatLng(-37.96, 145.16), LatLng(-37.96, 145.17)), true, CourseSource.OSM)
        assertEquals("3.4 km circuit · 13 km away", DriverModeText.courseLine(loop, awayMetres = 13_200.0))
        val sprint = loop.copy(points = loop.points.take(2), closed = false, source = CourseSource.SIGHTING_LAP)
        assertEquals("1.11 km point to point · sighting lap", DriverModeText.courseLine(sprint, awayMetres = null))
    }

    @Test
    fun `the notification says what is running`() {
        val course = Course("a", "Sandown", listOf(LatLng(-37.95, 145.16), LatLng(-37.96, 145.16)), true, CourseSource.OSM)
        val frame = DriverFrame(emptyList(), onCourse = true, located = true, speedMps = 30.0, lap = 3, lapStartMillis = 0,
            lastLapMillis = 101_000, bestLapMillis = 100_800, finished = false, timeMillis = 0)
        assertEquals(DriverModeText.Lines("Driver mode · Sandown", "Lap 3 · best 1:40.8"),
            DriverModeText.notification(DriverMode.Run.Driving(course, app.calm.maps.core.drivermode.GradeScale.ONE_TO_SIX), frame, SightingLap.START))
        assertEquals("Recording a sighting lap", DriverModeText.notification(DriverMode.Run.Recording, null, SightingLap.START).title)
    }
}
