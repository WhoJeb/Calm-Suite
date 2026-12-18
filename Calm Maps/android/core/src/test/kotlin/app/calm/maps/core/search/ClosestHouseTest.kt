package app.calm.maps.core.search

import app.calm.maps.core.place.Geo
import app.calm.maps.core.place.LatLon
import app.calm.maps.core.search.Fixtures.address
import app.calm.maps.core.search.Fixtures.offset
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClosestHouseTest {
    private val search = Search()
    private val streetStart = LatLon(-33.8990, 151.1760)

    /** House n of Smith St Newtown stands n × 10 m north of the street's start. */
    private fun house(n: Int, locality: String = "Newtown", postcode: String = "2042", start: LatLon = streetStart) =
        address("$n", "Smith St", locality, "NSW", postcode, offset(start, n * 10.0, 0.0))

    private fun street(vararg numbers: Int) = numbers.map { house(it) }

    private fun assertNear(expected: LatLon, actual: LatLon) =
        assertTrue(Geo.distanceMetres(expected, actual) < 1.0, "expected $expected, got $actual")

    @Test
    fun anExactHouseIsReturnedAsIs() {
        val match = ClosestHouse.find(search.parse("12 smith st newtown"), street(2, 10, 12, 18)).single()
        assertFalse(match.inexact)
        assertEquals("12", match.place.address.houseNumber)
        assertNull(match.nearestListed)
    }

    @Test
    fun aMissingNumberIsPlacedBetweenItsNeighboursOnTheSameSide() {
        val match = ClosestHouse.find(search.parse("12 smith st newtown"), street(2, 4, 10, 18, 11, 13)).single()
        assertTrue(match.inexact)
        assertEquals("12", match.place.address.houseNumber)
        assertEquals("Smith St", match.place.address.street)
        assertEquals("Newtown", match.place.address.locality)
        assertEquals("10", match.nearestListed?.address?.houseNumber)
        // A quarter of the way from 10 to 18.
        assertNear(offset(streetStart, 120.0, 0.0), match.place.point)
    }

    @Test
    fun withANeighbourOnOnlyOneSideThePinGoesOnTheNearestHouseOnThatSide() {
        val match = ClosestHouse.find(search.parse("12 smith st"), street(2, 4, 6, 13)).single()
        assertEquals("6", match.nearestListed?.address?.houseNumber)
        assertNear(house(6).point, match.place.point)
    }

    @Test
    fun withNothingOnTheSameSideThePinGoesOnTheNearestHouseOnTheStreet() {
        val match = ClosestHouse.find(search.parse("12 smith st"), street(1, 3, 7, 15)).single()
        assertEquals("15", match.nearestListed?.address?.houseNumber)
        assertNear(house(15).point, match.place.point)
    }

    @Test
    fun theTypedUnitIsKept() {
        val match = ClosestHouse.find(search.parse("3/12 smith st"), street(10, 18)).single()
        assertEquals("3", match.place.address.unit)
    }

    @Test
    fun theSameStreetInFiveSuburbsGivesOneRowPerSuburb() {
        val suburbs = listOf("Newtown" to "2042", "Marrickville" to "2204", "Surry Hills" to "2010", "Summer Hill" to "2130", "Balmain" to "2041")
        val addresses = suburbs.flatMapIndexed { i, (name, pc) ->
            val start = offset(streetStart, i * 2000.0, 0.0)
            listOf(10, 18).map { house(it, name, pc, start) }
        } + house(12, "Balmain", "2041", offset(streetStart, 8000.0, 0.0))
        val matches = ClosestHouse.find(search.parse("12 smith st"), addresses)
        assertEquals(5, matches.size)
        assertEquals(4, matches.count { it.inexact })
        assertFalse(matches.single { it.place.address.locality == "Balmain" }.inexact)
    }

    @Test
    fun aQueryWithoutAHouseNumberHasNoClosestHouse() {
        assertTrue(ClosestHouse.find(search.parse("smith st newtown"), street(10, 18)).isEmpty())
        assertTrue(ClosestHouse.find(search.parse("12 smith st"), emptyList()).isEmpty())
    }

    @Test
    fun theInexactRowRanksBelowExactOnesAndSaysNearestListed() {
        val query = search.parse("12 smith st")
        val inexact = ClosestHouse.find(query, street(10, 18)).single()
        val exactElsewhere = Fixtures.smithStMarrickville
        val user = offset(streetStart, 120.0, 0.0)
        val results = search.rank(
            query,
            listOf(inexact.toCandidate(SearchLayer.ON_PHONE_INDEX), Candidate(exactElsewhere, SearchLayer.ON_PHONE_INDEX)),
            user,
            Instant.parse("2026-12-17T23:00:00Z"),
        )
        assertEquals(listOf("Marrickville", "Newtown"), results.map { it.place.address.locality })
        val lines = ResultLineFormatter.format(results[1].place, user, null, nearestListed = results[1].nearestListed)
        assertEquals("12 Smith St", lines.line1)
        assertEquals("Nearest listed: 10 Smith St · Newtown NSW 2042 · 10 m", lines.line2Text)
    }
}
