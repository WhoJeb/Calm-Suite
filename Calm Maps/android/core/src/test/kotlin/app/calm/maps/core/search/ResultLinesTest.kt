package app.calm.maps.core.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Fixtures.newtownUser
import app.calm.maps.core.search.Fixtures.offset
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResultLinesTest {
    /** Friday 18 Dec 2026, 10 am in Sydney. */
    private val morning = Instant.parse("2026-12-17T23:00:00Z")
    /** Friday 18 Dec 2026, 6 pm in Sydney. */
    private val evening = Instant.parse("2026-12-18T07:00:00Z")

    private fun lines(place: Place, from: LatLng? = newtownUser, now: Instant = morning, nearest: Place? = null, userCountry: String = "AU") =
        ResultLineFormatter.format(place, from, now, userCountry = userCountry, nearestListed = nearest)

    // ---- Distance and direction ------------------------------------------------------------------------

    @Test
    fun distanceUnderOneKmIsToTheNearestTenMetres() {
        assertEquals("850 m", ResultLineFormatter.distance(850.0))
        assertEquals("850 m", ResultLineFormatter.distance(853.9))
        assertEquals("10 m", ResultLineFormatter.distance(3.0))
    }

    @Test
    fun distanceUnderTenKmHasOneDecimalAndBeyondIsWholeKm() {
        assertEquals("2.4 km", ResultLineFormatter.distance(2449.0))
        assertEquals("1.0 km", ResultLineFormatter.distance(998.0))
        assertEquals("37 km", ResultLineFormatter.distance(37_200.0))
        assertEquals("10 km", ResultLineFormatter.distance(9_990.0))
    }

    @Test
    fun directionIsAnEightPointCompassBearing() {
        val cases = mapOf(
            (1000.0 to 0.0) to "N", (1000.0 to 1000.0) to "NE", (0.0 to 1000.0) to "E", (-1000.0 to 1000.0) to "SE",
            (-1000.0 to 0.0) to "S", (-1000.0 to -1000.0) to "SW", (0.0 to -1000.0) to "W", (1000.0 to -1000.0) to "NW",
            (1000.0 to 300.0) to "N", (1000.0 to 500.0) to "NE",
        )
        cases.forEach { (ne, expected) ->
            assertEquals(expected, ResultLineFormatter.direction(newtownUser, offset(newtownUser, ne.first, ne.second)), "$ne")
        }
    }

    @Test
    fun directionIsLeftOutUnderFiftyMetres() {
        assertNull(ResultLineFormatter.direction(newtownUser, offset(newtownUser, 40.0, 0.0)))
    }

    // ---- Addresses -------------------------------------------------------------------------------------

    @Test
    fun anAddressIsNumberAndStreetThenSuburbStatePostcodeDistanceAndDirection() {
        val l = lines(Fixtures.smithStMarrickville)
        assertEquals("12 Smith St", l.line1)
        assertEquals("Marrickville NSW 2204 · 2.3 km SW", l.line2Text)
        assertEquals(Segment("Marrickville", Emphasis.BOLD, canTruncate = true), l.line2.first())
        assertTrue(l.line3.isEmpty())
    }

    @Test
    fun theMockupsFiveSmithStreets() {
        assertEquals("Surry Hills NSW 2010 · 3.4 km NE", lines(Fixtures.smithStSurryHills).line2Text)
        assertEquals("Summer Hill NSW 2130 · 4.1 km W", lines(Fixtures.smithStSummerHill).line2Text)
        assertEquals("Balmain NSW 2041 · 5.0 km N", lines(Fixtures.smithStBalmain).line2Text)
    }

    @Test
    fun aUnitAndAStreetWithNoNumber() {
        val unit = Fixtures.smithStNewtown.copy(address = Fixtures.smithStNewtown.address.copy(unit = "3"))
        assertEquals("3/12 Smith St", lines(unit).line1)
        val street = Fixtures.address(null, "Smith St", "Fitzroy", "VIC", "3065", Fixtures.fitzroyUser)
        assertEquals("Smith St", lines(street, from = null).line1)
        assertEquals("Fitzroy VIC 3065", lines(street, from = null).line2Text)
    }

    @Test
    fun theDistanceAlwaysShowsAndTheAddressIsWhatGetsCut() {
        val l = lines(Fixtures.smithStMarrickville)
        assertTrue(l.line2.filter { it.canTruncate }.joinToString("") { it.text }.startsWith("Marrickville"))
        assertEquals(" · 2.3 km SW", l.line2.filterNot { it.canTruncate }.joinToString("") { it.text })
    }

    @Test
    fun missingPartsAreSkippedWithTheirSeparators() {
        val sparse = Place(point = LatLng(-33.9, 151.18), source = PlaceSource.OSM, address = Address(street = "Smith St", locality = "Newtown"))
        assertEquals("Newtown", lines(sparse, from = null).line2Text)
        val nothing = Place(point = LatLng(-33.9, 151.18), source = PlaceSource.USER)
        assertEquals("", lines(nothing, from = null).line2Text)
    }

    @Test
    fun noKnownPositionMeansNoDistance() {
        assertEquals("Marrickville NSW 2204", lines(Fixtures.smithStMarrickville, from = null).line2Text)
    }

    @Test
    fun underFiftyMetresShowsDistanceWithoutDirection() {
        val near = Fixtures.address("2", "King St", "Newtown", "NSW", "2042", offset(newtownUser, 40.0, 0.0))
        assertEquals("Newtown NSW 2042 · 40 m", lines(near).line2Text)
    }

    @Test
    fun aLabelledPinShowsItsLabelThenItsWholeAddress() {
        val mums = Fixtures.smithStMarrickville.copy(label = "Mum's")
        val l = lines(mums)
        assertEquals("Mum's", l.line1)
        assertEquals("12 Smith St, Marrickville NSW 2204 · 2.3 km SW", l.line2Text)
        assertEquals(Segment("12 Smith St", Emphasis.BOLD, canTruncate = true), l.line2.first())
    }

    // ---- Places ----------------------------------------------------------------------------------------

    @Test
    fun aPlaceIsNameThenStreetAddressThenCategoryOpenNowDistance() {
        val l = lines(Fixtures.marloweAndFinch)
        assertEquals("Marlowe & Finch", l.line1)
        assertEquals("12 Smith St, Newtown NSW 2042", l.line2Text)
        assertEquals(Segment("12 Smith St", Emphasis.BOLD, canTruncate = true), l.line2.first())
        assertEquals("Cafe · Open now · 1.1 km W", l.line3Text)
        assertTrue(Segment("Open now", Emphasis.OPEN_NOW) in l.line3)
    }

    @Test
    fun aClosedPlaceSaysClosed() {
        assertEquals("Cafe · Closed · 1.1 km W", lines(Fixtures.marloweAndFinch, now = evening).line3Text)
    }

    @Test
    fun unknownHoursAreLeftOut() {
        assertEquals("Cafe · 1.1 km W", lines(Fixtures.marloweAndFinch.copy(openingHours = null)).line3Text)
        assertEquals("Cafe · 1.1 km W", lines(Fixtures.marloweAndFinch.copy(openingHours = "sunrise-sunset")).line3Text)
    }

    @Test
    fun aPlaceWithNoStreetAddressShowsItsSuburb() {
        val servo = Place(
            point = LatLng(-33.9, 151.18), name = "Ampol Foodary", category = "fuel", source = PlaceSource.OSM,
            address = Address(locality = "Newtown", state = "NSW", postcode = "2042"),
        )
        assertEquals("Newtown NSW 2042", lines(servo, from = null).line2Text)
        assertEquals("Petrol station", lines(servo, from = null).line3Text)
    }

    // ---- Abroad and inexact ----------------------------------------------------------------------------

    @Test
    fun abroadTheCountryIsAddedWhenItIsNotTheUsersOwn() {
        val dallas = Place(
            point = LatLng(32.78, -96.80), source = PlaceSource.OSM,
            address = Address(houseNumber = "1500", street = "Main St", locality = "Dallas", state = "TX", postcode = "75201", country = "US"),
        )
        assertEquals("Dallas, TX 75201, United States", lines(dallas, from = null).line2Text)
        assertEquals("Dallas, TX 75201", lines(dallas, from = null, userCountry = "US").line2Text)
    }

    @Test
    fun theClosestHouseRowNamesTheNearestListedAddress() {
        val typed = Fixtures.address("12", "Smith St", "Newtown", "NSW", "2042", offset(newtownUser, 1697.0, 1697.0), sourceId = null)
        val listed = Fixtures.address("10", "Smith St", "Newtown", "NSW", "2042", typed.point)
        val l = lines(typed, nearest = listed)
        assertEquals("12 Smith St", l.line1)
        assertEquals("Nearest listed: 10 Smith St · Newtown NSW 2042 · 2.4 km NE", l.line2Text)
    }
}
