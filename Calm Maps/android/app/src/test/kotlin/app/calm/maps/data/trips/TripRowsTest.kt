package app.calm.maps.data.trips

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

class TripRowsTest {
    private val now = Instant.parse("2026-12-19T09:41:00Z")
    private val cafe = Place(
        point = LatLng(-33.8978, 151.1794),
        address = Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
        name = "Marlowe & Finch",
        category = "cafe",
        source = PlaceSource.OSM,
        sourceId = "node/123",
        id = UUID.fromString("7f8a3c1e-0000-4000-8000-000000000001"),
        label = "Coffee",
        note = "Side door",
        phone = "+61 2 9000 0000",
        openingHours = "Mo-Fr 07:00-15:00",
    )
    private val plan = Trip(
        stops = listOf(Stop.here(LatLng(-33.89, 151.17)), Stop(LatLng(-33.90, 151.18)), Stop(cafe)),
        mode = TravelMode.CYCLING,
        avoid = setOf(Avoid.TOLLS, Avoid.FERRIES),
        departure = LocalDateTime.of(2026, 12, 20, 8, 0),
        name = "Sunday",
    )

    @Test
    fun aSavedTripComesBackAsItWasSaved() {
        val row = TripRows.toEntity(SavedTrip("t1", "Sunday", plan), now)
        assertEquals("t1", row.id)
        assertEquals(now.toEpochMilli(), row.updatedAt)
        val back = TripRows.toSavedTrip(row)!!
        assertEquals("Sunday", back.name)
        // A saved trip keeps its stops, mode and options, not when it left.
        assertEquals(plan.copy(departure = null), back.trip)
    }

    @Test
    fun theActiveTripComesBackWithItsProgress() {
        val active = ActiveTrip(plan, driving = true, reached = 2)
        assertEquals(active, TripRows.toActiveTrip(TripRows.toEntity(active, now)))
    }

    @Test
    fun aStopKeepsItsPlaceSnapshotAndYourLocationStaysYourLocation() {
        val back = TripRows.toActiveTrip(TripRows.toEntity(ActiveTrip(plan, driving = false), now))!!.trip.stops
        assertEquals(true, back[0].isHere)
        assertNull(back[1].place)
        assertEquals(cafe, back[2].place)
        assertEquals("Coffee", back[2].name)
    }

    @Test
    fun unreadableStopsGiveNoTripRatherThanACrash() {
        val row = TripRows.toEntity(ActiveTrip(plan, driving = false), now).copy(stops = "not json", mode = "HOVERCRAFT")
        assertNull(TripRows.toActiveTrip(row))
    }

    @Test
    fun anUnknownModeOrAvoidFromANewerAppReadsAsTheDefault() {
        val row = TripRows.toEntity(SavedTrip("t1", "Sunday", plan), now).copy(mode = "HOVERCRAFT", avoid = "TOLLS,LAVA")
        val trip = TripRows.toSavedTrip(row)!!.trip
        assertEquals(TravelMode.DRIVING, trip.mode)
        assertEquals(setOf(Avoid.TOLLS), trip.avoid)
    }
}
