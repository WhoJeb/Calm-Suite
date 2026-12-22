package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.StreetTypes
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.Leg
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.ViaPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDateTime
import kotlin.math.roundToInt
import java.time.format.DateTimeFormatter

/**
 * Valhalla's `/route` request and its native (not OSRM) JSON answer, as pure functions so they're tested against a
 * saved real response (`app/src/test/resources/routing/`). Reference: the Valhalla route API
 * (https://valhalla.github.io/valhalla/api/route/api-reference/).
 */
object ValhallaJson {
    private val dateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The request body: every stop a `break` (each ends a leg, ADR 0007 decision 3), `date_time` type 1 with the
     * departure in the first stop's local time (decision 4), avoid options as `use_*` = 0 (decision 10), metric units.
     * [heading] is which way the car is moving, so the route carries on that way where it can. [vias] are points to pass
     * through on the way (by leg, in driving order): `through`, so they end no leg and allow no U-turn.
     * [alternates] asks for up to that many extra routes; Valhalla ignores it for multi-stop trips.
     */
    fun request(
        start: LatLng,
        trip: Trip,
        departure: LocalDateTime,
        alternates: Int = 0,
        avoid: Set<Avoid> = trip.avoid,
        heading: Double? = null,
        vias: List<Pair<Int, ViaPoint>> = emptyList(),
    ): JsonObject = buildJsonObject {
        putJsonArray("locations") {
            (listOf(start) + trip.stops.map { it.position }).forEachIndexed { i, point ->
                add(buildJsonObject {
                    put("lat", point.lat)
                    put("lon", point.lng)
                    put("type", "break")
                    if (i == 0 && heading != null) {
                        put("heading", heading.roundToInt() % 360)
                        put("heading_tolerance", HEADING_TOLERANCE)
                    }
                })
                for ((_, via) in vias.filter { it.first == i }) {
                    add(buildJsonObject {
                        put("lat", via.point.lat)
                        put("lon", via.point.lng)
                        put("type", "through")
                        put("heading", via.heading)
                        put("heading_tolerance", VIA_HEADING_TOLERANCE)
                        // Only the road itself will do: with none here (a T-junction) there's no way around.
                        put("search_cutoff", VIA_REACH_METRES)
                    })
                }
            }
        }
        val costing = costing(trip.mode)
        put("costing", costing)
        putJsonObject("costing_options") {
            putJsonObject(costing) {
                if (trip.mode == TravelMode.DRIVING) {
                    put("use_tolls", if (Avoid.TOLLS in avoid) 0 else 1)
                    put("use_highways", if (Avoid.MOTORWAYS in avoid) 0 else 1)
                }
                put("use_ferry", if (Avoid.FERRIES in avoid) 0 else 1)
            }
        }
        putJsonObject("date_time") {
            put("type", 1)
            put("value", departure.format(dateTime))
        }
        if (alternates > 0 && trip.stops.size == 1) put("alternates", alternates)
        put("units", "kilometers")
        put("language", "en-GB")
        // Manoeuvres only: Calm Maps words its own instructions (ADR 0007 decision 6).
        put("directions_type", "maneuvers")
    }

    private const val HEADING_TOLERANCE = 60
    private const val VIA_HEADING_TOLERANCE = 40
    private const val VIA_REACH_METRES = 20

    fun costing(mode: TravelMode): String = when (mode) {
        TravelMode.DRIVING -> "auto"
        TravelMode.WALKING -> "pedestrian"
        TravelMode.CYCLING -> "bicycle"
    }

    /**
     * The routes in a `/route` answer: the main trip first, then any `alternates`. [stopNames] names each leg's
     * arrival (leg `i` arrives at stop `i`), for "Arrive at Mum's".
     *
     * @throws RoutingException for a Valhalla error answer or one with no trip.
     */
    fun routes(body: String, stopNames: List<String?> = emptyList()): List<Route> {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (e: IllegalArgumentException) {
            throw RoutingException("The router sent something that isn't a route", e)
        }
        root["error_code"]?.let { code ->
            val message = root.string("error") ?: "error"
            throw RoutingException(
                if (code.jsonPrimitive.intOrNull in NO_ROUTE_CODES) "No route found between these places" else "The router said: $message",
            )
        }
        val main = root["trip"]?.jsonObject ?: throw RoutingException("The router sent no route")
        val alternates = root["alternates"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["trip"]?.jsonObject }
        return (listOf(main) + alternates).map { trip(it, stopNames) }
    }

