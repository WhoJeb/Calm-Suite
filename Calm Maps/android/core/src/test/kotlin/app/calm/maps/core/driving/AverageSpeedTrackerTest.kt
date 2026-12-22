package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AverageSpeedTrackerTest {

    private val t0 = Instant.parse("2026-12-19T00:00:00Z")
    private fun at(seconds: Long) = t0.plusSeconds(seconds)

    @Test
    fun beforeTheZoneThereIsNoAverage() {
        val tracker = AverageSpeedTracker(zoneStartMetres = 1_000.0, zoneEndMetres = 5_000.0)
            .sample(at(0), progressMetres = 500.0, speedKmh = 90.0)
        assertEquals(AverageSpeedTracker.Phase.BEFORE_ZONE, tracker.phase)
        assertNull(tracker.averageKmh)
    }

    @Test
    fun enteringTheZoneStartsTheAverageAtTheFirstSpeed() {
        val tracker = AverageSpeedTracker(1_000.0, 5_000.0)
            .sample(at(0), 900.0, 100.0)
            .sample(at(2), 1_010.0, 80.0)
        assertEquals(AverageSpeedTracker.Phase.IN_ZONE, tracker.phase)
        assertEquals(80.0, tracker.averageKmh!!, 1e-9)
    }

    @Test
    fun theAverageIsTimeWeightedAcrossSamples() {
        // 10 s going from 60 to 80 (mean 70), then 10 s at 80: (700 + 800) / 20 = 75.
        val tracker = AverageSpeedTracker(1_000.0, 5_000.0)
            .sample(at(0), 1_000.0, 60.0)
            .sample(at(10), 1_200.0, 80.0)
            .sample(at(20), 1_420.0, 80.0)
        assertEquals(75.0, tracker.averageKmh!!, 1e-9)
    }

    @Test
    fun leavingTheZoneFreezesTheAverage() {
        val tracker = AverageSpeedTracker(1_000.0, 5_000.0)
            .sample(at(0), 1_000.0, 60.0)
            .sample(at(10), 1_200.0, 80.0)
            .sample(at(20), 5_100.0, 120.0)
            .sample(at(30), 5_400.0, 120.0)
        assertEquals(AverageSpeedTracker.Phase.AFTER_ZONE, tracker.phase)
        assertEquals(70.0, tracker.averageKmh!!, 1e-9)
    }

    @Test
    fun aRoadSectionZoneSpansTheRouteFromItsFirstToLastPoint() {
        val route = (0..30).map { LatLng(-37.83 + it * 0.001, 144.96) }
        val section = AlertShape.RoadSection(listOf(LatLng(-37.825, 144.96), LatLng(-37.815, 144.96)))
        val span = zoneSpanOnRoute(route, section)!!
        assertEquals(556.0, span.start, 2.0)
        assertEquals(1_668.0, span.endInclusive, 2.0)
    }

    @Test
    fun aSectionOffTheRouteHasNoSpan() {
        val route = (0..30).map { LatLng(-37.83 + it * 0.001, 144.96) }
        val section = AlertShape.RoadSection(listOf(LatLng(-37.825, 145.0), LatLng(-37.815, 145.0)))
        assertNull(zoneSpanOnRoute(route, section))
    }
}
