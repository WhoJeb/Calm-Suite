package app.calm.maps.ui.downloads

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.offline.CityDownloadEntity
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartEntity
import app.calm.maps.data.offline.CityWithParts
import app.calm.maps.data.offline.PartState
import app.calm.maps.data.offline.UpdateOutcome
import app.calm.maps.data.offline.routes.RouteFilesPart
import app.calm.maps.core.offline.CityUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DownloadsTextTest {
    private val zone = ZoneId.of("Australia/Melbourne")
    private val today = LocalDate.of(2026, 12, 19)
    private fun millis(date: LocalDate) = date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun city(map: CityPartEntity, updatedAt: Long = 0) = CityWithParts(
        CityDownloadEntity("melbourne-1", "Melbourne", "listed", 144.5, -38.2, 145.5, -37.5, 15, 0, updatedAt),
        listOf(map) + listOf(CityPart.SEARCH, CityPart.ADDRESSES, CityPart.ROUTES).map {
            CityPartEntity("melbourne-1", it, PartState.NOT_STARTED, 0, null, 0, 0, null, 0)
        },
    )

    private fun map(state: PartState, size: Long = 0, done: Long = 0, total: Long = 0, error: String? = null) =
        CityPartEntity("melbourne-1", CityPart.MAP, state, size, "20260811", done, total, error, 0)

    @Test
    fun sizesReadAsMegabytesThenGigabytes() {
        assertEquals("98 MB", DownloadsText.size(97_900_000))
        assertEquals("1 MB", DownloadsText.size(300_000))
        assertEquals("1.4 GB", DownloadsText.size(1_390_000_000))
    }

    @Test
    fun aFinishedDownloadShowsItsSizeAndWhenItWasUpdated() {
        val c = city(map(PartState.READY, size = 97_900_000), updatedAt = millis(today.minusDays(3)))
        assertEquals("98 MB · Updated 16 Dec", DownloadsText.status(c, mobileData = false, today = today, zone = zone))
    }

    @Test
    fun todayAndYesterdayAreSaidInWords() {
        val c = city(map(PartState.READY, size = 97_900_000), updatedAt = millis(today))
        assertEquals("98 MB · Updated today", DownloadsText.status(c, false, today, zone))
    }

    @Test
    fun aRunningDownloadShowsHowFarItsGot() {
        val c = city(map(PartState.RUNNING, done = 45_000_000, total = 97_900_000))
        assertEquals("Downloading · 45 of 98 MB", DownloadsText.status(c, false, today, zone))
        assertEquals(0.46f, DownloadsText.progress(c)!!, 0.01f)
    }

    @Test
    fun aQueuedDownloadSaysWhatItsWaitingFor() {
        assertEquals("Waiting for Wi-Fi", DownloadsText.status(city(map(PartState.QUEUED)), mobileData = false, today, zone))
        assertEquals("Waiting for a connection", DownloadsText.status(city(map(PartState.QUEUED)), mobileData = true, today, zone))
    }

    @Test
    fun anUpdateInProgressKeepsSayingTheOldCopyWorks() {
        val c = city(map(PartState.RUNNING, size = 97_900_000, done = 10_000_000, total = 99_000_000), updatedAt = millis(today))
        assertEquals("Updating · 10 of 99 MB", DownloadsText.status(c, false, today, zone))
    }

    @Test
    fun aFailureShowsWhy() {
        val c = city(map(PartState.FAILED, error = "Needs 98 MB free; the phone has 40 MB"))
        assertEquals("Needs 98 MB free; the phone has 40 MB", DownloadsText.status(c, false, today, zone))
    }

    @Test
    fun thePartsLineSaysWhatWorksOfflineYet() {
        val c = city(map(PartState.READY, size = 1))
        assertEquals("Map offline · search and addresses later · routes build on Wi-Fi while charging", DownloadsText.parts(c))
    }

    private fun routes(c: CityWithParts, state: PartState, error: String?) = c.copy(
        parts = c.parts.map { if (it.part == CityPart.ROUTES) it.copy(state = state, error = error) else it },
    )

    private fun readyCity(): CityWithParts {
        val c = city(map(PartState.READY, size = 1), updatedAt = millis(today))
        return c.copy(parts = c.parts.map { if (it.part == CityPart.SEARCH || it.part == CityPart.ADDRESSES) it.copy(state = PartState.READY) else it })
    }

    @Test
    fun routesWaitingSayWhenTheyBuildNotJustLater() {
        val c = routes(readyCity(), PartState.QUEUED, RouteFilesPart.WAITING)
        assertEquals("Map, search and addresses offline · routes build on Wi-Fi while charging", DownloadsText.parts(c))
    }

    @Test
    fun routesTheUserChoseToBuildNowSaySo() {
        val c = routes(readyCity(), PartState.QUEUED, RouteFilesPart.BUILDING_NOW)
        assertEquals("Map, search and addresses offline · routes building now", DownloadsText.parts(c))
    }

    @Test
    fun routesWaitingForSomethingElseSayWhat() {
        val c = routes(readyCity(), PartState.QUEUED, "Waiting for a connection")
        assertEquals("Map, search and addresses offline · routes waiting for a connection", DownloadsText.parts(c))
    }

    @Test
    fun routesBeingBuiltAreLeftToTheStatusLine() {
        val c = routes(readyCity(), PartState.RUNNING, null)
        assertEquals("Map, search and addresses offline", DownloadsText.parts(c))
        assertEquals("Building routes", DownloadsText.status(c, false, today, zone))
    }

    @Test
    fun buildRoutesNowIsOfferedOnlyWhileRoutesWaitForWiFiAndCharging() {
        assertTrue(DownloadsText.canBuildRoutesNow(routes(readyCity(), PartState.QUEUED, RouteFilesPart.WAITING)))
        assertTrue(DownloadsText.canBuildRoutesNow(routes(readyCity(), PartState.QUEUED, null)))
        assertFalse(DownloadsText.canBuildRoutesNow(routes(readyCity(), PartState.QUEUED, RouteFilesPart.BUILDING_NOW)))
        assertFalse(DownloadsText.canBuildRoutesNow(routes(readyCity(), PartState.RUNNING, null)))
        assertFalse(DownloadsText.canBuildRoutesNow(routes(readyCity(), PartState.READY, null)))
        // No builder on this phone: nothing to start.
        assertFalse(DownloadsText.canBuildRoutesNow(readyCity()))
        // Still downloading: the city's own job comes first.
        val downloading = routes(city(map(PartState.RUNNING, done = 1, total = 2)), PartState.QUEUED, RouteFilesPart.WAITING)
        assertFalse(DownloadsText.canBuildRoutesNow(downloading))
    }

    @Test
    fun theWaitingForWiFiRowOffersMobileDataForThatOne() {
        assertTrue(DownloadsText.waitsForWifi(city(map(PartState.QUEUED)), mobileData = false))
        assertFalse(DownloadsText.waitsForWifi(city(map(PartState.QUEUED)), mobileData = true))
        assertFalse(DownloadsText.waitsForWifi(city(map(PartState.RUNNING, done = 1, total = 2)), mobileData = false))
        assertFalse(DownloadsText.waitsForWifi(city(map(PartState.READY, size = 1)), mobileData = false))
    }

    @Test
    fun anUpdateWithNoNewerMapSaysSoAndWhatItRefreshed() {
        assertEquals(
            "Already the newest map · camera lists checked",
            DownloadsText.updateNote(UpdateOutcome.NoNewerMap(emptySet(), camerasChecked = true, checkedOnline = true)),
        )
        assertEquals(
            "Already the newest map · updating search",
            DownloadsText.updateNote(UpdateOutcome.NoNewerMap(setOf(CityUpdate.Part.SEARCH), camerasChecked = false, checkedOnline = true)),
        )
        assertEquals(
            "Already the newest map · updating search, addresses and routes",
            DownloadsText.updateNote(
                UpdateOutcome.NoNewerMap(CityUpdate.Part.entries.toSet(), camerasChecked = false, checkedOnline = true),
            ),
        )
        assertEquals("Already the newest map", DownloadsText.updateNote(UpdateOutcome.NoNewerMap(emptySet(), false, true)))
    }

    @Test
    fun anUpdateThatCouldntAskProtomapsDoesntClaimTheMapIsNewest() {
        assertEquals(
            "Couldn't check for a newer map · camera lists checked",
            DownloadsText.updateNote(UpdateOutcome.NoNewerMap(emptySet(), camerasChecked = true, checkedOnline = false)),
        )
    }

    @Test
    fun aNewMapNeedsNoNoteTheRowShowsItDownloading() {
        assertNull(DownloadsText.updateNote(UpdateOutcome.Started))
    }

    @Test
    fun theCameraLineNamesTheStatesThatCameWithTheDownload() {
        val adelaide = Bbox(138.45, -35.20, 138.80, -34.65)
        assertEquals("Cameras · SA", DownloadsText.cameras(adelaide, enabled = setOf(AuState.VIC, AuState.SA)))
        val albury = Bbox(146.80, -36.20, 147.05, -35.98)
        assertEquals("Cameras · NSW, VIC", DownloadsText.cameras(albury, enabled = setOf(AuState.VIC, AuState.NSW)))
    }

    @Test
    fun theCameraLineSaysWhatCameWithTheDownload() {
        val adelaide = Bbox(138.45, -35.20, 138.80, -34.65)
        val sa = CamerasHeld(fixed = true, mobile = true, usageUpTo = LocalDate.parse("2026-11-30"))
        assertEquals(
            "Cameras · SA (fixed, mobile, use up to 30 Nov)",
            DownloadsText.cameras(adelaide, enabled = setOf(AuState.SA), held = mapOf(AuState.SA to sa)),
        )
        val albury = Bbox(146.80, -36.20, 147.05, -35.98)
        assertEquals(
            "Cameras · NSW (fixed, mobile), VIC",
            DownloadsText.cameras(albury, setOf(AuState.VIC, AuState.NSW), mapOf(AuState.NSW to CamerasHeld(fixed = true, mobile = true, usageUpTo = null))),
        )
        // Nothing saved yet reads as before.
        assertEquals("Cameras · SA", DownloadsText.cameras(adelaide, setOf(AuState.SA), mapOf(AuState.SA to CamerasHeld(false, false, null))))
    }

    @Test
    fun whatAStateHoldsComesFromItsSavedListsKinds() {
        val held = CamerasHeld.of(
            setOf(app.calm.maps.core.driving.AlertType.RED_LIGHT_SPEED, app.calm.maps.core.driving.AlertType.MOBILE_APPROVED_SITE),
            usageUpTo = null,
        )
        assertEquals(CamerasHeld(fixed = true, mobile = true, usageUpTo = null), held)
        assertEquals(CamerasHeld(fixed = false, mobile = true, usageUpTo = null), CamerasHeld.of(setOf(app.calm.maps.core.driving.AlertType.TRAILER_SITE), null))
    }

    @Test
    fun aStateTurnedOffSaysSo() {
        val adelaide = Bbox(138.45, -35.20, 138.80, -34.65)
        assertEquals("SA cameras off in Driving data", DownloadsText.cameras(adelaide, enabled = setOf(AuState.VIC)))
    }

    @Test
    fun aStateWithNoListThePhoneCanReadSaysSo() {
        val hobart = Bbox(147.10, -43.05, 147.50, -42.70)
        assertEquals("No camera list the phone can read for Tasmania", DownloadsText.cameras(hobart, enabled = setOf(AuState.VIC)))
    }

    @Test
    fun placesAbroadHaveNoCameraLine() {
        assertEquals(null, DownloadsText.cameras(Bbox(-97.10, 32.60, -96.50, 33.10), enabled = setOf(AuState.VIC)))
    }

    private fun withPart(c: CityWithParts, part: CityPart, state: PartState) = c.copy(
        parts = c.parts.map { if (it.part == part) it.copy(state = state) else it },
    )

    @Test
    fun aFinishedPartLeftRunningUntilTheSwapDoesntHideTheStepAfterIt() {
        // Parts stay RUNNING in the database until the whole city swaps in, so the newest running one is the step.
        val all = city(map(PartState.RUNNING, done = 27_000_000, total = 27_000_000))
        val c = all.copy(parts = all.parts.map {
            when (it.part) {
                CityPart.SEARCH -> it.copy(state = PartState.RUNNING, updatedAt = 1_000)
                CityPart.ADDRESSES -> it.copy(state = PartState.RUNNING, updatedAt = 2_000)
                else -> it
            }
        })
        assertEquals("Getting addresses", DownloadsText.status(c, mobileData = false, today, zone))
    }

    @Test
    fun onceTheMapIsInTheRowSaysWhichPartIsBeingBuilt() {
        val all = city(map(PartState.RUNNING, done = 27_000_000, total = 27_000_000))
        assertEquals(
            "Building search",
            DownloadsText.status(withPart(all, CityPart.SEARCH, PartState.RUNNING), false, today, zone),
        )
        assertEquals(
            "Getting addresses",
            DownloadsText.status(withPart(all, CityPart.ADDRESSES, PartState.RUNNING), false, today, zone),
        )
        val ready = city(map(PartState.READY, size = 27_000_000), updatedAt = millis(today))
        assertEquals(
            "Getting addresses",
            DownloadsText.status(withPart(ready, CityPart.ADDRESSES, PartState.RUNNING), false, today, zone),
        )
    }

    @Test
    fun aMapStillArrivingKeepsItsMegabytes() {
        val c = withPart(city(map(PartState.RUNNING, done = 12_000_000, total = 27_000_000)), CityPart.SEARCH, PartState.RUNNING)
        assertEquals("Downloading · 12 of 27 MB", DownloadsText.status(c, false, today, zone))
    }
}