    private fun trip(trip: JsonObject, stopNames: List<String?>): Route {
        val toMetres = if (trip.string("units") == "miles") METRES_PER_MILE else 1_000.0
        var along = 0.0
        val legs = trip.array("legs").mapIndexed { legIndex, legElement ->
            val leg = legElement.jsonObject
            val shape = Polyline6.decode(leg.string("shape").orEmpty())
            val maneuvers = leg.array("maneuvers").map { element ->
                val m = element.jsonObject
                val metres = (m.double("length") ?: 0.0) * toMetres
                val (type, modifier) = maneuverType(m.int("type") ?: 0)
                val at = shape.getOrNull(m.int("begin_shape_index") ?: 0) ?: shape.firstOrNull() ?: LatLng(0.0, 0.0)
                Maneuver(
                    type = type,
                    modifier = modifier,
                    streetName = streetName(m),
                    distanceToNextMetres = metres,
                    distanceAlongRouteMetres = along,
                    location = at,
                    lanes = lanes(m),
                    exitNumber = exitNumber(m, type),
                    stopName = if (type == ManeuverType.ARRIVE) stopNames.getOrNull(legIndex) else null,
                ).also { along += metres }
            }
            val summary = leg["summary"]?.jsonObject
            Leg(
                maneuvers = maneuvers,
                distanceMetres = (summary?.double("length") ?: 0.0) * toMetres,
                durationSeconds = summary?.double("time") ?: 0.0,
                geometry = shape,
            )
        }
        // The whole shape: each leg's, without repeating the point where one leg ends and the next starts.
        val geometry = legs.fold(emptyList<LatLng>()) { all, leg ->
            if (all.isNotEmpty() && leg.geometry.firstOrNull() == all.last()) all + leg.geometry.drop(1) else all + leg.geometry
        }
        return Route(legs, geometry)
    }

    /**
     * Valhalla's native manoeuvre types (`valhalla/odin/maneuver.h` `Type`) as `:core` types. Depart and arrive carry
     * no direction, as `:core` expects.
     */
    fun maneuverType(type: Int): Pair<ManeuverType, ManeuverModifier?> = when (type) {
        1, 2, 3 -> ManeuverType.DEPART to null
        4, 5, 6 -> ManeuverType.ARRIVE to null
        7 -> ManeuverType.NEW_NAME to null
        8 -> ManeuverType.CONTINUE to ManeuverModifier.STRAIGHT
        9 -> ManeuverType.TURN to ManeuverModifier.SLIGHT_RIGHT
        10 -> ManeuverType.TURN to ManeuverModifier.RIGHT
        11 -> ManeuverType.TURN to ManeuverModifier.SHARP_RIGHT
        12, 13 -> ManeuverType.TURN to ManeuverModifier.UTURN
        14 -> ManeuverType.TURN to ManeuverModifier.SHARP_LEFT
        15 -> ManeuverType.TURN to ManeuverModifier.LEFT
        16 -> ManeuverType.TURN to ManeuverModifier.SLIGHT_LEFT
        17 -> ManeuverType.ON_RAMP to ManeuverModifier.STRAIGHT
        18 -> ManeuverType.ON_RAMP to ManeuverModifier.RIGHT
        19 -> ManeuverType.ON_RAMP to ManeuverModifier.LEFT
        20 -> ManeuverType.OFF_RAMP to ManeuverModifier.RIGHT
        21 -> ManeuverType.OFF_RAMP to ManeuverModifier.LEFT
        22 -> ManeuverType.FORK to ManeuverModifier.STRAIGHT
        23 -> ManeuverType.FORK to ManeuverModifier.SLIGHT_RIGHT
        24 -> ManeuverType.FORK to ManeuverModifier.SLIGHT_LEFT
        25 -> ManeuverType.MERGE to null
        26 -> ManeuverType.ROUNDABOUT to null
        27 -> ManeuverType.EXIT_ROUNDABOUT to null
        28 -> ManeuverType.FERRY to null
        37 -> ManeuverType.MERGE to ManeuverModifier.SLIGHT_RIGHT
        38 -> ManeuverType.MERGE to ManeuverModifier.SLIGHT_LEFT
        // 29 ferry exit, transit, elevators, steps, buildings: carry on, not a turn.
        else -> ManeuverType.CONTINUE to null
    }

