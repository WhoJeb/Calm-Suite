package app.calm.maps.data.driving

import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.SiteMatches
import app.calm.maps.core.driving.UnmatchedReason
import app.calm.maps.core.driving.matchStreetSites
import app.calm.maps.data.index.JdbcSql
import app.calm.maps.data.index.SqlDb
import app.calm.maps.data.index.SqlOpener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Victoria's real mobile camera list placed on a real city index ([EastMelbourneSample]). */
class StreetSitesOnRealStreetsTest {
    @get:Rule val folder = TemporaryFolder()

    private val fetchedAt = Instant.parse("2026-12-19T00:00:00Z")
    private val vic = EastMelbourneSample.vicMobileList(fetchedAt)

    private fun match(): SiteMatches = StreetLineFiles(listOf(EastMelbourneSample.built), JdbcSql).use { matchStreetSites(vic, it) }

    @Test
    fun theListsSitesInTheSampleAreaAreDrawnOnTheirRoads() {
        val shown = match().matched.map { SiteMatches.siteIdOf(it.id) }.toSet()
        // The list's sites inside the sample's area (checked by hand against the map).
        val expected = setOf(
            "vic-mobile:Albert Street|East Melbourne",
            "vic-mobile:Clarendon Street|East Melbourne",
            "vic-mobile:Lansdowne Street|East Melbourne",
            "vic-mobile:Wellington Parade South|East Melbourne",
            "vic-mobile:Church Street|Richmond",
        )
        assertTrue("missing ${expected - shown}", shown.containsAll(expected))
    }

    @Test
    fun aStreetIsDrawnOnlyWhereItIsInTheNamedSuburb() {
        // Albert Street runs through East Melbourne from Nicholson Street to Hoddle Street (mapped at lon 144.9910–
        // 144.9915 there), and on into Abbotsford past it; the site is the East Melbourne part only.
        val albert = match().matched.filter { SiteMatches.siteIdOf(it.id) == "vic-mobile:Albert Street|East Melbourne" }
        val points = albert.flatMap { (it.shape as AlertShape.RoadSection).points }
        assertTrue(points.isNotEmpty())
        assertTrue(points.all { it.lng in 144.970..144.9915 && it.lat in -37.8125..-37.8065 })
    }

    @Test
    fun aRoadAlongASuburbBoundaryIsInBothSuburbs() {
        StreetLineFiles(listOf(EastMelbourneSample.built), JdbcSql).use { lines ->
            // Hoddle Street divides East Melbourne (west) from Richmond (east).
            assertTrue(lines.lines("hoddle st", "east melbourne").isNotEmpty())
            assertTrue(lines.lines("hoddle st", "richmond").isNotEmpty())
            assertFalse(lines.lines("albert st", "richmond").isEmpty() && lines.lines("albert st", "east melbourne").isEmpty())
        }
    }

    @Test
    fun sitesOutsideTheDownloadWaitForOne() {
        val result = match()
        val golden = result.unmatched.single { it.alert.id == "vic-mobile:Adam Street|Golden Square" }
        assertEquals(UnmatchedReason.SUBURB_NOT_DOWNLOADED, golden.reason)
        // Spencer Street is in Melbourne's CBD, west of the sample: the suburb is only partly in it.
        assertEquals(UnmatchedReason.NO_SUCH_STREET, result.unmatched.single { it.alert.id == "vic-mobile:Spencer Street|Melbourne" }.reason)
    }

    @Test
    fun anIndexBuiltBeforeStreetLinesHoldsNoSuburbs() {
        val old = folder.newFile("old.sqlite")
        EastMelbourneSample.built.copyTo(old, overwrite = true)
        JdbcSql.write(old).use { it.exec("DELETE FROM meta WHERE key = 'street_lines'") }
        StreetLineFiles(listOf(old), JdbcSql).use { assertFalse(it.hasSuburb("east melbourne")) }
    }

    /** Counts files opened, to see that a restart reuses the saved matches. */
    private class CountingOpener : SqlOpener {
        var opened = 0
        override fun read(file: File): SqlDb = JdbcSql.read(file).also { opened++ }
        override fun write(file: File): SqlDb = JdbcSql.write(file)
    }

    @Test
    fun matchesAreKeptPerListVersionAndAcrossARestart() {
        val cache = folder.newFolder("street-matches")
        val cities = mutableListOf(EastMelbourneSample.built)
        val first = CountingOpener()
        val before = StreetSiteMatcher({ cities }, first, cache).match("vic-mobile", fetchedAt, vic)
        assertEquals(1, first.opened)

        val restarted = CountingOpener()
        val matcher = StreetSiteMatcher({ cities }, restarted, cache)
        assertEquals(before, matcher.match("vic-mobile", fetchedAt, vic))
        assertEquals(0, restarted.opened)

        // A new list, or a change in the cities, matches again.
        matcher.match("vic-mobile", fetchedAt.plusSeconds(86_400), vic)
        assertEquals(1, restarted.opened)
        cities.clear()
        assertEquals(0, matcher.match("vic-mobile", fetchedAt.plusSeconds(86_400), vic).shownCount)
    }
}
