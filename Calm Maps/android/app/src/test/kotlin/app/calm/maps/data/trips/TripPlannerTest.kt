package app.calm.maps.data.trips

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class TripPlannerTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-19T09:41:00Z"), ZoneOffset.UTC)
    private fun stop(label: String, lat: Double) = Stop(Place(LatLng(lat, 144.96), label = label, source = PlaceSource.USER))

    private val here = Stop.here(LatLng(-37.79, 144.98))
    private val mums = stop("Mum's", -37.81)
    private val servo = stop("Servo", -37.80)

    private fun TestScope.planner(repository: TripRepository): TripPlanner {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return TripPlanner(repository, CoroutineScope(backgroundScope.coroutineContext + dispatcher), dispatcher)
    }

    @Test
    fun theSamePreviewGetsItsEditedPlanBackAfterPickingAStop() = runTest {
        val repository = StoredTripRepository(InMemoryTripsDao(), clock)
        val planner = planner(repository)
        val preview = Any()
        planner.open(preview) { Trip(listOf(here, mums)) }
        planner.addStop(servo)
        // Search was on top; the preview comes back and opens again.
        assertEquals(Trip(listOf(here, servo, mums)), planner.open(preview) { Trip(listOf(here, mums)) })
        // And it was kept on the phone as it changed.
        assertEquals(ActiveTrip(Trip(listOf(here, servo, mums)), driving = false), repository.active())
    }

    @Test
    fun aNewPreviewStartsAFreshPlan() = runTest {
        val planner = planner(StoredTripRepository(InMemoryTripsDao(), clock))
        planner.open(Any()) { Trip(listOf(here, mums)) }
        planner.addStop(servo)
        assertEquals(Trip(listOf(here, mums)), planner.open(Any()) { Trip(listOf(here, mums)) })
    }

    @Test
    fun aDriveCountsTheStopsItPassesAndForgetsTheTripOnArrival() = runTest {
        val repository = StoredTripRepository(InMemoryTripsDao(), clock)
        val planner = planner(repository)
        planner.driving(Trip(listOf(servo, mums)))
        planner.reachedStop()
        assertEquals(ActiveTrip(Trip(listOf(servo, mums)), driving = true, reached = 1), repository.active())
        planner.finish()
        assertNull(repository.active())
        assertNull(planner.resumable.value)
    }

    @Test
    fun aTripKeptFromLastTimeIsOfferedBack() = runTest {
        val repository = StoredTripRepository(InMemoryTripsDao(), clock)
        repository.setActive(ActiveTrip(Trip(listOf(servo, mums)), driving = true))
        val planner = planner(repository)
        assertEquals(ActiveTrip(Trip(listOf(servo, mums)), driving = true), planner.resumable.value)
    }

    @Test
    fun aOneStopPlanIsKeptButNotOfferedBack() = runTest {
        val planner = planner(StoredTripRepository(InMemoryTripsDao(), clock))
        planner.open(Any()) { Trip(listOf(here, mums)) }
        assertNull(planner.resumable.value)
    }
}
