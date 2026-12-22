package app.calm.maps.ui.downloads

import app.calm.maps.data.index.HomeAddressState
import app.calm.maps.data.index.HomeAddressStatus
import app.calm.maps.data.index.HomeAddresses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The Offline maps screen's addresses row, in words. */
class AddressesTextTest {
    private val zone = ZoneId.of("Australia/Melbourne")
    private val today = LocalDate.of(2026, 12, 19)
    private fun millis(date: LocalDate) = date.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    private fun status(s: HomeAddressStatus, mobileData: Boolean = false) =
        DownloadsText.addresses(s, "Victoria", HomeAddresses.estimatedBytes("VIC"), mobileData, today, zone)

    @Test
    fun beforeAnythingDownloadsItSaysWhatItIsAndHowBig() {
        assertEquals("Searched online. Download to search with no signal · about 475 MB", status(HomeAddressStatus()))
    }

    @Test
    fun aStateNotMeasuredYetGetsNoSizeRatherThanAGuess() {
        assertNull(HomeAddresses.estimatedBytes("SA"))
        assertEquals(
            "Searched online. Download to search with no signal",
            DownloadsText.addresses(HomeAddressStatus(), "South Australia", HomeAddresses.estimatedBytes("SA"), false, today, zone),
        )
    }

    @Test
    fun whileItWaitsOrBuildsItSaysSoAndThatChargingHelps() {
        assertEquals("Waiting for Wi-Fi · best while charging", status(HomeAddressStatus(HomeAddressState.QUEUED)))
        assertEquals("Waiting for a connection · best while charging", status(HomeAddressStatus(HomeAddressState.QUEUED), mobileData = true))
        assertEquals("Getting addresses · 42% · best while charging", status(HomeAddressStatus(HomeAddressState.RUNNING, done = 420, total = 1000)))
        assertEquals(0.42f, DownloadsText.addressesProgress(HomeAddressStatus(HomeAddressState.RUNNING, done = 420, total = 1000))!!, 1e-6f)
        assertNull(DownloadsText.addressesProgress(HomeAddressStatus(HomeAddressState.QUEUED)))
    }

    @Test
    fun onThePhoneItShowsSizeReleaseAndWhenUpdated() {
        val ready = HomeAddressStatus(HomeAddressState.READY, sizeBytes = 475_557_888, version = "2026-11", updatedAt = millis(today))
        assertEquals("476 MB · G-NAF Nov 2026 · Updated today", status(ready))
        assertEquals("476 MB · G-NAF Nov 2026 · Updated today · Feb 2027 is out", status(ready.copy(newerRelease = "2027-02")))
    }

    @Test
    fun anUpdateInProgressKeepsTheOldFileWorking() {
        val updating = HomeAddressStatus(HomeAddressState.RUNNING, done = 100, total = 1000, sizeBytes = 475_557_888, version = "2026-11")
        assertEquals("Updating · 10% · best while charging", status(updating))
    }

    @Test
    fun aFailureSaysWhy() {
        assertEquals("Needs about 1.5 GB free while it builds", status(HomeAddressStatus(HomeAddressState.FAILED, error = "Needs about 1.5 GB free while it builds")))
        assertEquals("Didn't finish", status(HomeAddressStatus(HomeAddressState.FAILED)))
    }
}
