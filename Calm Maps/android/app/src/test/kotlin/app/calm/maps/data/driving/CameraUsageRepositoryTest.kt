package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.CameraFeed
import app.calm.maps.core.driving.CameraListFormatException
import app.calm.maps.core.driving.CameraUsageFeed
import app.calm.maps.core.driving.FeedRequest
import app.calm.maps.core.driving.HotspotShade
import app.calm.maps.core.driving.HotspotUse
import app.calm.maps.core.driving.HotspotWindow
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.MobileCameraUsage
import app.calm.maps.core.driving.StateCameraSource
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.driving.alertsForDrive
import app.calm.maps.core.geo.AuState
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
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Hotspots from where mobile cameras were used (ADR 0008 amendment): the phone fetches a state's yearly usage files
 * monthly on Wi-Fi, keeps a small per-code cache, and shows and alerts only sites used in the user's window.
 */
class CameraUsageRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = Instant.parse("2026-12-19T00:00:00Z")
    private val clock = object : Clock() {
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }

    // The fake state: its list is "street,suburb" lines, site SA-<n> has location code <n>; a usage file is a zip of a
    // "code,yyyy-mm-dd" CSV; the listing is "year url" lines.
    private val listUrl = "https://example.test/sa.csv"
    private val listingUrl = "https://example.test/listing"
    private fun fileUrl(year: Int) = "https://example.test/$year.zip"

    private fun read(bytes: ByteArray, fetchedAt: Instant, licence: Licence): List<Alert> =
        bytes.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.mapIndexed { i, line ->
            val (street, suburb) = line.split(',')
            Alert(
                id = "SA-$i", type = AlertType.MOBILE_APPROVED_SITE, shape = AlertShape.StreetInSuburb(street, listOf(suburb)),
                validity = Validity.ALWAYS, source = AlertSource.SA, licence = licence, fetchedAt = fetchedAt,
            )
        }

    private val usageFeed = CameraUsageFeed(
        id = "sa-usage", sitesFeed = "sa-list", name = "Usage", listingUrl = listingUrl, licence = Licence.CC_BY, keepFiles = 2,
        files = { listing ->
            listing.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.map { it.split(' ').let { (y, u) -> y.toInt() to u } }
        },
        codesBySite = { list ->
            list.toString(Charsets.UTF_8).lines().filter { it.isNotBlank() }.indices.associate { "SA-$it" to listOf("$it") }
        },
        read = { csv ->
            val days = csv.bufferedReader().readLines().filter { it.isNotBlank() }.map { line ->
                val (code, day) = line.split(',').takeIf { it.size == 2 } ?: throw CameraListFormatException("bad line")
                code to LocalDate.parse(day)
            }
            MobileCameraUsage.of(days.groupBy({ it.first }, { it.second }))
        },
    )

    private fun source(state: AuState) = when (state) {
        AuState.SA -> StateCameraSource(
            state, listOf(CameraFeed("sa-list", state, "List", FeedRequest.Get(listUrl), Licence.CC_BY, ::read)),
            credit = "Test", usage = usageFeed,
        )
        else -> StateCameraSource(state, emptyList(), credit = "")
    }

    private val answers = mutableMapOf<String, () -> FeedResponse>()
    private val calls = mutableListOf<FeedCall>()
    private val http = FeedHttp { call -> calls += call; answers[call.url]?.invoke() ?: FeedResponse(404, ByteArray(0), null, null) }

    private fun zip(csv: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("readme.txt")); z.write("not this".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("2026-2027 Camera Offence Report.csv")); z.write(csv.toByteArray()); z.closeEntry()
        }
        return out.toByteArray()
    }

    private fun serveYear(year: Int, csv: String, etag: String? = null) {
        answers[fileUrl(year)] = { FeedResponse(200, zip(csv), etag, null) }
    }

    private val settings = InMemoryDrivingSettings(setOf(AuState.SA))
    private var wifi = true

    private fun repository() = CameraListRepository(
        CameraListStore(folder.root), http, settings, clock, CoroutineScope(Dispatchers.Unconfined), ::source,
        unmetered = { wifi },
    )

    private fun usageCalls() = calls.filter { it.url != listUrl }.map { it.url }

    private fun sa(repo: CameraListRepository) = repo.current().states.first { it.state == AuState.SA }

    init {
        // Four approved sites: 0 used on 29 and 30 Nov, 1 used once in March, 2 used in 2025, 3 never.
        answers[listUrl] = { FeedResponse(200, "Osmond Tce,Norwood\nAdam St,Hindmarsh\nAdams Rd,Trott Park\nNever St,Unused\n".toByteArray(), null, null) }
        answers[listingUrl] = { FeedResponse(200, "2026 ${fileUrl(2026)}\n2025 ${fileUrl(2025)}\n2024 ${fileUrl(2024)}\n".toByteArray(), null, null) }
        serveYear(2026, "0,2026-11-29\n0,2026-11-30\n")
        serveYear(2025, "1,2026-03-03\n2,2025-08-01\n")
        serveYear(2024, "2,2024-08-01\n")
    }

    @Test
    fun onlySitesUsedInTheWindowShowAndTheWindowEndsAtTheNewestData() = runTest {
        val repo = repository()
        repo.refreshDue()
        // Only the two newest files are needed for the longest window here (keepFiles = 2).
        assertEquals(listOf(listingUrl, fileUrl(2026), fileUrl(2025)), usageCalls())

        // 12 months back from 30 Nov 2026 (the newest day), not from today: sites 0 and 1.
        assertEquals(listOf("SA-0", "SA-1"), repo.current().alerts.map { it.id })
        assertEquals(HotspotUse(2, HotspotShade.LIGHT), repo.current().alerts.first().hotspot)
        val usage = sa(repo).usage!!
        assertEquals(LocalDate.parse("2026-11-30"), usage.latestDay)
        assertEquals(2, usage.sitesUsed)
        assertEquals(HotspotWindow.MONTHS_12, usage.window)
    }

    @Test
    fun changingTheWindowRefiltersAtOnceWithoutDownloading() = runTest {
        val repo = repository()
        repo.refreshDue()
        val before = calls.size

        settings.setHotspotWindow(HotspotWindow.DAYS_5)
        assertEquals(listOf("SA-0"), repo.current().alerts.map { it.id })
        // 2 days in 5 is the middle step.
        assertEquals(HotspotShade.MEDIUM, repo.current().alerts.single().hotspot?.shade)
        assertEquals(1, sa(repo).usage!!.sitesUsed)

        settings.setHotspotWindow(HotspotWindow.MONTHS_18)
        assertEquals(listOf("SA-0", "SA-1", "SA-2"), repo.current().alerts.map { it.id })
        assertEquals(before, calls.size)
    }

    @Test
    fun showAllApprovedSitesBringsBackUnusedOnesFaintAndTheyNeverAlert() = runTest {
        val repo = repository()
        repo.refreshDue()
        settings.setShowAllApprovedSites(true)
        val alerts = repo.current().alerts
        assertEquals(listOf("SA-0", "SA-1", "SA-2", "SA-3"), alerts.map { it.id })
        assertEquals(HotspotShade.UNUSED, alerts.last().hotspot?.shade)
        assertEquals(listOf("SA-0", "SA-1"), alertsForDrive(alerts, mobileSiteAlerts = true).map { it.id })
    }

    @Test
    fun usageWaitsForWifiAndUntilThenSitesAreApprovedOnly() = runTest {
        wifi = false
        val repo = repository()
        repo.refreshDue()
        assertEquals(emptyList<String>(), usageCalls())
        val alerts = repo.current().alerts
        assertEquals(4, alerts.size)
        assertTrue(alerts.all { it.hotspot == null })
        assertNull(sa(repo).usage!!.latestDay)

        wifi = true
        repo.refreshDue()
        assertEquals(2, repo.current().alerts.size)
    }

    @Test
    fun usageIsCheckedMonthlyAndAnUnchangedFileIsNotDownloadedAgain() = runTest {
        serveYear(2026, "0,2026-11-29\n0,2026-11-30\n", etag = "\"v1\"")
        val repo = repository()
        repo.refreshDue()
        now += Duration.ofDays(29)
        repo.refreshDue()
        assertEquals(3, usageCalls().size)

        now += Duration.ofDays(1)
        answers[fileUrl(2026)] = { FeedResponse(304, ByteArray(0), "\"v1\"", null) }
        repo.refreshDue()
        assertEquals("\"v1\"", calls.last { it.url == fileUrl(2026) }.ifNoneMatch)
        assertEquals(listOf("SA-0", "SA-1"), repo.current().alerts.map { it.id })
        assertFalse(sa(repo).usage!!.stale)
    }

    @Test
    fun theUsageCacheSurvivesARestartAndOldYearsAreDropped() = runTest {
        repository().refreshDue()
        // A new financial year appears; 2025's file is no longer needed.
        answers[listingUrl] = { FeedResponse(200, "2027 ${fileUrl(2027)}\n2026 ${fileUrl(2026)}\n2025 ${fileUrl(2025)}\n".toByteArray(), null, null) }
        serveYear(2027, "3,2027-07-02\n")
        now += Duration.ofDays(30)
        repository().refreshDue()
        assertFalse(java.io.File(folder.root, "lists/sa-usage-2025.bin").exists())

        answers.clear()
        val again = repository()
        again.load()
        // Now the newest day is 2 Jul 2027: site 3 was used, site 0 (Nov 2026) still is within 12 months.
        assertEquals(listOf("SA-0", "SA-3"), again.current().alerts.map { it.id })
        assertEquals(LocalDate.parse("2027-07-02"), sa(again).usage!!.latestDay)
    }

    @Test
    fun aBrokenUsageFileKeepsTheLastGoodCopyAndMarksUsageStale() = runTest {
        val repo = repository()
        repo.refreshDue()
        now += Duration.ofDays(30)
        answers[fileUrl(2026)] = { FeedResponse(200, zip("<html>new look</html>"), null, null) }
        repo.refreshDue()
        val usage = sa(repo).usage!!
        assertTrue(usage.stale)
        assertEquals(LocalDate.parse("2026-11-30"), usage.latestDay)
        assertEquals(listOf("SA-0", "SA-1"), repo.current().alerts.map { it.id })
    }

    @Test
    fun aCityDownloadBringsTheCameraUseFilesOnAnyNetworkTheDownloadIsAllowed() = runTest {
        // Mobile data: the daily job leaves usage for Wi-Fi, but a download runs under its own network rule.
        wifi = false
        val repo = repository()
        repo.refreshDue()
        assertEquals(emptyList<String>(), usageCalls())
        repo.refreshForDownload(setOf(AuState.SA))
        assertEquals(listOf(listingUrl, fileUrl(2026), fileUrl(2025)), usageCalls())
        assertEquals(LocalDate.parse("2026-11-30"), sa(repo).usage!!.latestDay)
        // Downloading again the same day fetches nothing more.
        val before = calls.size
        now += Duration.ofHours(2)
        repo.refreshForDownload(setOf(AuState.SA))
        assertEquals(before, calls.size)
    }
}
