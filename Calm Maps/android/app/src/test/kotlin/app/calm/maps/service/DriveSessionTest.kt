package app.calm.maps.service

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.RoadEdge
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.data.routing.FakeRouteProvider
import app.calm.maps.data.routing.RouteProvider
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.RoutingFailure
import app.calm.maps.data.routing.SpeedLimitProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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
import kotlin.coroutines.EmptyCoroutineContext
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
        trip: Trip = this.trip,
        alerts: Flow<List<Alert>>? = null,
    ) = DriveSession(
        trip = trip,
        route = route,
        fixes = fixes,
        routes = routes,
        speedLimits = limits,
        text = GuidanceText(),
        clock = clock,
        fixedLimits = fixedLimits,
        alerts = alerts ?: flowOf(listOfNotNull(demo?.camera)),
        demo = demo != null,
        // The test's own dispatcher, so the alerts are ready in the test's time.
        work = EmptyCoroutineContext,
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
        for (f in withChip) assertEquals(f.ring?.display, f.alert!!.limitKmh.toString())
        assertTrue("King St at 40 turns the ring red", frames.any { it.ring?.over == true && it.ring?.display == "40" })
        assertTrue("the demo arrives", frames.last().arrived)
    }

    @Test
    fun `a new camera chip chimes once, not on every update`() = runTest {
        val route = kingSt()
        val demo = DemoDrive(route)
        val s = session(route, demo.fixes(), fixedLimits = demo.limits, demo = demo)
        val frames = mutableListOf<NavFrame>()
        val chimes = mutableListOf<String>()
        val c1 = launch(start = CoroutineStart.UNDISPATCHED) { s.frames.collect { frames += it } }
        val c2 = launch(start = CoroutineStart.UNDISPATCHED) { s.chimes.collect { chimes += it.alert.id } }
        s.run()
        c1.cancel()
        c2.cancel()
        assertTrue("the chip shows on several frames", frames.count { it.alert != null } > 1)
        assertEquals(listOf("demo-camera"), chimes)
    }

    @Test
    fun `starting a drive doesn't look at the alerts, they are worked out once it runs`() = runTest {
        // Starting used to find every alert on the route there and then, on the main thread: with SA's street sites
        // on the phone that froze the app as Start was tapped (ANR, 2026-12-20).
        val route = kingSt()
        val demo = DemoDrive(route)
        var looked = 0
        val alerts = flow {
            looked++
            emit(listOfNotNull(demo.camera))
        }
        val s = session(route, demo.fixes(), fixedLimits = demo.limits, demo = demo, alerts = alerts)
        assertEquals("nothing looked at while starting", 0, looked)
        assertEquals("and no chip until they're worked out", null, s.frames.value.alert)
        val frames = mutableListOf<NavFrame>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { s.frames.collect { frames += it } }
        s.run()
        collector.cancel()
        assertEquals("looked at once for the one route", 1, looked)
        assertTrue("then the chip shows", frames.any { it.alert?.alert?.id == "demo-camera" })
    }

    @Test
    fun `walks and rides get no speed ring, no camera chip and no chime`() = runTest {
        val route = kingSt()
        val demo = DemoDrive(route)
        for (mode in listOf(TravelMode.WALKING, TravelMode.CYCLING)) {
            val s = session(route, demo.fixes(), fixedLimits = demo.limits, demo = demo, trip = trip.copy(mode = mode))
            val frames = mutableListOf<NavFrame>()
            val chimes = mutableListOf<String>()
            val c1 = launch(start = CoroutineStart.UNDISPATCHED) { s.frames.collect { frames += it } }
            val c2 = launch(start = CoroutineStart.UNDISPATCHED) { s.chimes.collect { chimes += it.alert.id } }
            s.run()
            c1.cancel()
            c2.cancel()
            assertTrue("$mode arrives", frames.last().arrived)
            assertTrue("$mode: no ring", frames.all { it.ring == null })
            assertTrue("$mode: no camera chip", frames.all { it.alert == null })
            assertEquals(emptyList<String>(), chimes)
        }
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
        assertEquals("?", s.frames.value.ring?.display)
        s.run()
        assertEquals("50", s.frames.value.ring?.display)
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

    /** Records where it was asked to reroute from and which way the car was heading. */
    private class Rerouter(val asked: MutableList<Pair<LatLng, Double?>> = mutableListOf()) : RouteProvider {
        override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean) =
            FakeRouteProvider().routes(start, trip, departure, choices)

        override suspend fun reroute(start: LatLng, trip: Trip, departure: LocalDateTime, heading: Double?): List<Route> {
            asked += start to heading
            return routes(start, trip, departure, choices = false)
        }
    }

    @Test
    fun `pulled in at a servo, the way on starts from the servo, once, and the car is drawn there`() = runTest {
        val routes = Rerouter()
        val servo = { t: Long -> fixAt(100.0, 25.0, t).copy(speedMps = 0.0) }
        val s = session(kingSt(), flow {
            emit(fixAt(80.0, 0.0, t = 0))
            for (t in 5L..14L) emit(servo(t))
            assertEquals("drawn at the servo, not on the road", servo(5).position, s0!!.frames.value.position)
            for (t in 15L..300L step 5) emit(servo(t))
        }, routes = routes).also { s0 = it }
        s.run()
        assertEquals(listOf(servo(15).position to null), routes.asked)
    }

    private var s0: DriveSession? = null

    @Test
    fun `waiting at the lights doesn't reroute`() = runTest {
        val routes = Rerouter()
        session(kingSt(), flow { for (t in 0L..90L step 5) emit(fixAt(100.0, 5.0, t).copy(speedMps = 0.0)) }, routes = routes).run()
        assertTrue(routes.asked.isEmpty())
    }

    @Test
    fun `stopped at the trip's own next stop doesn't reroute`() = runTest {
        val routes = Rerouter()
        val twoStops = trip.add(Stop(fixAt(100.0, 25.0, 0).position), at = 0)
        session(kingSt(), flow { for (t in 0L..90L step 5) emit(fixAt(100.0, 25.0, t).copy(speedMps = 0.0)) }, routes = routes, trip = twoStops).run()
        assertTrue(routes.asked.isEmpty())
    }

    @Test
    fun `a reroute on the move says which way the car is going`() = runTest {
        val routes = Rerouter()
        val fixes = flowOf(fixAt(50.0, 0.0, 0), fixAt(110.0, 80.0, 5), fixAt(110.0, 160.0, 12)).map { it.copy(bearingDegrees = 10.0) }
        session(kingSt(), fixes, routes = routes).run()
        assertEquals(10.0, routes.asked.single().second!!, 0.0)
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
