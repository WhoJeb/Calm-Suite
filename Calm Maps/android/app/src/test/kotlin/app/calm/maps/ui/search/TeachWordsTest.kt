package app.calm.maps.ui.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.RankedResult
import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.data.search.SearchOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.UserAlias
import java.time.Instant
import java.util.UUID

/** "Didn't find it? Tell me what you meant" (ADR 0006 decision 4.6): when it's offered, and what it teaches. */
class TeachWordsTest {
    private val search = Search()
    private val here = LatLng(-37.8136, 144.9631)

    private val club = Place(here, name = "Brunswick Bowls Club", category = "club", source = PlaceSource.OSM, sourceId = "node/9")
    private val bowloSt = Place(here, address = Address(houseNumber = "4", street = "Bowlo St", locality = "Carlton"), source = PlaceSource.GNAF)

    private fun row(place: Place) = RankedResult(
        place, SearchLayer.ON_PHONE_INDEX, if (place.isNamedPlace) ResultGroup.PLACES else ResultGroup.ADDRESSES,
        exactAddress = false, distanceMetres = 100.0, textScore = 1.0,
    )

    private fun offer(text: String, vararg found: Place, isQuery: Boolean = true, needsSignal: Boolean = false) =
        TeachWords.offer(SearchOutcome(text.trim(), found.map(::row), needsSignal = needsSignal, isQuery = isQuery), search)

    @Test
    fun aWordThatFindsNothingCanBeTaught() {
        assertEquals("bowlo", offer("bowlo"))
        assertEquals("the good servo", offer("  the good servo "))
    }

    @Test
    fun aWordThatFindsOnlyAddressesCanStillBeTaught() {
        assertEquals("bowlo", offer("bowlo", bowloSt))
    }

    @Test
    fun aWordThatFindsAPlaceIsNotOffered() {
        assertNull(offer("bowlo", club))
    }

    @Test
    fun addressesLinksAndCoordinatesAreNotWords() {
        assertNull(offer("12 smth st newtown"))
        assertNull(offer("3/12 smith st"))
        assertNull(offer("-37.81, 144.96", isQuery = false))
        assertNull(offer("https://maps.app.goo.gl/abc", isQuery = false, needsSignal = true))
        assertNull(offer(""))
        assertNull(offer("the"))
    }

    @Test
    fun searchOnlyMatchesAliasesOfUpToFiveWords() {
        assertNull(offer("the one by the big tree"))
        assertEquals("servo by the big tree", offer("servo by the big tree"))
    }

    private val now = Instant.parse("2026-12-19T00:00:00Z")
    private fun index(vararg places: Place) = places.map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }

    @Test
    fun pickingAKindOfPlaceTeachesTheWordAsThatCategoryAndSearchUsesItAtOnce() {
        val alias = TeachWords.category("rissole", "club", now)
        assertEquals(UserAlias("rissole", AliasTarget.CATEGORY, "club", now), alias)
        val taught = Search(listOf(alias))
        assertEquals(listOf(club), taught.rank(taught.parse("rissole"), index(club, bowloSt), here, now).map { it.place })
    }

    @Test
    fun pickingAParticularPlaceTeachesTheWordAsThatStoredPlace() {
        val stored = club.copy(id = UUID.fromString("5f0c6a52-7d0e-4c1c-9a57-1f1d1c1e2a3b"))
        val other = Place(here, name = "Carlton Bowls Club", category = "club", source = PlaceSource.OSM, sourceId = "node/10")
        val alias = TeachWords.place("the good bowlo", stored, now)
        assertEquals(UserAlias("the good bowlo", AliasTarget.PLACE, stored.id.toString(), now), alias)
        val taught = Search(listOf(alias))
        assertEquals(listOf(stored), taught.rank(taught.parse("the good bowlo"), index(stored, other), here, now).map { it.place })
    }

    @Test
    fun aPlaceIsStoredBeforeAWordCanStandForIt() {
        assertThrows(IllegalArgumentException::class.java) { TeachWords.place("the good bowlo", club, now) }
    }

    @Test
    fun renamingKeepsWhatTheWordMeans() {
        val alias = UserAlias("bowlo", AliasTarget.CATEGORY, "club", now)
        assertEquals(alias.copy(term = "bowls"), TeachWords.rename(alias, "  bowls "))
        assertNull(TeachWords.rename(alias, "   "))
        assertNull(TeachWords.rename(alias, "one two three four five six"))
    }

    @Test
    fun yourWordsSayWhatEachWordMeans() {
        val stored = club.copy(id = UUID.fromString("5f0c6a52-7d0e-4c1c-9a57-1f1d1c1e2a3b"), label = "Nan's club")
        val names = mapOf(stored.id.toString() to stored)
        assertEquals("Kind of place \u00B7 Pub", TeachWords.meaning(UserAlias("boozer", AliasTarget.CATEGORY, "pub", now), names))
        assertEquals("Brand \u00B7 Ampol", TeachWords.meaning(UserAlias("the servo", AliasTarget.BRAND, "Ampol", now), names))
        assertEquals("Place \u00B7 Nan's club", TeachWords.meaning(UserAlias("nans", AliasTarget.PLACE, stored.id.toString(), now), names))
        assertEquals("Place \u00B7 no longer saved", TeachWords.meaning(UserAlias("gone", AliasTarget.PLACE, "x", now), names))
    }
}
