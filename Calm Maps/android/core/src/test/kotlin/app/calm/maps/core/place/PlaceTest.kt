package app.calm.maps.core.place

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceTest {
    private val newtown = Address(
        unit = "3", unitType = "unit", houseNumber = "12", street = "Smith St",
        locality = "Newtown", state = "NSW", postcode = "2042", country = "AU",
    )

    @Test
    fun addressKeyIsTheNormalisedUnitNumberStreetLocalityPostcodeCountry() {
        assertEquals("3|12|smith st|newtown|2042|au", newtown.addressKey)
    }

    @Test
    fun addressKeyIgnoresHowTheStreetTypeAndCaseWereWritten() {
        val typedLong = newtown.copy(street = "SMITH STREET", locality = "NEWTOWN")
        assertEquals(newtown.addressKey, typedLong.addressKey)
    }

    @Test
    fun addressKeyLeavesMissingPartsEmpty() {
        assertEquals("||smith st|fitzroy|3065|au", Address(street = "Smith St", locality = "Fitzroy", postcode = "3065").addressKey)
    }

    @Test
    fun aShownResultHasNoIdAndIsNotAnOwnPlace() {
        val result = Place(point = LatLng(-33.8978, 151.1794), address = newtown, source = PlaceSource.GNAF, sourceId = "GANSW123")
        assertNull(result.id)
        assertEquals(0, result.useCount)
        assertFalse(result.correctedByUser)
        assertFalse(result.isOwn)
    }

    @Test
    fun savedLabelledNotedOrFixedPlacesAreOwnPlaces() {
        val base = Place(point = LatLng(-33.8978, 151.1794), address = newtown, source = PlaceSource.USER)
        assertTrue(base.copy(lists = setOf("favourites")).isOwn)
        assertTrue(base.copy(label = "Mum's").isOwn)
        assertTrue(base.copy(note = "Side gate").isOwn)
        assertTrue(base.copy(correctedByUser = true).isOwn)
    }

    @Test
    fun aPlaceKeptAsSavedInNoListIsStillAnOwnPlace() {
        // Taken out of its last list, or its list deleted: still saved (ADR 0006 amendment 2026-12-20).
        val base = Place(point = LatLng(-33.8978, 151.1794), address = newtown, source = PlaceSource.OSM)
        assertFalse(base.kept)
        assertTrue(base.copy(kept = true).isOwn)
    }

    @Test
    fun aPlaceIsANamedOrCategorisedSpotAndAnAddressIsNeither() {
        val address = Place(point = LatLng(-33.8978, 151.1794), address = newtown, source = PlaceSource.GNAF)
        assertFalse(address.isNamedPlace)
        assertTrue(address.copy(name = "Marlowe & Finch").isNamedPlace)
        assertTrue(address.copy(category = "fuel").isNamedPlace)
    }
}
