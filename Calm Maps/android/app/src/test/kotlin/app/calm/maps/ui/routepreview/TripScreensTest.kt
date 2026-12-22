package app.calm.maps.ui.routepreview

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Trip
import app.calm.maps.ui.savedlists.tripLine
import org.junit.Assert.assertEquals
import org.junit.Test

class TripScreensTest {
    private fun stop(label: String, lat: Double) = Stop(Place(LatLng(lat, 144.96), label = label, source = PlaceSource.USER))

    private val mums = stop("Mum's", -37.81)
    private val servo = stop("Servo", -37.80)
    private val now = LatLng(-37.70, 144.90)

    @Test
    fun aTripFromAPlaceCardStartsFromYourLocation() {
        assertEquals(Trip(listOf(Stop.here(now), mums), avoid = setOf(Avoid.RIGHT_TURNS)), initialPlan(Trip(listOf(mums)), now))
    }

    @Test
    fun aSavedPlanKeepsYourLocationWhereItWasPut() {
        val reversed = Trip(listOf(mums, Stop.here(LatLng(-37.79, 144.98))), name = "Home from Mum's")
        assertEquals(Trip(listOf(mums, Stop.here(now)), name = "Home from Mum's"), initialPlan(reversed, now))
    }

    @Test
    fun resumeNamesTheTripByWhatIsLeft() {
        assertEquals("To Mum's", resumeTitle(ActiveTrip(Trip(listOf(servo, mums)), driving = true, reached = 1)))
        assertEquals("Sunday", resumeTitle(ActiveTrip(Trip(listOf(servo, mums), name = "Sunday"), driving = true)))
    }

    @Test
    fun aSavedTripReadsAsItsStops() {
        val corner = Stop(Place(LatLng(-37.82, 144.97), Address(houseNumber = "3", street = "King St"), source = PlaceSource.USER))
        assertEquals("3 stops \u00B7 Servo, King St, Mum's", tripLine(Trip(listOf(Stop.here(now), servo, corner, mums))))
        assertEquals("1 stop", tripLine(Trip(listOf(Stop(LatLng(-37.8, 144.9))))))
    }
}
