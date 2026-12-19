package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDateTime

class OfflineRoutingTest {
    private val melbourne = OfflineRouteArea("melbourne", Bbox(144.50, -38.20, 145.50, -37.50), "/m/routes.tar", builtAt = 100)
    private val geelong = OfflineRouteArea("geelong", Bbox(144.20, -38.30, 144.60, -38.00), "/g/routes.tar", builtAt = 200)
    private val flinders = LatLng(-37.8176, 144.9669)
    private val westMelbourne = LatLng(-37.8076, 144.9568)
    private val geelongCbd = LatLng(-38.1499, 144.3617)
    private val sydney = LatLng(-33.8688, 151.2093)
    private val departure = LocalDateTime.of(2026, 12, 21, 8, 0)

    private fun sample(name: String) = javaClass.classLoader!!.getResource("routing/$name")!!.readText()

    // --- which router: every point inside one route area ---

    @Test
    fun `a trip wholly inside a route area routes on the phone`() {
        assertEquals(melbourne, OfflineRouteChoice.areaFor(listOf(melbourne, geelong), listOf(flinders, westMelbourne)))
    }

    @Test
    fun `one stop outside every route area means online`() {
        assertNull(OfflineRouteChoice.areaFor(listOf(melbourne, geelong), listOf(flinders, sydney)))
        assertNull(OfflineRouteChoice.areaFor(emptyList(), listOf(flinders)))
        assertNull(OfflineRouteChoice.areaFor(listOf(melbourne), emptyList()))
    }

    @Test
    fun `a trip across two route areas that don't hold it all goes online`() {
        // Flinders St is only in Melbourne's area and Geelong's centre only in Geelong's.
        assertNull(OfflineRouteChoice.areaFor(listOf(melbourne, geelong), listOf(flinders, geelongCbd)))
    }

    @Test
    fun `where route areas overlap the newest build answers`() {
        val overlap = LatLng(-38.10, 144.55)
        assertEquals(geelong, OfflineRouteChoice.areaFor(listOf(melbourne, geelong), listOf(overlap)))
        assertEquals(melbourne, OfflineRouteChoice.areaFor(listOf(melbourne, geelong.copy(builtAt = 1)), listOf(overlap)))
    }

    // --- the offline-first provider ---

    private class Recording(private val answer: () -> List<Route>) : RouteProvider {
        val calls = mutableListOf<LatLng>()
        override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
            calls += start
            return answer()
        }
    }

    private suspend fun fakeRoute(): Route = FakeRouteProvider().routes(flinders, Trip(listOf(Stop(westMelbourne))), departure).first()

    @Test
    fun `inside a route area the phone answers and the route is marked offline`() = runTest {
        val route = fakeRoute()
        val phone = Recording { listOf(route) }
        val online = Recording { fail("online asked"); emptyList() }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { phone }, online)
        val routes = provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure)
        assertEquals(1, phone.calls.size)
        assertTrue(provider.isOffline(routes.single()))
    }

    @Test
    fun `outside every route area online answers and the route isn't marked offline`() = runTest {
        val route = fakeRoute()
        val online = Recording { listOf(route) }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { fail("phone asked"); null }, online)
        val routes = provider.routes(flinders, Trip(listOf(Stop(sydney))), departure)
        assertEquals(1, online.calls.size)
        assertFalse(provider.isOffline(routes.single()))
    }

    @Test
    fun `the start counts as a point of the trip`() = runTest {
        val online = Recording { emptyList() }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { fail("phone asked"); null }, online)
        provider.routes(sydney, Trip(listOf(Stop(flinders))), departure)
        assertEquals(1, online.calls.size)
    }

    @Test
    fun `when the phone finds no path online is asked`() = runTest {
        val route = fakeRoute()
        val phone = Recording { throw RoutingException("No route found between these places") }
        val online = Recording { listOf(route) }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { phone }, online)
        val routes = provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure)
        assertSame(route, routes.single())
        assertFalse(provider.isOffline(route))
    }

    @Test
    fun `when both fail the phone's own reason is the one shown`() = runTest {
        val phone = Recording { throw RoutingException("No route found between these places") }
        val online = Recording { throw RoutingException(RoutingFailure.NO_SIGNAL) }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { phone }, online)
        val e = runCatching { provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure) }.exceptionOrNull()
        assertEquals("No route found between these places", e?.message)
    }

    @Test
    fun `a phone that can't route offline uses online`() = runTest {
        val online = Recording { emptyList() }
        val provider = OfflineFirstRouteProvider({ listOf(melbourne) }, { null }, online)
        provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure)
        assertEquals(1, online.calls.size)
    }

    // --- the phone's own router speaks the online JSON ---

    @Test
    fun `the offline router sends the online request, date_time included, to the native route call`() = runTest {
        val sent = mutableListOf<Pair<String, String>>()
        val provider = ValhallaOfflineRouteProvider { action, body ->
            sent += action to body
            sample("valhalla-melbourne-cbd-date-time.json")
        }
        val routes = provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure, choices = false)
        assertEquals(1, routes.size)
        assertEquals("route", sent.single().first)
        val body = Json.parseToJsonElement(sent.single().second).jsonObject
        assertNotNull(body["date_time"])
    }

    @Test
    fun `a native error answer reads as no route`() = runTest {
        val provider = ValhallaOfflineRouteProvider { _, _ -> """{"error_code":442,"error":"No path could be found for input","status_code":400}""" }
        val e = runCatching { provider.routes(flinders, Trip(listOf(Stop(westMelbourne))), departure, choices = false) }.exceptionOrNull()
        assertEquals("No route found between these places", e?.message)
    }

    // --- speed limits ---

    @Test
    fun `speed limits come from the phone inside a route area, else online`() = runTest {
        val route = ValhallaOfflineRouteProvider { _, _ -> sample("valhalla-melbourne-cbd-date-time.json") }
            .routes(flinders, Trip(listOf(Stop(westMelbourne))), departure, choices = false).first()
        var phoneAsked = 0
        var onlineAsked = 0
        val phone = ValhallaSpeedLimits(limiter = RateLimiter(intervalMillis = 0), post = { _, _ ->
            phoneAsked++
            sample("valhalla-melbourne-cbd-trace-attributes.json")
        })
        val online = object : SpeedLimitProvider {
            override suspend fun limits(route: Route, mode: TravelMode): RouteSpeedLimits {
                onlineAsked++
                return RouteSpeedLimits.NONE
            }
        }
        val limits = OfflineFirstSpeedLimits({ listOf(melbourne) }, { phone }, online).limits(route, TravelMode.DRIVING)
        assertEquals(40, limits.limitAt(10.0))
        assertEquals(1 to 0, phoneAsked to onlineAsked)

        OfflineFirstSpeedLimits({ emptyList() }, { phone }, online).limits(route, TravelMode.DRIVING)
        assertEquals(1 to 1, phoneAsked to onlineAsked)

        // The phone has nothing (an error answer): online is asked.
        val empty = ValhallaSpeedLimits(limiter = RateLimiter(intervalMillis = 0), post = { _, _ -> """{"error_code":443,"error":"x"}""" })
        OfflineFirstSpeedLimits({ listOf(melbourne) }, { empty }, online).limits(route, TravelMode.DRIVING)
        assertEquals(2, onlineAsked)
    }
}
