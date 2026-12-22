package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.CameraFeed
import app.calm.maps.core.driving.CameraListFormatException
import app.calm.maps.core.driving.FeedRequest
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.StateCameraSource
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class CameraListRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = Instant.parse("2026-12-19T00:00:00Z")
    private val clock = object : Clock() {
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }

    /** A list format: "street,suburb" or "lat,lng" lines, anything else is a format change. */
    private fun read(bytes: ByteArray, fetchedAt: Instant, licence: Licence, state: AuState): List<Alert> =
        bytes.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.mapIndexed { i, line ->
            val (a, b) = line.split(',').takeIf { it.size == 2 } ?: throw CameraListFormatException("bad line $line")
            val point = a.toDoubleOrNull()?.let { lat -> b.toDoubleOrNull()?.let { LatLng(lat, it) } }
            Alert(
                id = "${state.code}-$i", type = if (point != null) AlertType.FIXED else AlertType.MOBILE_APPROVED_SITE,
                shape = point?.let { AlertShape.Point(it) } ?: AlertShape.StreetInSuburb(a, listOf(b)),
                validity = Validity.ALWAYS, source = AlertSource.entries.first { it.state == state }, licence = licence,
                fetchedAt = fetchedAt,
            )
        }

    private fun source(state: AuState) = StateCameraSource(
        state,
        listOf(CameraFeed("${state.code}-list", state, "List", FeedRequest.Get("https://example.test/${state.code}.csv"), Licence.CC_BY_4_0) { b, t, l -> read(b, t, l, state) }),
        credit = "Test",
    )

    /** The server: what each URL answers now, and every call made. */
    private val answers = mutableMapOf<String, () -> FeedResponse>()
    private val calls = mutableListOf<FeedCall>()
    private val http = FeedHttp { call -> calls += call; answers[call.url]?.invoke() ?: FeedResponse(404, ByteArray(0), null, null) }

    private fun serve(state: AuState, body: String, etag: String? = null) {
        answers["https://example.test/${state.code}.csv"] = { FeedResponse(200, body.toByteArray(), etag, null) }
    }

    private val settings = InMemoryDrivingSettings(setOf(AuState.VIC))

    private fun repository() = CameraListRepository(
        CameraListStore(folder.root), http, settings, clock, CoroutineScope(Dispatchers.Unconfined), ::source,
    )

    private fun status(repo: CameraListRepository, state: AuState) = repo.current().states.first { it.state == state }

    @Test
    fun onlyTheStatesThatAreOnDownload() = runTest {
        serve(AuState.VIC, "-37.8,145.0\nAdam Street,Golden Square\n")
        serve(AuState.NSW, "-33.9,151.1\n")
        val repo = repository()
        repo.refreshDue()
        assertEquals(listOf("https://example.test/VIC.csv"), calls.map { it.url })
        assertEquals(2, repo.current().alerts.size)
        val vic = status(repo, AuState.VIC)
        assertEquals(now, vic.lastUpdated)
        assertFalse(vic.stale)
        assertEquals(1, vic.unmatchedCount)
        assertEquals(1, repo.current().unmatchedCount)
    }

    @Test
    fun streetSitesAreDrawnOnTheRoadsOfACityOnceItIsDownloaded() = runTest {
        serve(AuState.VIC, "-37.8,145.0\nAlbert Street,East Melbourne\nAdam Street,Golden Square\n")
        val cities = mutableListOf<java.io.File>()
        val repo = CameraListRepository(
            CameraListStore(folder.root), http, settings, clock, CoroutineScope(Dispatchers.Unconfined), ::source,
            matcher = StreetSiteMatcher({ cities }, app.calm.maps.data.index.JdbcSql, folder.newFolder("matches")),
        )
        repo.refreshDue()
        assertEquals(0, repo.current().shownSiteCount)
        assertEquals(2, repo.current().needDownloadCount)

        // Melbourne's download finishes.
        cities += EastMelbourneSample.built
        repo.rematch()
        val snapshot = repo.current()
        assertEquals(1, snapshot.shownSiteCount)
        assertEquals(1, snapshot.needDownloadCount)
        assertEquals(0, snapshot.notFoundCount)
        val albert = snapshot.alerts.filter { it.id.startsWith("VIC-1#") }
        assertTrue(albert.isNotEmpty())
        assertTrue(albert.all { it.shape is AlertShape.RoadSection && it.type == AlertType.MOBILE_APPROVED_SITE })
        // The fixed camera and the site still waiting are as published; the placed site's street-and-suburb form is gone.
        assertEquals(setOf("VIC-0", "VIC-2"), snapshot.alerts.filterNot { it.id.startsWith("VIC-1#") }.map { it.id }.toSet())
    }

    @Test
    fun aListIsFetchedAgainOnlyWhenDue() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        val repo = repository()
        repo.refreshDue()
        now += Duration.ofDays(29)
        repo.refreshDue()
        assertEquals(1, calls.size)
        now += Duration.ofDays(1) // VIC is monthly
        repo.refreshDue()
        assertEquals(2, calls.size)
    }

    @Test
    fun aFailedDownloadKeepsTheLastGoodCopyAndMarksTheStateStale() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        val repo = repository()
        repo.refreshDue()
        val firstFetch = now
        now += Duration.ofDays(31)
        answers["https://example.test/VIC.csv"] = { throw IOException("offline") }
        repo.refreshDue()
        val vic = status(repo, AuState.VIC)
        assertTrue(vic.stale)
        assertEquals(firstFetch, vic.lastUpdated)
        assertEquals(1, repo.current().alerts.size)
    }

    @Test
    fun aChangedFormatKeepsTheLastGoodCopyAndMarksTheStateStale() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        val repo = repository()
        repo.refreshDue()
        serve(AuState.VIC, "<html>new look</html>\n")
        repo.refresh(AuState.VIC)
        assertTrue(status(repo, AuState.VIC).stale)
        assertEquals("The list's format changed", status(repo, AuState.VIC).error)
        assertEquals(1, repo.current().alerts.size)
        // And the next good download clears it.
        serve(AuState.VIC, "-37.8,145.0\n-37.9,145.1\n")
        repo.refresh(AuState.VIC)
        assertFalse(status(repo, AuState.VIC).stale)
        assertEquals(2, repo.current().alerts.size)
    }

    @Test
    fun theLastGoodCopySurvivesARestart() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        repository().refreshDue()
        answers.clear()
        val again = repository()
        again.load()
        assertEquals(1, again.current().alerts.size)
        assertEquals(now, status(again, AuState.VIC).lastUpdated)
    }

    @Test
    fun anUnchangedListIsNotDownloadedAgain() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n", etag = "\"v1\"")
        val repo = repository()
        repo.refreshDue()
        answers["https://example.test/VIC.csv"] = { FeedResponse(304, ByteArray(0), "\"v1\"", null) }
        now += Duration.ofDays(30)
        repo.refreshDue()
        assertEquals("\"v1\"", calls.last().ifNoneMatch)
        val vic = status(repo, AuState.VIC)
        assertFalse(vic.stale)
        assertEquals(1, repo.current().alerts.size)
        // Checked now, so not due again for another month.
        now += Duration.ofDays(29)
        repo.refreshDue()
        assertEquals(2, calls.size)
    }

    @Test
    fun turningAStateOffHidesItsAlertsAndOnShowsTheCachedCopy() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        serve(AuState.NSW, "-33.9,151.1\n-33.8,151.2\n")
        settings.setStateEnabled(AuState.NSW, true)
        val repo = repository()
        repo.refreshDue()
        assertEquals(3, repo.current().alerts.size)
        settings.setStateEnabled(AuState.NSW, false)
        assertEquals(1, repo.current().alerts.size)
        assertFalse(status(repo, AuState.NSW).enabled)
        assertEquals(2, status(repo, AuState.NSW).alertCount)
    }

    @Test
    fun aStateNeverDownloadedHasNoDate() = runTest {
        val repo = repository()
        repo.load()
        assertNull(status(repo, AuState.QLD).lastUpdated)
    }

    // A list from OpenStreetMap's Overpass API (SA's fixed cameras): its own User-Agent, and a fallback endpoint.

    private val overpassCalls = mutableListOf<FeedCall>()
    private val overpassAnswers = mutableMapOf<String, () -> FeedResponse>()
    private val overpassHttp = FeedHttp { call ->
        overpassCalls += call
        overpassAnswers.entries.firstOrNull { call.url.startsWith(it.key) }?.value?.invoke() ?: FeedResponse(404, ByteArray(0), null, null)
    }
    private val overpass = FeedRequest.Overpass("[out:json];node(1);out;", listOf("https://one.test/api/interpreter", "https://two.test/api/interpreter"))

    private fun saSource(state: AuState) = if (state != AuState.SA) source(state) else StateCameraSource(
        state,
        listOf(
            CameraFeed("SA-list", state, "List", FeedRequest.Get("https://example.test/SA.csv"), Licence.CC_BY) { b, t, l -> read(b, t, l, state) },
            CameraFeed("SA-osm", state, "OSM", overpass, Licence.ODBL) { b, t, l -> read(b, t, l, state).map { it.copy(id = "osm-" + it.id) } },
        ),
        credit = "Test",
    )

    private fun saRepository() = CameraListRepository(
        CameraListStore(folder.root), http, InMemoryDrivingSettings(setOf(AuState.SA)), clock, CoroutineScope(Dispatchers.Unconfined),
        ::saSource, overpassHttp = overpassHttp,
    )

    @Test
    fun anOverpassListGoesThroughItsOwnClientAndTriesTheFallbackWhenTheFirstIsBusy() = runTest {
        serve(AuState.SA, "Adam St,Hindmarsh\n")
        overpassAnswers["https://one.test/"] = { FeedResponse(504, ByteArray(0), null, null) }
        overpassAnswers["https://two.test/"] = { FeedResponse(200, "-34.9,138.6\n-34.8,138.5\n".toByteArray(), null, null) }
        val repo = saRepository()
        repo.refresh(AuState.SA)
        assertEquals(listOf("https://example.test/SA.csv"), calls.map { it.url })
        assertEquals(overpass.urls(), overpassCalls.map { it.url })
        assertEquals(3, repo.current().alerts.size)
        assertFalse(status(repo, AuState.SA).stale)
    }

    @Test
    fun anOverpassErrorPageAnsweredWith200IsAFormatChangeAndTheFallbackIsTried() = runTest {
        serve(AuState.SA, "Adam St,Hindmarsh\n")
        overpassAnswers["https://one.test/"] = { FeedResponse(200, "<html><p>runtime error</p></html>".toByteArray(), null, null) }
        overpassAnswers["https://two.test/"] = { FeedResponse(200, "-34.9,138.6\n".toByteArray(), null, null) }
        val repo = saRepository()
        repo.refresh(AuState.SA)
        assertEquals(2, repo.current().alerts.size)
        assertFalse(status(repo, AuState.SA).stale)
    }

    @Test
    fun whenNoOverpassEndpointAnswersTheLastGoodCopyStays() = runTest {
        serve(AuState.SA, "Adam St,Hindmarsh\n")
        overpassAnswers["https://one.test/"] = { FeedResponse(200, "-34.9,138.6\n".toByteArray(), null, null) }
        val repo = saRepository()
        repo.refresh(AuState.SA)
        assertEquals(2, repo.current().alerts.size)
        overpassAnswers["https://one.test/"] = { throw IOException("offline") }
        overpassAnswers["https://two.test/"] = { FeedResponse(429, ByteArray(0), null, null) }
        now += Duration.ofDays(7)
        repo.refresh(AuState.SA)
        val sa = status(repo, AuState.SA)
        assertTrue(sa.stale)
        assertEquals("Couldn't download (HTTP 429)", sa.error)
        assertEquals(2, repo.current().alerts.size)
    }

    // A city download fetches its states' lists as part of the download (ADR 0008 amendment 2026-12-20).

    @Test
    fun aCityDownloadFetchesEveryListOfItsStatesWhateverTheSchedule() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        serve(AuState.NSW, "-36.1,146.9\n")
        val repo = repository()
        repo.refreshDue()
        assertEquals(1, calls.size)
        // Two days on, Victoria's monthly list isn't due, but a download in Albury–Wodonga fetches it and New South Wales'.
        now += Duration.ofDays(2)
        repo.refreshForDownload(setOf(AuState.VIC, AuState.NSW))
        assertEquals(listOf("https://example.test/VIC.csv", "https://example.test/NSW.csv", "https://example.test/VIC.csv"), calls.map { it.url })
        assertEquals(now, status(repo, AuState.NSW).lastUpdated)
    }

    @Test
    fun aReDownloadWithinTheDayFetchesNothingAgain() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        val repo = repository()
        repo.refreshForDownload(setOf(AuState.VIC))
        now += Duration.ofHours(5)
        repo.refreshForDownload(setOf(AuState.VIC))
        assertEquals(1, calls.size)
    }

    @Test
    fun aFailureDuringADownloadIsRecordedNotThrown() = runTest {
        serve(AuState.VIC, "-37.8,145.0\n")
        val repo = repository()
        repo.refreshForDownload(setOf(AuState.VIC))
        answers["https://example.test/VIC.csv"] = { throw IOException("offline") }
        now += Duration.ofDays(2)
        repo.refreshForDownload(setOf(AuState.VIC))
        assertTrue(status(repo, AuState.VIC).stale)
        assertEquals(1, repo.current().alerts.size)
    }
}
