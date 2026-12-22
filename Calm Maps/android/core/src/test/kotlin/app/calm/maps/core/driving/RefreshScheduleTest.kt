package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RefreshScheduleTest {

    private val last = Instant.parse("2026-12-01T00:00:00Z")
    private fun after(days: Long) = last + Duration.ofDays(days)

    @Test
    fun neverFetchedIsAlwaysDue() {
        AuState.entries.forEach { assertTrue(isCameraListDue(it, lastFetched = null, now = last), "$it") }
    }

    @Test
    fun saAndWaAreWeekly() {
        for (state in listOf(AuState.SA, AuState.WA)) {
            assertFalse(isCameraListDue(state, last, after(6)))
            assertTrue(isCameraListDue(state, last, after(7)))
        }
    }

    @Test
    fun nswAndActAreCheckedWeeklyForChanges() {
        for (state in listOf(AuState.NSW, AuState.ACT)) {
            assertFalse(isCameraListDue(state, last, after(6)))
            assertTrue(isCameraListDue(state, last, after(7)))
        }
    }

    @Test
    fun vicAndTasAreMonthly() {
        for (state in listOf(AuState.VIC, AuState.TAS)) {
            assertFalse(isCameraListDue(state, last, after(29)))
            assertTrue(isCameraListDue(state, last, after(30)))
        }
    }

    @Test
    fun qldIsQuarterly() {
        assertFalse(isCameraListDue(AuState.QLD, last, after(90)))
        assertTrue(isCameraListDue(AuState.QLD, last, after(91)))
    }

    @Test
    fun eachStateHasItsInterval() {
        assertEquals(Duration.ofDays(7), cameraListRefreshInterval(AuState.WA))
        assertEquals(Duration.ofDays(30), cameraListRefreshInterval(AuState.VIC))
        assertEquals(Duration.ofDays(91), cameraListRefreshInterval(AuState.QLD))
    }

    @Test
    fun cameraUsageIsCheckedMonthly() {
        assertTrue(isCameraUsageDue(lastChecked = null, now = last))
        assertFalse(isCameraUsageDue(last, after(29)))
        assertTrue(isCameraUsageDue(last, after(30)))
    }
}