    /**
     * The street a manoeuvre puts you on, in display form ("King Street" → "King St"). Valhalla lists route numbers
     * among the names ("Flinders Street", "30"); a real name wins over a number.
     */
    fun streetName(maneuver: JsonObject): String? {
        val names = maneuver["street_names"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }
        val name = names.firstOrNull { !ROUTE_NUMBER.matches(it) } ?: names.firstOrNull() ?: return null
        return displayStreet(name)
    }

    /** "King Street" → "King St", "Smith Road" → "Smith Rd"; rarer types ("Alley", "View") stay as they are. */
    fun displayStreet(name: String): String {
        val words = name.split(' ')
        if (words.size < 2) return name
        val last = words.last()
        if (!StreetTypes.isCommon(last)) return name
        val short = StreetTypes.display(last) ?: return name
        return (words.dropLast(1) + short).joinToString(" ")
    }

    private fun exitNumber(m: JsonObject, type: ManeuverType): Int? = when (type) {
        ManeuverType.ROUNDABOUT -> m.int("roundabout_exit_count")
        ManeuverType.OFF_RAMP -> m["sign"]?.jsonObject?.get("exit_number_elements")?.jsonArray?.firstOrNull()
            ?.jsonObject?.string("text")?.toIntOrNull()
        else -> null
    }

    /**
     * Lanes, where Valhalla sends them (`lanes`: each with `directions`, `valid` and `active` bitmasks, as in its
     * `TurnLanes`). FOSSGIS's answers for the Melbourne sample had none, so this is written to the documented format and
     * tested with a made-up fragment, not a real answer.
     */
    fun lanes(m: JsonObject): List<Lane> = m["lanes"]?.jsonArray.orEmpty().map { element ->
        val lane = element.jsonObject
        val directions = directionsOf(lane.int("directions") ?: 0)
        val valid = directionsOf(lane.int("valid") ?: 0)
        val active = directionsOf(lane.int("active") ?: 0)
        Lane(directions = directions, valid = valid.isNotEmpty() || active.isNotEmpty(), active = active.firstOrNull())
    }

    private fun directionsOf(mask: Int): Set<ManeuverModifier> = LANE_BITS.filter { (bit, _) -> mask and bit != 0 }.map { it.second }.toSet()

    private val LANE_BITS = listOf(
        2 to ManeuverModifier.STRAIGHT,
        4 to ManeuverModifier.SHARP_LEFT,
        8 to ManeuverModifier.LEFT,
        16 to ManeuverModifier.SLIGHT_LEFT,
        32 to ManeuverModifier.SLIGHT_RIGHT,
        64 to ManeuverModifier.RIGHT,
        128 to ManeuverModifier.SHARP_RIGHT,
        256 to ManeuverModifier.UTURN,
    )

    /** Valhalla's "no path" family of errors (`442` no path, `443` no path for the costing, `171` no suitable edges). */
    private val NO_ROUTE_CODES = setOf(171, 442, 443)
    private val ROUTE_NUMBER = Regex("""^[A-Z]{0,2}\d+[A-Z]?$""")
    private const val METRES_PER_MILE = 1_609.344

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
}

/** Google's encoded polyline at six decimal places, as Valhalla sends and takes shapes. */
object Polyline6 {
    fun encode(points: List<LatLng>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = StringBuilder(points.size * 8)
        var lastLat = 0L
        var lastLng = 0L
        for (p in points) {
            val lat = Math.round(p.lat * factor)
            val lng = Math.round(p.lng * factor)
            encodeValue(lat - lastLat, out)
            encodeValue(lng - lastLng, out)
            lastLat = lat
            lastLng = lng
        }
        return out.toString()
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
            v = v shr 5
        }
        out.append((v.toInt() + 63).toChar())
    }

    fun decode(encoded: String, precision: Int = 6): List<LatLng> {
        val factor = Math.pow(10.0, precision.toDouble())
        val points = ArrayList<LatLng>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lng = 0L
        while (index < encoded.length) {
            var result = 0L
            var shift = 0
            var b: Int
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lat += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            if (index >= encoded.length) break // a truncated shape: drop the half point
            result = 0L
            shift = 0
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lng += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            LatLng.orNull(lat / factor, lng / factor)?.let(points::add)
        }
        return points
    }
}
