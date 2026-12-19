package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/** Speed limits along a route from one `/trace_attributes` call, tested against a saved FOSSGIS answer. */
class SpeedLimitsTest {
    private fun sample(name: String) =
        requireNotNull(javaClass.classLoader!!.getResource("routing/$name")) { "missing sample $name" }.readText()

    /** The saved Melbourne CBD route (Flinders St → Queen St → … → String Bean Alley), 2.649 km. */
    private val route = ValhallaJson.routes(sample("valhalla-melbourne-cbd-date-time.json")).first()

    @Test
    fun `the request walks the route's own shape and asks only for length, limit and names`() {
        val request = TraceAttributesJson.request(route, TravelMode.DRIVING)
        val saved = Json.parseToJsonElement(sample("valhalla-melbourne-cbd-trace-attributes.request.json")).jsonObject
        assertEquals("edge_walk", request["shape_match"]!!.jsonPrimitive.content)
        assertEquals("auto", request["costing"]!!.jsonPrimitive.content)
        assertEquals(
            setOf("edge.length", "edge.speed_limit", "edge.names"),
            request["filters"]!!.jsonObject["attributes"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
        )
        // The encoded shape is the one Valhalla sent, so the sample answer belongs to this request.
        assertEquals(saved["encoded_polyline"]!!.jsonPrimitive.content, request["encoded_polyline"]!!.jsonPrimitive.content)
    }

    @Test
    fun `polyline6 encoding round-trips`() {
        val points = listOf(LatLng(-37.8176, 144.9669), LatLng(-37.807601, 144.956812), LatLng(38.5, -120.2))
        assertEquals(points, Polyline6.decode(Polyline6.encode(points)))
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", Polyline6.encode(listOf(LatLng(38.5, -120.2), LatLng(40.7, -120.95), LatLng(43.252, -126.453)), precision = 5))
    }

    @Test
    fun `the answer gives the limit along the route, and unknown where the map has none`() = runTest {
        val provider = ValhallaSpeedLimits(
            limiter = RateLimiter(now = { 0L }, wait = {}),
            post = { url, _ ->
                assertEquals("https://valhalla1.openstreetmap.de/trace_attributes", url)
                sample("valhalla-melbourne-cbd-trace-attributes.json")
            },
        )
        val limits = provider.limits(route, TravelMode.DRIVING)
        assertEquals(40, limits.limitAt(10.0)) // Flinders Street
        assertNull(limits.limitAt(route.distanceMetres - 5.0)) // String Bean Alley has no maxspeed
        assertEquals(listOf(40, 50, 60), limits.stretches.mapNotNull { it.limitKmh }.distinct().sorted())
    }

    @Test
    fun `no signal means no limits, not an error`() = runTest {
        val provider = ValhallaSpeedLimits(
            limiter = RateLimiter(now = { 0L }, wait = {}),
            post = { _, _ -> throw RoutingException(RoutingFailure.NO_SIGNAL) },
        )
        assertNull(provider.limits(route, TravelMode.DRIVING).limitAt(10.0))
    }

    @Test
    fun `speed limits wait their turn behind the route request`() = runTest {
        var clock = 0L
        val waits = mutableListOf<Long>()
        val limiter = RateLimiter(now = { clock }, wait = { waits += it; clock += it })
        val routes = ValhallaOnlineRouteProvider(limiter = limiter, post = { _, _ -> sample("valhalla-melbourne-cbd-date-time.json") })
        val limits = ValhallaSpeedLimits(limiter = limiter, post = { _, _ -> sample("valhalla-melbourne-cbd-trace-attributes.json") })
        val trip = Trip(listOf(Stop(LatLng(-37.8076, 144.9568))))
        val r = routes.routes(LatLng(-37.8176, 144.9669), trip, LocalDateTime.of(2026, 12, 21, 8, 0), choices = false).first()
        clock += 200
        limits.limits(r, TravelMode.DRIVING)
        assertEquals(listOf(800L), waits)
    }

    @Test
    fun `an error answer or garbage gives no edges`() {
        assertEquals(emptyList<Any>(), TraceAttributesJson.edges("""{"error_code":443,"error":"No path"}"""))
        assertEquals(emptyList<Any>(), TraceAttributesJson.edges("not json"))
    }
}
