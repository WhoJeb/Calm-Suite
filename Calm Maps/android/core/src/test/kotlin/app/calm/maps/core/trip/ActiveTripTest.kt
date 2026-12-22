package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Resume trip?": the trip being planned or driven, got back after backing out or the app being closed. */
class ActiveTripTest {
    private fun stop(lat: Double, lng: Double, label: String) = Stop(Place(LatLng(lat, lng), label = label, source = PlaceSource.USER))

    private val mums = stop(-37.8136, 144.9631, "Mum's")
    private val servo = stop(-37.80, 144.95, "Servo")
    private val then = LatLng(-37.79, 144.98)
    private val now = LatLng(-37.70, 144.90)

    @Test
    fun aPlanResumesFromWhereYouAreNow() {
        val active = ActiveTrip(Trip(listOf(Stop.here(then), servo, mums)), driving = false)
        assertEquals(Trip(listOf(Stop.here(now), servo, mums)), active.resume(now))
    }

    @Test
    fun aDriveResumesWithTheStopsNotYetReached() {
        val active = ActiveTrip(Trip(listOf(servo, mums)), driving = true, reached = 1)
        assertEquals(listOf(Stop.here(now), mums), active.resume(now).stops)
    }

    @Test
    fun anyDriveIsWorthResumingButOnlyAPlanWithSeveralStops() {
        assertTrue(ActiveTrip(Trip(listOf(mums)), driving = true).worthResuming)
        assertTrue(ActiveTrip(Trip(listOf(Stop.here(then), servo, mums)), driving = false).worthResuming)
        // Backing out of a one-stop preview is how you say no; it isn't offered back.
        assertFalse(ActiveTrip(Trip(listOf(Stop.here(then), mums)), driving = false).worthResuming)
        // Every stop already reached: nothing left to drive.
        assertFalse(ActiveTrip(Trip(listOf(servo, mums)), driving = true, reached = 2).worthResuming)
    }
}
