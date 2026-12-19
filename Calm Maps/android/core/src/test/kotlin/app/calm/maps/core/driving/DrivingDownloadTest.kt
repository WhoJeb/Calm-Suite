package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a city download fetches of the driving data for the states its area touches (ADR 0008 amendment 2026-12-20). */
class DrivingDownloadTest {
    private val now = Instant.parse("2026-12-20T02:00:00Z")

    @Test
    fun aDownloadInAdelaideFetchesEverySaListAndItsCameraUse() {
        val plan = drivingDataForDownload(setOf(AuState.SA), lastChecked = { null }, now = now)
        assertEquals(listOf("sa-mobile", "sa-fixed"), plan.feeds.map { it.id })
        assertEquals(listOf("sa-usage"), plan.usage.map { it.id })
    }

    @Test
    fun aDownloadAcrossABorderFetchesBothStatesLists() {
        val plan = drivingDataForDownload(setOf(AuState.VIC, AuState.NSW), lastChecked = { null }, now = now)
        assertEquals(listOf("nsw-fixed", "nsw-red-light-speed", "nsw-mobile", "vic-fixed", "vic-mobile"), plan.feeds.map { it.id })
        assertTrue(plan.usage.isEmpty())
    }

    @Test
    fun whatWasCheckedWithinTheDayIsSkippedEvenIfTheStatesScheduleSaysItIsDue() {
        val checked = mapOf(
            "sa-mobile" to now - Duration.ofHours(3),
            "sa-fixed" to now - Duration.ofHours(30),
            "sa-usage" to now - Duration.ofMinutes(5),
        )
        val plan = drivingDataForDownload(setOf(AuState.SA), lastChecked = checked::get, now = now)
        assertEquals(listOf("sa-fixed"), plan.feeds.map { it.id })
        assertTrue(plan.usage.isEmpty())
    }

    @Test
    fun aListCheckedADayAgoIsFetchedAgain() {
        val plan = drivingDataForDownload(setOf(AuState.ACT), lastChecked = { now - DOWNLOAD_FRESH_FOR }, now = now)
        assertEquals(listOf("act"), plan.feeds.map { it.id })
    }

    @Test
    fun statesWithNothingToReadFetchNothing() {
        val plan = drivingDataForDownload(setOf(AuState.TAS, AuState.NT), lastChecked = { null }, now = now)
        assertTrue(plan.feeds.isEmpty() && plan.usage.isEmpty())
        assertTrue(plan.isEmpty)
    }
}
