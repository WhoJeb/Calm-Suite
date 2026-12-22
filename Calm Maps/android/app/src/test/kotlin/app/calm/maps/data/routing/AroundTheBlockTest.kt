package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.CrossingTurns
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AroundTheBlockTest {
    private val start = LatLng(-37.80, 145.00)
    private val trip = Trip(listOf(Stop(LatLng(-37.79, 145.01))), avoid = setOf(Avoid.RIGHT_TURNS))
    private val departure = LocalDateTime.of(2026, 12, 21, 11, 0)

    /** North, then a turn of Valhalla [type] east at (-37.79, 145.00), in [seconds]. */
    private fun answer(type: Int, seconds: Int, lat: Double = -37.80, lng: Double = 145.0): String {
        val shape = encode(listOf(lat to lng, lat + 0.01 to lng, lat + 0.01 to lng + 0.01))
        return """{"trip":{"units":"kilometers","legs":[{"summary":{"length":2.0,"time":$seconds},"shape":"$shape","maneuvers":[
            {"type":1,"length":1.0,"begin_shape_index":0},{"type":$type,"length":1.0,"begin_shape_index":1},
            {"type":4,"length":0.0,"begin_shape_index":2}]}]}}"""
    }

    private fun provider(sent: MutableList<String>, vararg answers: String) = ValhallaOnlineRouteProvider(
        limiter = RateLimiter(intervalMillis = 0), quickDetours = 1,
        post = { _, body -> sent += body; answers[minOf(sent.size, answers.size) - 1] },
    )

    @Test
    fun `a right turn is swapped for the way around the block, asked for from the other side of the junction`() = runTest {
        val sent = mutableListOf<String>()
        val route = provider(sent, answer(10, 300), answer(15, 390)).routes(start, trip, departure, choices = false).single()
        assertEquals(390.0, route.durationSeconds, 0.0)
        val locations = Json.parseToJsonElement(sent[1]).jsonObject["locations"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("break", "through", "break"), locations.map { it["type"]!!.jsonPrimitive.content })
        assertEquals("facing east, the way the route goes", 90, locations[1]["heading"]!!.jsonPrimitive.int)
        assertTrue("west of the junction", locations[1]["lon"]!!.jsonPrimitive.content.toDouble() < 145.0)
    }

    @Test
    fun `not when it takes over two minutes more, or swaps it for a U-turn`() = runTest {
        for (other in listOf(answer(15, 430), answer(12, 301))) {
            assertEquals(300.0, provider(mutableListOf(), answer(10, 300), other).routes(start, trip, departure, choices = false).single().durationSeconds, 0.0)
        }
    }

    @Test
    fun `a U-turn is worth going further around for`() = runTest {
        assertEquals(500.0, provider(mutableListOf(), answer(12, 300), answer(15, 500)).routes(start, trip, departure, choices = false).single().durationSeconds, 0.0)
    }

    @Test
    fun `never over ten minutes more for the whole trip, however many turns it saves`() = runTest {
        // Six right turns, each worth two minutes: 595 s for them all is fine, 605 s isn't.
        fun six(seconds: Int) = answer(10, seconds).replace("{\"type\":4", "{\"type\":10,\"length\":0.0,\"begin_shape_index\":1},".repeat(5) + "{\"type\":4")
        for ((seconds, kept) in listOf(895 to 895.0, 905 to 300.0)) {
            val route = provider(mutableListOf(), six(300), answer(15, seconds)).routes(start, trip, departure, choices = false).single()
            assertEquals(kept, route.durationSeconds, 0.0)
        }
        val slow = ValhallaJson.routes(six(300)) + ValhallaJson.routes(answer(15, 905))
        assertEquals("nor picked among the choices", 0, preferredRoute(slow, trip.avoid))
    }

    @Test
    fun `nothing extra is asked with the option off, or for a right turn where traffic keeps right`() = runTest {
        val sent = mutableListOf<String>()
        provider(sent, answer(10, 300)).routes(start, trip.copy(avoid = emptySet()), departure, choices = false)
        assertEquals(1, sent.size)
        sent.clear()
        provider(sent, answer(10, 300, lat = 32.78, lng = -96.8)).routes(start, trip, departure, choices = false)
        assertEquals(1, sent.size)
    }

    @Test
    fun `no way around leaves the route as it was`() = runTest {
        val p = provider(mutableListOf(), answer(10, 300), """{"error_code":171,"error":"No suitable edges near location"}""")
        assertEquals(300.0, p.routes(start, trip, departure, choices = false).single().durationSeconds, 0.0)
    }

    @Test
    fun `the choices keep the fastest, and the one with fewer right turns is picked`() = runTest {
        val routes = provider(mutableListOf(), answer(10, 300), answer(15, 390)).routes(start, trip, departure)
        assertEquals(listOf(300.0, 390.0), routes.map { it.durationSeconds })
        assertEquals(1, preferredRoute(routes, trip.avoid))
        assertEquals(0, preferredRoute(routes, emptySet()))
        assertEquals(listOf(0, 1), routeChoices(routes, departure).map { it.fewerRightTurns })
        assertEquals(listOf(1, 0), routes.map(CrossingTurns::rightTurns))
    }

    @Test
    fun `a reroute sends the car's heading, and none when it isn't known`() = runTest {
        val sent = mutableListOf<String>()
        val p = provider(sent, answer(15, 300))
        p.reroute(start, trip, departure, heading = 359.8)
        p.reroute(start, trip, departure, heading = null)
        val first = sent.map { Json.parseToJsonElement(it).jsonObject["locations"]!!.jsonArray.first().jsonObject["heading"] }
        assertEquals(0, first[0]!!.jsonPrimitive.int)
        assertNull(first[1])
    }

    private fun encode(points: List<Pair<Double, Double>>): String = buildString {
        var last = 0L to 0L
        for ((lat, lng) in points) {
            val now = Math.round(lat * 1e6) to Math.round(lng * 1e6)
            for (d in listOf(now.first - last.first, now.second - last.second)) {
                var v = if (d < 0) (d shl 1).inv() else d shl 1
                while (v >= 0x20) { append(((0x20L or (v and 0x1f)) + 63).toInt().toChar()); v = v shr 5 }
                append((v + 63).toInt().toChar())
            }
            last = now
        }
    }.replace("\\", "\\\\")
}
