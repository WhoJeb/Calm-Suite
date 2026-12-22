package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDateTime

/**
 * Against two real answers from FOSSGIS's Valhalla (fetched 2026-12-19) for a short Melbourne CBD drive, Flinders St
 * at Swanston St to Queen Victoria Market:
 * - `valhalla-melbourne-cbd-date-time.json`: with `date_time` (Monday 8 am) and `alternates: 2`. One route, no
 *   alternates came back.
 * - `valhalla-melbourne-cbd-no-time-alternates.json`: the same without `date_time`. Two alternates came back.
 * The requests sent are kept beside them (`*.request.json`).
 */
class ValhallaJsonTest {
    private fun sample(name: String): String =
        requireNotNull(javaClass.classLoader!!.getResource("routing/$name")) { "missing sample $name" }.readText()

    private val timed by lazy { ValhallaJson.routes(sample("valhalla-melbourne-cbd-date-time.json"), listOf("Queen Vic Market")) }
    private val untimed by lazy { ValhallaJson.routes(sample("valhalla-melbourne-cbd-no-time-alternates.json")) }

    @Test
    fun `a timed request gives one route and no alternates`() {
        assertEquals(1, timed.size)
        assertEquals(3, untimed.size)
    }

    @Test
    fun `distance and time come from the leg summary, in metres and seconds`() {
        val route = timed.single()
        assertEquals(1, route.legs.size)
        assertEquals(2_649.0, route.distanceMetres, 0.001)
        assertEquals(466.417, route.durationSeconds, 0.001)
        assertEquals(listOf(449.622, 466.417, 470.883), untimed.map { it.durationSeconds })
    }

    @Test
    fun `the shape decodes at full precision`() {
        val route = timed.single()
        assertEquals(131, route.geometry.size)
        assertEquals(LatLng(-37.817694, 144.966946), route.geometry.first())
        assertEquals(LatLng(-37.807809, 144.956762), route.geometry.last())
        assertEquals(route.legs.single().geometry, route.geometry)
    }

    @Test
    fun `manoeuvres map to core types with streets in display form`() {
        val ms = timed.single().maneuvers
        assertEquals(
            listOf(
                ManeuverType.DEPART, ManeuverType.TURN, ManeuverType.TURN, ManeuverType.TURN,
                ManeuverType.TURN, ManeuverType.TURN, ManeuverType.TURN, ManeuverType.ARRIVE,
            ),
            ms.map { it.type },
        )
        assertEquals(
            listOf(null, ManeuverModifier.RIGHT, ManeuverModifier.RIGHT, ManeuverModifier.LEFT, ManeuverModifier.LEFT, ManeuverModifier.LEFT, ManeuverModifier.LEFT, null),
            ms.map { it.modifier },
        )
        // Route numbers ("30", "32") lose to names; common types are shortened; "Alley" is left alone.
        assertEquals(
            listOf("Flinders St", "Queen St", "La Trobe St", "Elizabeth St", "Victoria St", "Peel St", "String Bean Alley", null),
            ms.map { it.streetName },
        )
    }

    @Test
    fun `manoeuvres carry distances, positions along the route and their spot on the shape`() {
        val route = timed.single()
        val ms = route.maneuvers
        assertEquals(420.0, ms[0].distanceToNextMetres, 0.001)
        assertEquals(0.0, ms[0].distanceAlongRouteMetres, 0.0)
        assertEquals(420.0, ms[1].distanceAlongRouteMetres, 0.001)
        assertEquals(420.0 + 949.0, ms[2].distanceAlongRouteMetres, 0.001)
        assertEquals(route.geometry[21], ms[1].location)
        assertEquals(route.geometry[75], ms[2].location)
        // The arrival sits at the end, by the router's own distances.
        assertEquals(ms.dropLast(1).sumOf { it.distanceToNextMetres }, ms.last().distanceAlongRouteMetres, 0.001)
        assertEquals(route.geometry.last(), ms.last().location)
    }

    @Test
    fun `the arrival is named after its stop`() {
        assertEquals("Queen Vic Market", timed.single().maneuvers.last().stopName)
        assertNull(untimed.first().maneuvers.last().stopName)
    }

    @Test
    fun `a roundabout gets its exit count`() {
        val ms = untimed.first().maneuvers
        assertTrue(ms.any { it.type == ManeuverType.ROUNDABOUT })
        assertTrue(ms.any { it.type == ManeuverType.EXIT_ROUNDABOUT })
    }

    @Test
    fun `alternates keep their own shapes and manoeuvres`() {
        val (main, alt1, alt2) = untimed
        assertEquals("Kings Way", main.maneuvers[1].streetName)
        assertEquals("Queen St", alt1.maneuvers[1].streetName)
        assertEquals(183, main.geometry.size)
        assertEquals(144, alt2.geometry.size)
    }

