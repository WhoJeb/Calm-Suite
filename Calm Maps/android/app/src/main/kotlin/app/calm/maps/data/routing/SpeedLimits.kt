package app.calm.maps.data.routing

import app.calm.maps.core.trip.RoadEdge
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.TravelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Where a route's speed limits come from (ADR 0008 point 5): OpenStreetMap `maxspeed` along the route's roads. */
fun interface SpeedLimitProvider {
    /** The limits along [route]; [RouteSpeedLimits.NONE] when they can't be had (the ring then shows "?"). */
    suspend fun limits(route: Route, mode: TravelMode): RouteSpeedLimits
}

/**
 * One Valhalla `/trace_attributes` call on the route's own shape, after the route comes back: `edge_walk` matching
 * (the shape came from Valhalla, so it walks the same edges), asking only for each edge's length, limit and names.
 * It waits its turn in the shared [RateLimiter] like every other FOSSGIS request.
 *
 * A failure is not an error the user needs to see: the ring just shows "?".
 */
class ValhallaSpeedLimits(
    private val settings: RoutingSettings = RoutingSettings(),
    private val limiter: RateLimiter = RateLimiter.shared,
    private val post: suspend (url: String, body: String) -> String = ValhallaHttp::post,
) : SpeedLimitProvider {
    override suspend fun limits(route: Route, mode: TravelMode): RouteSpeedLimits {
        if (route.geometry.size < 2) return RouteSpeedLimits.NONE
        // The request carries the whole shape and the answer every edge: built and read off the main thread.
        val body = withContext(Dispatchers.Default) { TraceAttributesJson.request(route, mode).toString() }
        val answer = try {
            limiter.throttle { post(settings.valhallaBaseUrl.trimEnd('/') + "/trace_attributes", body) }
        } catch (e: RoutingException) {
            return RouteSpeedLimits.NONE
        }
        return withContext(Dispatchers.Default) { RouteSpeedLimits.fromEdges(TraceAttributesJson.edges(answer), route.distanceMetres) }
    }
}

/** Valhalla's `/trace_attributes` request and answer (https://valhalla.github.io/valhalla/api/map-matching/api-reference/). */
object TraceAttributesJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun request(route: Route, mode: TravelMode): JsonObject = buildJsonObject {
        put("encoded_polyline", Polyline6.encode(route.geometry))
        put("shape_format", "polyline6")
        put("costing", ValhallaJson.costing(mode))
        put("shape_match", "edge_walk")
        putJsonObject("filters") {
            putJsonArray("attributes") {
                add("edge.length")
                add("edge.speed_limit")
                add("edge.names")
            }
            put("action", "include")
        }
        put("units", "kilometers")
    }

    /**
     * The edges in an answer, in driving order. A missing limit, or Valhalla's "unlimited" (255, or a word), is unknown:
     * the ring never shows a number the map doesn't have. An error answer or garbage gives no edges.
     */
    fun edges(body: String): List<RoadEdge> {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (e: IllegalArgumentException) {
            return emptyList()
        }
        if (root.containsKey("error_code")) return emptyList()
        val toMetres = if ((root["units"] as? JsonPrimitive)?.contentOrNull == "miles") 1_609.344 else 1_000.0
        return (root["edges"] as? JsonArray).orEmpty().mapNotNull { element ->
            val edge = element as? JsonObject ?: return@mapNotNull null
            val length = (edge["length"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val limit = (edge["speed_limit"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1 until UNLIMITED }
            val name = (edge["names"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.firstOrNull { !it.matches(ROUTE_NUMBER) }
            RoadEdge(length * toMetres, limit, name)
        }
    }

    /** Valhalla's code for a road with no limit (German Autobahn); not a number to show. */
    private const val UNLIMITED = 255
    private val ROUTE_NUMBER = Regex("""^[A-Z]{0,2}\d+[A-Z]?$""")
}
