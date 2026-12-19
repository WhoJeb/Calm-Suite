package app.calm.maps.core.trip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The speed limit along a route, from the router's road edges (ADR 0008 point 5). */
class RouteSpeedLimitsTest {

    @Test
    fun `the limit at a point is the limit of the road edge it falls on`() {
        val limits = RouteSpeedLimits.fromEdges(
            listOf(RoadEdge(300.0, 60, "Enmore Rd"), RoadEdge(500.0, 40, "King St"), RoadEdge(200.0, 50, "Church St")),
            routeMetres = 1000.0,
        )
        assertEquals(60, limits.limitAt(0.0))
        assertEquals(60, limits.limitAt(299.0))
        assertEquals(40, limits.limitAt(301.0))
        assertEquals(50, limits.limitAt(999.0))
        assertEquals(50, limits.limitAt(1200.0), "past the end: the last road")
    }

    @Test
    fun `a road with no limit in the map data has none, never a guess`() {
        val limits = RouteSpeedLimits.fromEdges(listOf(RoadEdge(100.0, 60), RoadEdge(100.0, null)), routeMetres = 200.0)
        assertNull(limits.limitAt(150.0))
    }

    @Test
    fun `edge lengths are stretched to the route's own length`() {
        // The edges add up to 990 m, the route says 1 km: the change of limit moves from 495 m to 500 m.
        val limits = RouteSpeedLimits.fromEdges(listOf(RoadEdge(495.0, 100), RoadEdge(495.0, 80)), routeMetres = 1000.0)
        assertEquals(100, limits.limitAt(498.0))
        assertEquals(80, limits.limitAt(502.0))
    }

    @Test
    fun `with no edges every limit is unknown`() {
        assertNull(RouteSpeedLimits.NONE.limitAt(10.0))
        assertNull(RouteSpeedLimits.fromEdges(emptyList(), routeMetres = 500.0).limitAt(10.0))
    }

    @Test
    fun `stretches give where each limit starts, joining neighbours with the same limit`() {
        val limits = RouteSpeedLimits.fromEdges(
            listOf(RoadEdge(100.0, 60), RoadEdge(200.0, 60), RoadEdge(300.0, 40), RoadEdge(100.0, null)),
            routeMetres = 700.0,
        )
        assertEquals(
            listOf(LimitStretch(0.0, 300.0, 60), LimitStretch(300.0, 600.0, 40), LimitStretch(600.0, 700.0, null)),
            limits.stretches,
        )
    }
}