    @Test
    fun `an error answer becomes a routing exception`() {
        val body = """{"error_code":442,"error":"No path could be found for input","status_code":400,"status":"Bad Request"}"""
        try {
            ValhallaJson.routes(body)
            fail("expected a RoutingException")
        } catch (e: RoutingException) {
            assertEquals("No route found between these places", e.message)
        }
    }

    @Test
    fun `garbage becomes a routing exception`() {
        try {
            ValhallaJson.routes("<html>busy</html>")
            fail("expected a RoutingException")
        } catch (e: RoutingException) {
            assertTrue(e.message!!.isNotEmpty())
        }
    }

    @Test
    fun `lanes read Valhalla's bitmasks`() {
        val m = Json.parseToJsonElement(
            """{"lanes":[{"directions":8},{"directions":2},{"directions":2,"valid":2},{"directions":66,"valid":64,"active":64}]}""",
        ).jsonObject
        val lanes = ValhallaJson.lanes(m)
        assertEquals(4, lanes.size)
        assertEquals(setOf(ManeuverModifier.LEFT), lanes[0].directions)
        assertFalse(lanes[0].valid)
        assertTrue(lanes[2].valid)
        assertNull(lanes[2].active)
        assertEquals(setOf(ManeuverModifier.STRAIGHT, ManeuverModifier.RIGHT), lanes[3].directions)
        assertEquals(ManeuverModifier.RIGHT, lanes[3].active)
    }

    @Test
    fun `the request sends every stop as a break, the departure as date_time type 1, and avoid options`() {
        val stop = Stop(Place(point = LatLng(-37.8076, 144.9568), name = "Queen Vic Market", source = PlaceSource.OSM))
        val trip = Trip(listOf(stop), avoid = setOf(Avoid.MOTORWAYS))
        val request = ValhallaJson.request(LatLng(-37.8176, 144.9669), trip, LocalDateTime.of(2026, 12, 21, 8, 0), alternates = 2)

        val locations = request["locations"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, locations.size)
        assertTrue(locations.all { it["type"]!!.jsonPrimitive.content == "break" })
        assertEquals("-37.8176", locations[0]["lat"]!!.jsonPrimitive.content)
        assertEquals("144.9568", locations[1]["lon"]!!.jsonPrimitive.content)
        assertEquals("auto", request["costing"]!!.jsonPrimitive.content)
        val auto = request["costing_options"]!!.jsonObject["auto"]!!.jsonObject
        assertEquals(0, auto["use_highways"]!!.jsonPrimitive.int)
        assertEquals(1, auto["use_tolls"]!!.jsonPrimitive.int)
        val dateTime = request["date_time"]!!.jsonObject
        assertEquals(1, dateTime["type"]!!.jsonPrimitive.int)
        assertEquals("2026-12-21T08:00", dateTime["value"]!!.jsonPrimitive.content)
        assertEquals(2, request["alternates"]!!.jsonPrimitive.int)
    }

    @Test
    fun `multi-stop and walking requests ask for no alternates and the right costing`() {
        val a = Stop(LatLng(-37.81, 144.96))
        val b = Stop(LatLng(-37.80, 144.95))
        val request = ValhallaJson.request(LatLng(-37.82, 144.97), Trip(listOf(a, b), mode = TravelMode.WALKING), LocalDateTime.of(2026, 12, 21, 22, 5), alternates = 2)
        assertNull(request["alternates"])
        assertEquals("pedestrian", request["costing"]!!.jsonPrimitive.content)
        assertEquals(3, request["locations"]!!.jsonArray.size)
        assertEquals("2026-12-21T22:05", request["date_time"]!!.jsonObject["value"]!!.jsonPrimitive.content)
    }

    @Test
    fun `street names shorten only common types`() {
        assertEquals("King St", ValhallaJson.displayStreet("King Street"))
        assertEquals("St Kilda Rd", ValhallaJson.displayStreet("St Kilda Road"))
        assertEquals("Kings Way", ValhallaJson.displayStreet("Kings Way"))
        assertEquals("Broadway", ValhallaJson.displayStreet("Broadway"))
    }

    @Test
    fun `polyline6 decodes a known shape and survives a truncated one`() {
        // Google's documented example, at precision 5.
        assertEquals(
            listOf(LatLng(38.5, -120.2), LatLng(40.7, -120.95), LatLng(43.252, -126.453)),
            Polyline6.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5),
        )
        assertEquals(listOf(LatLng(38.5, -120.2)), Polyline6.decode("_p~iF~ps|U_ulL", precision = 5))
        assertEquals(emptyList<LatLng>(), Polyline6.decode(""))
    }
}
