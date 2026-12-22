package app.calm.maps.core.driving

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeedRingTest {

    @Test
    fun ringFillsTowardTheLimitAndShowsTheLimit() {
        val ring = speedRing(speedKmh = 30.0, limitKmh = 60)
        assertEquals(0.5, ring.fill, 1e-9)
        assertEquals("60", ring.display)
        assertEquals(30, ring.speedKmh)
        assertFalse(ring.over)
        assertEquals(SpeedRingState.NORMAL, ring.state)
    }

    @Test
    fun ringIsFullAtTheLimitButNotOver() {
        val ring = speedRing(speedKmh = 60.0, limitKmh = 60)
        assertEquals(1.0, ring.fill, 1e-9)
        assertFalse(ring.over)
        assertEquals(SpeedRingState.NORMAL, ring.state)
    }

    @Test
    fun overTheLimitCapsTheFillAndTurnsRed() {
        val ring = speedRing(speedKmh = 72.0, limitKmh = 60)
        assertEquals(1.0, ring.fill, 1e-9)
        assertTrue(ring.over)
        assertEquals(SpeedRingState.OVER, ring.state)
        assertEquals("60", ring.display)
    }

    @Test
    fun theDefaultToleranceIsZero() {
        assertEquals(0.0, SPEED_RING_OVER_TOLERANCE_KMH)
        assertTrue(speedRing(speedKmh = 60.4, limitKmh = 60).over)
    }

    @Test
    fun aToleranceAllowsSmallExcessWithoutTurningRed() {
        assertFalse(speedRing(speedKmh = 62.0, limitKmh = 60, toleranceKmh = 3.0).over)
        assertTrue(speedRing(speedKmh = 63.5, limitKmh = 60, toleranceKmh = 3.0).over)
    }

    @Test
    fun unknownLimitShowsAQuestionMarkAndAnEmptyRing() {
        val ring = speedRing(speedKmh = 80.0, limitKmh = null)
        assertEquals("?", ring.display)
        assertEquals(0.0, ring.fill, 1e-9)
        assertFalse(ring.over)
        assertEquals(SpeedRingState.UNKNOWN, ring.state)
        assertEquals(80, ring.speedKmh)
    }

    @Test
    fun anActiveSchoolZoneUsesTheLowerLimit() {
        val ring = speedRing(
            speedKmh = 30.0,
            limitKmh = 60,
            schoolZone = SchoolZone(limitKmh = 40, status = SchoolZoneStatus.ACTIVE),
        )
        assertEquals("40", ring.display)
        assertEquals(0.75, ring.fill, 1e-9)
        assertEquals(SpeedRingState.SCHOOL_ZONE_ACTIVE, ring.state)
        assertFalse(ring.over)
    }

    @Test
    fun overInAnActiveSchoolZoneIsRedButKeepsTheSchoolZoneState() {
        val ring = speedRing(
            speedKmh = 50.0,
            limitKmh = 60,
            schoolZone = SchoolZone(limitKmh = 40, status = SchoolZoneStatus.ACTIVE),
        )
        assertTrue(ring.over)
        assertEquals(SpeedRingState.SCHOOL_ZONE_ACTIVE, ring.state)
    }

    @Test
    fun anInactiveSchoolZoneUsesTheRoadLimit() {
        val ring = speedRing(
            speedKmh = 50.0,
            limitKmh = 60,
            schoolZone = SchoolZone(limitKmh = 40, status = SchoolZoneStatus.INACTIVE),
        )
        assertEquals("60", ring.display)
        assertFalse(ring.over)
        assertEquals(SpeedRingState.NORMAL, ring.state)
    }

    @Test
    fun anUnsureSchoolZoneShowsCheckSignsInsteadOfANumber() {
        val ring = speedRing(
            speedKmh = 50.0,
            limitKmh = 60,
            schoolZone = SchoolZone(limitKmh = 40, status = SchoolZoneStatus.UNSURE),
        )
        assertEquals(SpeedRingState.SCHOOL_ZONE_CHECK_SIGNS, ring.state)
        assertEquals("?", ring.display)
        // Still red above the road's own limit, which applies either way.
        assertFalse(ring.over)
        assertTrue(
            speedRing(
                speedKmh = 65.0,
                limitKmh = 60,
                schoolZone = SchoolZone(limitKmh = 40, status = SchoolZoneStatus.UNSURE),
            ).over,
        )
    }
}
