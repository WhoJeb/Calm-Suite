package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.guidance.ThenCardRule
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RouteProvidersTest {
    private val departure = LocalDateTime.of(2026, 12, 21, 9, 41)
    private val trip = Trip(listOf(Stop(FakeRouteProvider.DESTINATION)))

    // --- route choices (mockup 05's rows) ---

    @Test
    fun `the fake routes read like mockup 05`() = runTest {
        val choices = routeChoices(FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure), departure)
        assertEquals(listOf(4, 5, 7), choices.map { it.minutes })
        assertEquals(listOf(0, 1, 3), choices.map { it.extraMinutes })
        assertEquals(listOf("1.2 km", "1.4 km", "1.9 km"), choices.map { it.distance })
        assertEquals(listOf("King St", "Enmore Rd", "Wilson St"), choices.map { it.via })
        assertEquals(listOf("9:45", "9:46", "9:48"), choices.map { "${it.arrival.hour}:${it.arrival.minute}" })
        assertEquals(listOf(true, false, false), choices.map { it.fastest })
        assertEquals(listOf(false, false, true), choices.map { it.fewestTurns })
    }

    @Test
    fun `the fake walking and cycling times match the mode chips`() = runTest {
        val p = FakeRouteProvider()
        assertEquals(15, wholeMinutes(p.routes(FakeRouteProvider.ORIGIN, trip.copy(mode = TravelMode.WALKING), departure).single().durationSeconds))
        assertEquals(5, wholeMinutes(p.routes(FakeRouteProvider.ORIGIN, trip.copy(mode = TravelMode.CYCLING), departure).single().durationSeconds))
        assertEquals(1, p.routes(FakeRouteProvider.ORIGIN, trip, departure, choices = false).size)
    }

    @Test
    fun `the fake fastest route drives into a Then card with an after-that line`() = runTest {
        val route = FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure).first()
        val ms = route.maneuvers
        // At the start: right onto King St in 300 m, nothing close behind it.
        val start = ThenCardRule.cards(ms, 1, 300.0, 14.4)
        assertEquals("King St", start.turn.maneuver.streetName)
        assertNull(start.then)
        // Approaching Church St: then right onto Simmons St (90 m), and then left onto Smith St (140 m).
        val church = ThenCardRule.cards(ms, 2, 200.0, 14.4)
        assertEquals(listOf("Simmons St", "Smith St"), church.then!!.turns.map { it.maneuver.streetName })
        assertEquals(listOf(90.0, 140.0), church.then!!.turns.map { Math.round(it.gapMetres).toDouble() })
        assertEquals("Marlowe & Finch", ms.last().stopName)
    }

    @Test
    fun `minutes format past an hour`() {
        assertEquals("4 min", formatMinutes(4))
        assertEquals("1 h", formatMinutes(60))
        assertEquals("2 h 5 min", formatMinutes(125))
    }

    // --- progress along a route (the demo drive) ---

    @Test
    fun `progress walks the shape and finds the next manoeuvre`() = runTest {
        val route = FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure).first()
        val progress = RouteProgress(route)
        assertEquals(1_200.0, progress.shapeLengthMetres, 2.0)
        assertEquals(route.geometry.first(), progress.pointAt(-5.0))
        assertEquals(route.geometry.last(), progress.pointAt(5_000.0))
        // Halfway down Enmore Rd, heading east.
        val mid = progress.pointAt(150.0)!!
        assertEquals(FakeRouteProvider.ORIGIN.lat, mid.lat, 1e-6)
        assertEquals(90.0, progress.bearingAt(150.0)!!, 0.5)
        // Down King St, heading south.
        assertEquals(180.0, progress.bearingAt(500.0)!!, 0.5)

        assertEquals(1, RouteProgress.nextManeuverIndex(route, 0.0))
        assertEquals(2, RouteProgress.nextManeuverIndex(route, 301.0))
        assertEquals(ManeuverType.ARRIVE, route.maneuvers[RouteProgress.nextManeuverIndex(route, 1_100.0)!!].type)
        assertNull(RouteProgress.nextManeuverIndex(route, 1_300.0))
    }

    // --- the online provider, with a canned HTTP answer ---

    private fun sample(name: String) = javaClass.classLoader!!.getResource("routing/$name")!!.readText()

    @Test
    fun `online choices come from variant requests when alternates don't come back with a time`() = runTest {
        val sent = mutableListOf<String>()
        val provider = ValhallaOnlineRouteProvider(
            limiter = RateLimiter(now = { 0L }, wait = {}),
            post = { url, body ->
                assertEquals("https://valhalla1.openstreetmap.de/route", url)
                sent += body
                // First the timed request, then the no-motorways variant (same route), then no tolls (a different one).
                if (sent.size < 3) sample("valhalla-melbourne-cbd-date-time.json") else sample("valhalla-melbourne-cbd-no-time-alternates.json")
            },
        )
        val routes = provider.routes(LatLng(-37.8176, 144.9669), trip, departure)
        assertEquals(3, sent.size)
        val bodies = sent.map { Json.parseToJsonElement(it).jsonObject }
        assertTrue(bodies.all { it["date_time"] != null })
        assertEquals(0, bodies[1]["costing_options"]!!.jsonObject["auto"]!!.jsonObject["use_highways"]!!.jsonPrimitive.int)
        assertEquals(0, bodies[2]["costing_options"]!!.jsonObject["auto"]!!.jsonObject["use_tolls"]!!.jsonPrimitive.int)
        // The duplicate variant is dropped; the rest are sorted fastest first.
        assertEquals(listOf(449.622, 466.417), routes.map { it.durationSeconds })
    }

    @Test
    fun `an avoid already chosen isn't asked again, and multi-stop trips get one route`() = runTest {
        var count = 0
        val provider = ValhallaOnlineRouteProvider(
            limiter = RateLimiter(now = { 0L }, wait = {}),
            post = { _, _ -> count++; sample("valhalla-melbourne-cbd-date-time.json") },
        )
        provider.routes(LatLng(-37.8176, 144.9669), trip.copy(avoid = setOf(Avoid.MOTORWAYS)), departure)
        assertEquals(2, count) // the main request and the no-tolls variant
        count = 0
        val two = trip.add(Stop(LatLng(-37.81, 144.96)), at = 0)
        assertEquals(1, provider.routes(LatLng(-37.8176, 144.9669), two, departure).size)
        assertEquals(1, count)
    }

    @Test
    fun `the rate limiter spaces requests a second apart`() = runTest {
        var clock = 10_000L
        val waits = mutableListOf<Long>()
        val limiter = RateLimiter(now = { clock }, wait = { waits += it; clock += it })
        limiter.throttle { }
        clock += 300
        limiter.throttle { }
        clock += 1_500
        limiter.throttle { }
        assertEquals(listOf(700L), waits)
    }

    @Test
    fun `the chosen route is handed over only for its own trip`() = runTest {
        val route = FakeRouteProvider().routes(FakeRouteProvider.ORIGIN, trip, departure).first()
        ChosenRoute.set(trip, route)
        assertNotNull(ChosenRoute.forTrip(trip))
        assertNull(ChosenRoute.forTrip(trip.reverse().copy(mode = TravelMode.WALKING)))
        assertFalse(ChosenRoute.forTrip(trip) !== route)
    }
}
