package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TripTest {
    private fun stop(lat: Double, lng: Double, label: String) =
        Stop(Place(LatLng(lat, lng), label = label, source = PlaceSource.USER))

    private val mums = stop(-37.8136, 144.9631, "Mum's")
    private val servo = stop(-37.80, 144.95, "Servo")
    private val work = stop(-37.82, 144.97, "Work")

    @Test
    fun theDestinationIsTheLastStop() {
        val trip = Trip(listOf(servo, mums))
        assertEquals(mums, trip.destination)
    }

    @Test
    fun anEmptyTripHasNoDestination() {
        assertNull(Trip(emptyList()).destination)
    }

    @Test
    fun addingAStopAppendsItAsTheNewDestination() {
        val trip = Trip(listOf(servo)).add(mums)
        assertEquals(listOf(servo, mums), trip.stops)
        assertEquals(mums, trip.destination)
    }

    @Test
    fun aStopCanBeAddedPartWayThrough() {
        val trip = Trip(listOf(servo, mums)).add(work, at = 1)
        assertEquals(listOf(servo, work, mums), trip.stops)
    }

    @Test
    fun removingAStopKeepsTheOthersInOrder() {
        val trip = Trip(listOf(servo, work, mums)).remove(1)
        assertEquals(listOf(servo, mums), trip.stops)
    }

    @Test
    fun removingTheOnlyStopLeavesAnEmptyTrip() {
        val trip = Trip(listOf(mums)).remove(0)
        assertEquals(emptyList(), trip.stops)
        assertNull(trip.destination)
    }

    @Test
    fun movingAStopReordersLikeADrag() {
        val trip = Trip(listOf(servo, work, mums))
        assertEquals(listOf(work, mums, servo), trip.move(from = 0, to = 2).stops)
        assertEquals(listOf(mums, servo, work), trip.move(from = 2, to = 0).stops)
        assertEquals(trip, trip.move(from = 1, to = 1))
    }

    @Test
    fun reversingFlipsTheStopOrder() {
        val trip = Trip(listOf(servo, work, mums)).reverse()
        assertEquals(listOf(mums, work, servo), trip.stops)
        assertEquals(servo, trip.destination)
    }

    @Test
    fun reversingAOneStopTripChangesNothing() {
        val trip = Trip(listOf(mums))
        assertEquals(trip, trip.reverse())
    }

    @Test
    fun editsKeepTheTripsOtherSettings() {
        val trip = Trip(listOf(servo, mums), mode = TravelMode.CYCLING, avoid = setOf(Avoid.TOLLS), name = "Sunday")
        val reversed = trip.reverse()
        assertEquals(TravelMode.CYCLING, reversed.mode)
        assertEquals(setOf(Avoid.TOLLS), reversed.avoid)
        assertEquals("Sunday", reversed.name)
    }

    @Test
    fun indexesOutsideTheTripAreRejected() {
        val trip = Trip(listOf(servo, mums))
        assertFailsWith<IndexOutOfBoundsException> { trip.remove(2) }
        assertFailsWith<IndexOutOfBoundsException> { trip.move(from = 0, to = 2) }
        assertFailsWith<IndexOutOfBoundsException> { trip.add(work, at = 3) }
    }
}
