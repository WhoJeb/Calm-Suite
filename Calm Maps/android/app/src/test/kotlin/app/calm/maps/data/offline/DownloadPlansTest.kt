package app.calm.maps.data.offline

import app.calm.maps.data.offline.DownloadPlans.Network
import app.calm.maps.data.offline.DownloadPlans.Scheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which scheduler runs each part of a download, and under what conditions (ADR 0005 amendment, 2026-12-19: Android's
 * 10-minute job limit). What the user starts with a tap is a user-initiated data transfer job; what the phone does on
 * its own stays with WorkManager and fits each run under the limit.
 */
class DownloadPlansTest {
    @Test
    fun `a city download the user taps is a user-initiated job on Wi-Fi, with room to spare, charging not needed`() {
        val plan = DownloadPlans.city(mobileData = false)
        assertEquals(Scheduler.USER_INITIATED_JOB, plan.scheduler)
        assertEquals(Network.UNMETERED, plan.network)
        assertTrue(plan.storageNotLow)
        assertFalse(plan.charging)
    }

    @Test
    fun `with mobile data allowed, any connection will do`() {
        assertEquals(Network.ANY, DownloadPlans.city(mobileData = true).network)
        assertEquals(Network.ANY, DownloadPlans.homeAddresses(mobileData = true, stateCode = "SA").network)
    }

    @Test
    fun `getting the home state's addresses is a user-initiated job too, sized for the bytes it reads`() {
        val plan = DownloadPlans.homeAddresses(mobileData = false, stateCode = "VIC")
        assertEquals(Scheduler.USER_INITIATED_JOB, plan.scheduler)
        assertEquals(Network.UNMETERED, plan.network)
        assertTrue(plan.storageNotLow)
        assertFalse(plan.charging)
        assertEquals(250_000_000L, plan.estimatedDownloadBytes)
    }

    @Test
    fun `a state not measured yet gives JobScheduler no size rather than a guess`() {
        assertEquals(null, DownloadPlans.homeAddresses(mobileData = false, stateCode = "SA").estimatedDownloadBytes)
        assertEquals(null, DownloadPlans.homeAddresses(mobileData = false, stateCode = null).estimatedDownloadBytes)
    }

    @Test
    fun `route files build on their own, so they stay with WorkManager, on Wi-Fi and while charging`() {
        val plan = DownloadPlans.routes()
        assertEquals(Scheduler.WORK_MANAGER, plan.scheduler)
        assertEquals(Network.UNMETERED, plan.network)
        assertTrue(plan.charging)
        assertTrue(plan.storageNotLow)
    }

    @Test
    fun `build routes now drops Wi-Fi and charging, but is still WorkManager runs that fit under the limit`() {
        val plan = DownloadPlans.routesNow()
        assertEquals(Scheduler.WORK_MANAGER, plan.scheduler)
        assertEquals(Network.ANY, plan.network)
        assertFalse(plan.charging)
        assertTrue(plan.storageNotLow)
    }

    @Test
    fun `when Android won't take a user-initiated job (the app isn't on screen), the same work runs as a plain job`() {
        val plan = DownloadPlans.city(mobileData = false)
        val fallback = DownloadPlans.fallback(plan)
        assertEquals(Scheduler.REGULAR_JOB, fallback.scheduler)
        assertEquals(plan.copy(scheduler = Scheduler.REGULAR_JOB), fallback)
    }

    @Test
    fun `job ids are stable per download, differ between downloads and never take the addresses job's id`() {
        val adelaide = DownloadPlans.cityJobId("adelaide-1a2b3c")
        assertEquals(adelaide, DownloadPlans.cityJobId("adelaide-1a2b3c"))
        assertNotEquals(adelaide, DownloadPlans.cityJobId("melbourne-9f8e7d"))
        val many = (0 until 5_000).map { DownloadPlans.cityJobId("city-$it") }
        assertTrue(many.none { it == DownloadPlans.HOME_ADDRESSES_JOB_ID })
        assertTrue(many.all { it > 0 })
    }
}
