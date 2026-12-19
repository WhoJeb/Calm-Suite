package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals

/** The distance and time between stops, shown under each stop on the route preview. */
class TripLegsTest {
    private val a = LatLng(-37.8180, 144.9650)
    private val b = LatLng(-37.8160, 144.9640)
    private val c = LatLng(-37.8150, 144.9670)
    private val d = LatLng(-37.8100, 144.9700)

    private fun leg(from: LatLng, to: LatLng, alongStart: Double, metres: Double, seconds: Double, stop: String?) = Leg(
        maneuvers = listOf(
            Maneuver(ManeuverType.DEPART, null, "Some St", metres, alongStart, from),
            Maneuver(ManeuverType.ARRIVE, null, null, 0.0, alongStart + metres, to, stopName = stop),
        ),
        distanceMetres = metres,
        durationSeconds = seconds,
        geometry = listOf(from, to),
    )

    private val toServo = leg(a, b, 0.0, 2_140.0, 370.0, "Servo")
    private val toWork = leg(b, c, 2_140.0, 640.0, 50.0, "Work")
    private val toMums = leg(c, d, 2_780.0, 14_600.0, 3_900.0, "Mum's")

    @Test
    fun eachLegReadsAsDistanceThenTime() {
        val route = Route(listOf(toServo, toWork, toMums), listOf(a, b, c, d))
        assertEquals(listOf("2.1 km · 6 min", "640 m · 1 min", "15 km · 1 h 5 min"), route.legSummaries())
    }

    @Test
    fun eachStopAfterTheFirstShowsTheLegThatReachesIt() {
        val route = Route(listOf(toServo, toMums), listOf(a, b, d))
        assertEquals(listOf(null, "2.1 km · 6 min", "15 km · 1 h 5 min"), stopLegLines(stopCount = 3, route = route))
    }

    @Test
    fun aOneStopTripShowsNoLegLines() {
        // Mockup 05's look: one destination has its time in the sheet, nothing under the stop.
        assertEquals(listOf(null, null), stopLegLines(stopCount = 2, route = Route(listOf(toServo), listOf(a, b))))
    }

    @Test
    fun noRouteYetOrAStaleOneShowsNoLegLines() {
        assertEquals(listOf(null, null, null), stopLegLines(stopCount = 3, route = null))
        // The plan has changed since this route came back: its legs no longer line up with the stops.
        val stale = Route(listOf(toServo, toWork, toMums), listOf(a, b, c, d))
        assertEquals(listOf(null, null, null), stopLegLines(stopCount = 3, route = stale))
    }
}
