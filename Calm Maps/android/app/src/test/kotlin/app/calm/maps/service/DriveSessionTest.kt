package app.calm.maps.service

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.RoadEdge
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.routing.FakeRouteProvider
import app.calm.maps.data.routing.RouteProvider
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.RoutingFailure
import app.calm.maps.data.routing.SpeedLimitProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.cos

class DriveSessionTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-20T22:41:00Z"), ZoneId.of("Australia/Sydney"))
    private val departure = LocalDateTime.of(2026, 12, 21, 9, 41)
    private val trip = Trip(listOf(Stop(FakeRouteProvider.DESTINATION)))
    private suspend fun kingSt(): Route = FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure, choices = false).first()

    private val noLimits = SpeedLimitProvider { _, _ -> RouteSpeedLimits.NONE }

    private fun session(
        route: Route,
        fixes: Flow<GpsFix>,
        routes: RouteProvider = FakeRouteProvider(),
        limits: SpeedLimitProvider = noLimits,
        fixedLimits: RouteSpeedLimits? = null,
        demo: DemoDrive? = null,
    ) = DriveSession(
        trip = trip,
        route = route,
        fixes = fixes,
        routes = routes,
        speedLimits = limits,
        text = GuidanceText(),
        clock = clock,
        fixedLimits = fixedLimits,
        alerts = { listOfNotNull(demo?.camera) },
        demo = demo != null,
    )

    @Test
    fun `the demo drive's camera chip and speed ring always show the same limit`() = runTest {
        val route = kingSt()
        val demo = DemoDrive(route)
        val s = session(route, demo.fixes(), fixedLimits = demo.limits, demo = demo)
        val frames = mutableListOf<NavFrame>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { s.frames.collect { frames += it } }
        s.run()
        collector.cancel()

        val withChip = frames.filter { it.alert != null }
        assertTrue("the camera chip shows on the way", withChip.isNotEmpty())
        for (f in withChip) assertEquals(f.ring.display, f.alert!!.limitKmh.toString())
        assertTrue("King St at 40 turns the ring red", frames.any { it.ring.over && it.ring.display == "40" })
        assertTrue("the demo arrives", frames.last().arrived)
    }

    @Test
    fun `the voice says the first turn at the start and the arrival at the end`() = runTest {
        val route = kingSt()
        val demo = DemoDrive(route)
        val s = session(route, demo.fixes(), fixedLimits = demo.limits, demo = demo)
        val lines = mutableListOf<String>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { s.spoken.collect { lines += it } }
        s.run()
        collector.cancel()
        assertEquals("In 300 metres, turn right onto King Street.", lines.first())
        assertEquals("You've arrived at Marlowe & Finch.", lines.last())
        assertTrue("Church St is spoken on the way", lines.any { "Church Street" in it && it.startsWith("In ") })
    }

    @Test
    fun `the ring shows the limit fetched for the route, and a question mark until it comes`() = runTest {
        val route = kingSt()
        val limits = SpeedLimitProvider { r, _ -> RouteSpeedLimits.fromEdges(listOf(RoadEdge(r.distanceMetres, 50)), r.distanceMetres) }
        val s = session(route, flow { emit(fixAt(100.0, 0.0, t = 1)) }, limits = limits)
        assertEquals("?", s.frames.value.ring.display)
        s.run()
        assertEquals("50", s.frames.value.ring.display)
    }

    @Test
    fun `going off route for more than 5 s reroutes from where the car is to the stops left`() = runTest {
        val route = kingSt()
        val asked = mutableListOf<Pair<LatLng, Trip>>()
        val routes = object : RouteProvider {
            override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
                asked += start to trip
                return FakeRouteProvider().routes(start, trip, departure, choices)
            }
        }
        // Along Enmore Rd, then off it to the north for 7 s.
        val fixes = flowOf(
            fixAt(50.0, 0.0, t = 0),
            fixAt(100.0, 0.0, t = 4),
            fixAt(110.0, 80.0, t = 5),
            fixAt(110.0, 120.0, t = 8),
            fixAt(110.0, 160.0, t = 12),
        )
        val s = session(route, fixes, routes = routes)
        s.run()
        assertEquals(1, asked.size)
        assertEquals(fixAt(110.0, 160.0, t = 12).position, asked.single().first)
        assertEquals(trip.stops, asked.single().second.stops)
        assertNotNull(s.currentRoute.value)
        assertFalse(s.frames.value.rerouting)
    }

    @Test
    fun `with no signal the reroute waits and the old route stays`() = runTest {
        val route = kingSt()
        var asked = 0
        val routes = object : RouteProvider {
            override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
                asked++
                throw RoutingException(RoutingFailure.NO_SIGNAL)
            }
        }
        val fixes = flowOf(fixAt(50.0, 0.0, t = 0), fixAt(110.0, 80.0, t = 1), fixAt(110.0, 120.0, t = 7), fixAt(110.0, 130.0, t = 8))
        val s = session(route, fixes, routes = routes)
        s.run()
        assertEquals("one try, then a wait before the next", 1, asked)
        assertTrue(route === s.currentRoute.value)
        assertFalse(s.frames.value.rerouting)
    }

    /** A fix [x] metres east and [y] north of the fake routes' start, at second [t]. */
    private fun fixAt(x: Double, y: Double, t: Long) = GpsFix(
        LatLng(
            FakeRouteProvider.ORIGIN.lat + y / METRES_PER_DEGREE,
            FakeRouteProvider.ORIGIN.lng + x / (METRES_PER_DEGREE * cos(Math.toRadians(FakeRouteProvider.ORIGIN.lat))),
        ),
        timeMillis = t * 1000,
        speedMps = 12.0,
        accuracyMetres = 5.0,
    )
}
