package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.test.Test
import kotlin.test.assertEquals

/** Planning a trip on the route preview: the start is a stop too, so it can be dragged and reversed. */
class TripPlanTest {
    private fun place(lat: Double, lng: Double, label: String) = Place(LatLng(lat, lng), label = label, source = PlaceSource.USER)

    private val mums = Stop(place(-37.8136, 144.9631, "Mum's"))
    private val servo = Stop(place(-37.80, 144.95, "Servo"))
    private val work = Stop(place(-37.82, 144.97, "Work"))
    private val here = Stop.here(LatLng(-37.79, 144.98))

    @Test
    fun aSavedListBecomesATripInTheListsOrder() {
        val list = listOf(place(-37.80, 144.95, "Servo"), place(-37.82, 144.97, "Work"), place(-37.8136, 144.9631, "Mum's"))
        val trip = Trip.fromPlaces(list, name = "Sunday")
        assertEquals(listOf("Servo", "Work", "Mum's"), trip.stops.map { it.name })
        assertEquals("Sunday", trip.name)
    }

    @Test
    fun aNewStopGoesInBeforeTheDestination() {
        val plan = Trip(listOf(here, mums))
        assertEquals(listOf(here, servo, mums), plan.addStop(servo).stops)
        assertEquals(listOf(here, servo, work, mums), plan.addStop(servo).addStop(work).stops)
    }

    @Test
    fun aNewStopOnAPlanWithOnlyTheStartBecomesTheDestination() {
        assertEquals(listOf(here, servo), Trip(listOf(here)).addStop(servo).stops)
        assertEquals(listOf(servo), Trip(emptyList()).addStop(servo).stops)
    }

    @Test
    fun thePlanIsRoutedFromItsFirstStopThroughTheRest() {
        val plan = Trip(listOf(here, servo, mums), mode = TravelMode.CYCLING)
        val routed = plan.routed()!!
        assertEquals(here.position, routed.start)
        assertEquals(Trip(listOf(servo, mums), mode = TravelMode.CYCLING), routed.trip)
    }

    @Test
    fun aReversedPlanStartsAtTheOldDestinationAndEndsWhereYouAre() {
        val routed = Trip(listOf(here, mums)).reverse().routed()!!
        assertEquals(mums.position, routed.start)
        assertEquals(listOf(here), routed.trip.stops)
    }

    @Test
    fun aPlanWithNowhereToGoHasNoRoute() {
        assertEquals(null, Trip(listOf(here)).routed())
        assertEquals(null, Trip(emptyList()).routed())
    }

    @Test
    fun aNewFixMovesYourLocationAndNothingElse() {
        val moved = LatLng(-37.70, 144.90)
        val plan = Trip(listOf(servo, here, mums)).withHereAt(moved)
        assertEquals(listOf(servo, Stop.here(moved), mums), plan.stops)
    }

    @Test
    fun aDriveResumesFromYourLocationToTheStopsNotYetReached() {
        val driven = Trip(listOf(servo, work, mums), avoid = setOf(Avoid.TOLLS), name = "Sunday")
        val resumed = driven.resumePlan(reached = 1, here = here.position)
        assertEquals(listOf(here, work, mums), resumed.stops)
        assertEquals(setOf(Avoid.TOLLS), resumed.avoid)
        assertEquals("Sunday", resumed.name)
        assertEquals(listOf(here), driven.resumePlan(reached = 5, here = here.position).stops)
    }

    @Test
    fun aSavedTripIsOfferedANameFromItsStops() {
        assertEquals("To Mum's via Servo", Trip(listOf(here, servo, mums)).suggestedName())
        assertEquals("To Mum's via Servo and Work", Trip(listOf(here, servo, work, mums)).suggestedName())
        val long = Trip(listOf(here, servo, work, servo, work, mums))
        assertEquals("To Mum's, 5 stops", long.suggestedName())
    }

    @Test
    fun stopsWithoutNamesAreCountedInstead() {
        val corner = Stop(LatLng(-37.81, 144.96))
        assertEquals("To Mum's, 2 stops", Trip(listOf(here, corner, mums)).suggestedName())
        assertEquals("Trip of 2 stops", Trip(listOf(mums, corner, here)).suggestedName())
    }
}
