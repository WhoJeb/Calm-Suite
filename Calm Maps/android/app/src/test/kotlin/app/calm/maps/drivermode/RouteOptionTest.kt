package app.calm.maps.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Driver mode's "Your route to …" (ADR 0009 amendment): which road route it offers pace notes on. */
class RouteOptionTest {
    private val here = Stop.here(LatLng(-37.81, 144.96))
    private val mums = Stop(LatLng(-37.85, 145.0), Place(LatLng(-37.85, 145.0), name = "Mum's", source = PlaceSource.USER))
    private val servo = Stop(LatLng(-37.83, 144.98), Place(LatLng(-37.83, 144.98), name = "Servo", source = PlaceSource.USER))

    @Test
    fun `the drive in progress comes first`() {
        val driving = Trip(listOf(servo, mums))
        val option = RouteOption.of(drive = driving, planned = ActiveTrip(Trip(listOf(here, servo)), driving = false))!!
        assertEquals("Your route to Mum's", option.title)
        assertEquals(driving, option.trip)
        assertEquals(true, option.driving)
    }

    @Test
    fun `a planned drive is offered without its start`() {
        val option = RouteOption.of(drive = null, planned = ActiveTrip(Trip(listOf(here, servo, mums)), driving = false))!!
        assertEquals("Your route to Mum's", option.title)
        assertEquals(listOf(servo, mums), option.trip.stops)
        assertEquals(false, option.driving)
    }

    @Test
    fun `a planned drive from a chosen start carries that start, and one from your location doesn't`() {
        val chosen = RouteOption.of(drive = null, planned = ActiveTrip(Trip(listOf(servo, mums)), driving = false))!!
        assertEquals(listOf(mums), chosen.trip.stops)
        assertEquals(servo.position, chosen.start)
        assertNull(RouteOption.of(drive = null, planned = ActiveTrip(Trip(listOf(here, mums)), driving = false))!!.start)
    }

    @Test
    fun `walks, rides and plans with nowhere to go aren't offered`() {
        assertNull(RouteOption.of(drive = Trip(listOf(mums), mode = TravelMode.WALKING), planned = null))
        assertNull(RouteOption.of(drive = null, planned = ActiveTrip(Trip(listOf(here, mums), mode = TravelMode.CYCLING), driving = false)))
        assertNull(RouteOption.of(drive = null, planned = ActiveTrip(Trip(listOf(here)), driving = false)))
        assertNull(RouteOption.of(drive = null, planned = null))
    }

    @Test
    fun `a destination with no name is your destination`() {
        val option = RouteOption.of(drive = Trip(listOf(Stop(LatLng(-37.9, 145.1)))), planned = null)!!
        assertEquals("Your route to your destination", option.title)
    }
}
