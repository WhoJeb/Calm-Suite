package app.calm.maps.core.offline

import app.calm.maps.core.offline.CityUpdate.Decision
import app.calm.maps.core.offline.CityUpdate.Part
import app.calm.maps.core.offline.CityUpdate.Source
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What Update does for a city (ADR 0005 amendment 2026-12-20 (2)): a whole new version only when the map build is
 * newer; otherwise just the parts whose source is newer, and never the map again.
 */
class CityUpdateTest {
    private fun check(
        map: Source = Source("20260811", "20260811"),
        search: Source? = Source("2026-12-14", "2026-12-15"),
        addresses: Source? = null,
        routes: Source? = Source("2026-12-15", "2026-12-15"),
    ) = CityUpdate.Check(map, buildMap {
        search?.let { put(Part.SEARCH, it) }
        addresses?.let { put(Part.ADDRESSES, it) }
        routes?.let { put(Part.ROUTES, it) }
    })

    @Test
    fun theSameMapBuildMeansNoMapDownload() {
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check()))
    }

    @Test
    fun aNewerMapBuildMeansANewVersionOfTheWholeCity() {
        assertEquals(Decision.NewMap("20261219"), CityUpdate.decide(check(map = Source("20260811", "20261219"))))
    }

    @Test
    fun aMapBuildCountsAsNewerOnlyFromThirtyDaysLater() {
        assertEquals(30L, CityUpdate.MAP_MIN_GAP_DAYS)
        // 29 days on: a slightly newer build, not worth a whole new download.
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(map = Source("20261101", "20261130"))))
        // 30 days on: a new version.
        assertEquals(Decision.NewMap("20261201"), CityUpdate.decide(check(map = Source("20261101", "20261201"))))
    }

    @Test
    fun aSlightlyNewerMapStillRefreshesTheOtherParts() {
        val c = check(map = Source("20261210", "20261219"), search = Source("2026-12-07", "2026-12-15"))
        assertEquals(Decision.Refresh(setOf(Part.SEARCH)), CityUpdate.decide(c))
    }

    @Test
    fun aMapWithNoRecordedBuildIsDownloadedAgain() {
        assertEquals(Decision.NewMap("20261219"), CityUpdate.decide(check(map = Source(null, "20261219"))))
        assertEquals(Decision.NewMap("20261219"), CityUpdate.decide(check(map = Source("unknown", "20261219"))))
    }

    @Test
    fun anOlderNewestNeverTakesTheMapBackwards() {
        // The build list couldn't be read, so the newest is the pinned build, older than the city's.
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(map = Source("20261219", "20260811"))))
    }

    @Test
    fun aNewerExtractRebuildsSearchAndRoutesButNotTheMap() {
        val c = check(search = Source("2026-12-07", "2026-12-15"), routes = Source("2026-12-08", "2026-12-15"))
        assertEquals(Decision.Refresh(setOf(Part.SEARCH, Part.ROUTES)), CityUpdate.decide(c))
    }

    @Test
    fun theSearchIndexsDataDateTrailsItsFileSoADayOrTwoIsTheSameExtract() {
        // The index records the data's timestamp; the server's Last-Modified is when BBBike wrote the file.
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(search = Source("2026-12-14", "2026-12-16"))))
        assertEquals(Decision.Refresh(setOf(Part.SEARCH)), CityUpdate.decide(check(search = Source("2026-12-14", "2026-12-17"))))
    }

    @Test
    fun aNewG_NAFReleaseRebuildsTheAddresses() {
        assertEquals(Decision.Refresh(setOf(Part.ADDRESSES)), CityUpdate.decide(check(addresses = Source("2026-08", "2026-11"))))
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(addresses = Source("2026-11", "2026-11"))))
    }

    @Test
    fun aPartWhoseNewestIsUnknownIsLeftAlone() {
        // No answer from BBBike (offline, or a drawn area with no ready-cut city).
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(search = Source("2026-12-01", null), routes = Source(null, null))))
    }

    @Test
    fun aMissingPartIsBuiltWhenItsSourceIsKnown() {
        assertEquals(Decision.Refresh(setOf(Part.SEARCH)), CityUpdate.decide(check(search = Source(null, "2026-12-15"))))
    }

    @Test
    fun aPartThatDoesntApplyIsIgnored() {
        assertEquals(Decision.Refresh(emptySet()), CityUpdate.decide(check(search = null, addresses = null, routes = null)))
    }

    @Test
    fun versionsAreReadInEachSourcesOwnForm() {
        assertEquals(LocalDate.of(2026, 12, 19), CityUpdate.date("20261219"))
        assertEquals(LocalDate.of(2026, 12, 19), CityUpdate.date("2026-12-19"))
        assertEquals(LocalDate.of(2026, 11, 1), CityUpdate.date("2026-11"))
        assertNull(CityUpdate.date("latest"))
        assertNull(CityUpdate.date(""))
    }

    @Test
    fun newerComparesDatesWithSlack() {
        assertTrue(CityUpdate.isNewer("20260811", "20261219"))
        assertFalse(CityUpdate.isNewer("20261219", "20261219"))
        assertFalse(CityUpdate.isNewer("2026-12-14", "2026-12-16", slackDays = 2))
        assertTrue(CityUpdate.isNewer(null, "2026-12-16"))
        assertFalse(CityUpdate.isNewer("2026-12-14", null))
        assertFalse(CityUpdate.isNewer("2026-12-14", "soon"))
        assertTrue(CityUpdate.isNewer("garbled", "2026-12-16"))
    }
}
