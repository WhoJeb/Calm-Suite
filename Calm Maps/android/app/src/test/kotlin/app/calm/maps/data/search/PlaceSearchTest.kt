package app.calm.maps.data.search

import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.Search
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PlaceSearchTest {
    /** Wednesday 16 Dec 2026, 10 am in Sydney. */
    private val now = Instant.parse("2026-12-15T23:00:00Z")
    private val engine = PlaceSearch(Search(), FakeCandidateSource())
    private val from = FakeCandidateSource.NEWTOWN

    @Test
    fun mockup02sQueryFindsTheCafeThenTheAddressesClosestFirst() = runTest {
        val results = engine.search("12 smith st", from, now).results
        assertEquals(14, results.size)
        assertEquals("Marlowe & Finch", results.first().place.name)
        assertEquals(ResultGroup.PLACES, results.first().group)
        val lines = results.map { ResultLineFormatter.format(it.place, from, now) }
        assertEquals("12 Smith St, Newtown NSW 2042", lines[0].line2Text)
        assertEquals("Cafe · Open now · 1.1 km W", lines[0].line3Text)
        assertEquals(
            listOf(
                "Marrickville NSW 2204 · 2.3 km SW",
                "Surry Hills NSW 2010 · 3.4 km NE",
                "Summer Hill NSW 2130 · 4.1 km W",
                "Balmain NSW 2041 · 5.0 km N",
            ),
            lines.drop(1).take(4).map { it.line2Text },
        )
    }

    @Test
    fun aNumberThatIsNotListedGetsTheClosestHouseRow() = runTest {
        val results = engine.search("14 smith st marrickville", from, now).results
        val row = results.single()
        assertEquals("12", row.nearestListed?.address?.houseNumber)
        assertEquals("14", row.place.address.houseNumber)
        assertTrue(ResultLineFormatter.format(row.place, from, now, nearestListed = row.nearestListed).line2Text.startsWith("Nearest listed: 12 Smith St"))
    }

    @Test
    fun theAustralianVocabularyReachesTheFake() = runTest {
        assertEquals("King St Service Station", engine.search("servo", from, now).results.single().place.name)
        assertEquals("Newtown Corner Pharmacy", engine.search("chemist", from, now).results.single().place.name)
    }

    @Test
    fun pastedCoordinatesBecomeOneRowAtTheAddressStandingThere() = runTest {
        val row = engine.search("-33.8978, 151.1801", from, now).results.single()
        assertEquals("14", row.place.address.houseNumber)
        assertEquals("Church St", row.place.address.street)
    }

    @Test
    fun anEmptyBoxFindsNothing() = runTest {
        assertTrue(engine.search("  ", from, now).results.isEmpty())
    }

    @Test
    fun theNearestAddressToMockup04sPinIs14ChurchSt() = runTest {
        val nearest = engine.nearestAddress(FakeCandidateSource.DROPPED_PIN)!!
        assertEquals("14 Church St", ResultLineFormatter.streetLine(nearest.place.address))
        assertTrue(nearest.metres in 10.0..30.0)
    }

    @Test
    fun nowhereNearASeedHasNoNearestAddress() = runTest {
        assertNull(engine.nearestAddress(FakeCandidateSource.offset(FakeCandidateSource.NEWTOWN, 3000.0, 3000.0)))
    }

    @Test
    fun coordinatesAreWrittenAsMockup04DoesAndCopiedInPlainAscii() {
        assertEquals("\u221233.8978, 151.1801", PlaceSearch.coordinateText(FakeCandidateSource.DROPPED_PIN))
        assertEquals("-33.897800, 151.180100", PlaceSearch.coordinateClipText(FakeCandidateSource.DROPPED_PIN))
    }

    @Test
    fun theDemoQueryShowsOnce() {
        val fake = FakeCandidateSource()
        assertEquals("12 smith st", fake.takeDemoQuery())
        assertNull(fake.takeDemoQuery())
    }
}
