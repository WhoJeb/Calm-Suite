package app.calm.maps.core.driving

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * Fixed, red-light and point-to-point cameras as mapped on OpenStreetMap (© OpenStreetMap contributors, ODbL), from
 * the public Overpass API ([query], JSON). Used where a state's own list can't be read: South Australia's is behind a
 * bot check, and its camera fines data names fixed sites by road and suburb only (ADR 0008 amendment 2026-12-20).
 *
 * What it reads:
 * - every `highway=speed_camera` node: a fixed speed camera, unless a relation says more;
 * - `type=enforcement` relations with `enforcement` = `maxspeed` (a fixed camera), `traffic_signals` (red-light, or
 *   red-light and speed when the camera node is also a `highway=speed_camera`) or `average_speed` (a point-to-point
 *   zone, with a camera at each end). A relation's cameras are its members tagged `highway=speed_camera`, whatever
 *   their role, or else its `device` nodes; a relation with neither is left out.
 *
 * A relation's `from` towards its `to` (or its device) is the direction of travel it enforces, kept as
 * [Alert.travelBearing]. A node's own `direction` tag is not used: it says where the camera points, which may be
 * towards the traffic or away from it. `maxspeed` is the camera's limit.
 *
 * Duplicates: a camera node that is also a relation's device is one Alert, and a camera within [DUPLICATE_METRES] of
 * one already kept is dropped, unless both carry different refs (two cameras on one pole, one each way). Relation
 * cameras win, then those with a ref, then the older node.
 *
 * Each Alert's id is `<prefix>:n<OSM node id>`, stable while the node is. A body that isn't an Overpass JSON answer,
 * or one Overpass marks as a runtime error (a timeout answers 200 with whatever it found), throws
 * [CameraListFormatException], so the last good copy stays.
 */
object OsmCameraReader {
    /** The public Overpass API, as Driver mode uses it (`OverpassCircuits`). */
    const val OVERPASS_URL = "https://overpass-api.de/api/interpreter"

    /** Tried when [OVERPASS_URL] is busy or fails. */
    const val OVERPASS_FALLBACK_URL = "https://overpass.kumi.systems/api/interpreter"

    /** Two camera nodes closer than this, without different refs, are one camera mapped twice. */
    const val DUPLICATE_METRES = 12.0

    /** The label of a camera whose ref gives no site number. */
    const val NO_REF_LABEL = "Mapped on OpenStreetMap"

    private val KINDS = setOf("maxspeed", "traffic_signals", "average_speed")

    /** Overpass QL for one state's cameras, by its ISO 3166-2 code (`AU-SA`). About 100 KB of JSON for SA. */
    fun query(iso3166_2: String): String =
        """
        [out:json][timeout:90];
        area["ISO3166-2"="$iso3166_2"]->.state;
        node["highway"="speed_camera"](area.state)->.cams;
        rel["type"="enforcement"]["enforcement"~"^(${KINDS.joinToString("|")})$"](area.state)->.rels;
        node(r.rels)->.members;
        (.cams; .rels; .members;);
        out body qt;
        """.trimIndent()

    private class Node(val id: Long, val at: LatLng, val tags: Map<String, String>) {
        val isCamera get() = tags["highway"] == "speed_camera"
        val ref get() = tags["ref"]?.trim()?.ifEmpty { null }
    }

    private class Member(val role: String, val node: Node)

    private class Camera(val node: Node, val type: AlertType, val bearing: Double?, val limit: Int?, val inRelation: Boolean)

    fun read(bytes: ByteArray, fetchedAt: Instant, licence: Licence, source: AlertSource, idPrefix: String): List<Alert> {
        val listName = "OpenStreetMap cameras ($idPrefix)"
        val root = try {
            Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw CameraListFormatException("$listName: not an Overpass JSON answer")
        val remark = (root["remark"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if ("error" in remark.lowercase()) throw CameraListFormatException("$listName: Overpass said \"$remark\"")
        val elements = root["elements"] as? JsonArray ?: throw CameraListFormatException("$listName: no elements list")

        val nodes = LinkedHashMap<Long, Node>()
        val relations = mutableListOf<JsonObject>()
        for (element in elements) {
            val e = element as? JsonObject ?: throw CameraListFormatException("$listName: an element isn't an object")
            when (e.string("type")) {
                "node" -> {
                    val id = e.long("id") ?: continue
                    val lat = (e["lat"] as? JsonPrimitive)?.doubleOrNull ?: continue
                    val lon = (e["lon"] as? JsonPrimitive)?.doubleOrNull ?: continue
                    val at = LatLng.orNull(lat, lon) ?: continue
                    nodes[id] = Node(id, at, e.tags())
                }
                "relation" -> relations += e
            }
        }

        val cameras = LinkedHashMap<Long, Camera>()
        for (relation in relations.sortedBy { it.long("id") ?: Long.MAX_VALUE }) {
            val tags = relation.tags()
            val kind = tags["enforcement"]
            if (tags["type"] != "enforcement" || kind !in KINDS) continue
            val members = (relation["members"] as? JsonArray).orEmpty().mapNotNull { m ->
                val o = m as? JsonObject ?: return@mapNotNull null
                if (o.string("type") != "node") return@mapNotNull null
                val node = o.long("ref")?.let(nodes::get) ?: return@mapNotNull null
                Member(o.string("role").orEmpty(), node)
            }
            val devices = members.filter { it.role == "device" }.map { it.node }
            val ofRelation = members.map { it.node }.filter { it.isCamera }.distinctBy { it.id }.ifEmpty { devices }
            if (ofRelation.isEmpty()) continue

            val from = members.firstOrNull { it.role == "from" }?.node
            val towards = members.firstOrNull { it.role == "to" }?.node ?: devices.firstOrNull { it !== from }
            val bearing = if (from != null && towards != null && Geo.distanceMetres(from.at, towards.at) > 1.0) {
                Geo.bearingDegrees(from.at, towards.at)
            } else {
                null
            }
            for (node in ofRelation) {
                if (node.id in cameras) continue
                val type = when (kind) {
                    "average_speed" -> AlertType.POINT_TO_POINT_ZONE
                    "maxspeed" -> AlertType.FIXED
                    else -> if (node.isCamera) AlertType.RED_LIGHT_SPEED else AlertType.RED_LIGHT
                }
                val limit = limitKmh(node.tags["maxspeed"]) ?: limitKmh(tags["maxspeed"])
                cameras[node.id] = Camera(node, type, bearing, limit, inRelation = true)
            }
        }
        for (node in nodes.values) {
            if (node.isCamera && node.id !in cameras) {
                cameras[node.id] = Camera(node, AlertType.FIXED, null, limitKmh(node.tags["maxspeed"]), inRelation = false)
            }
        }

        val kept = mutableListOf<Camera>()
        val order = cameras.values.sortedWith(compareBy({ !it.inRelation }, { it.node.ref == null }, { it.node.id }))
        for (camera in order) {
            val duplicate = kept.any { k ->
                val bothRefs = k.node.ref != null && camera.node.ref != null && k.node.ref != camera.node.ref
                !bothRefs && Geo.distanceMetres(k.node.at, camera.node.at) <= DUPLICATE_METRES
            }
            if (!duplicate) kept += camera
        }

        return kept.sortedBy { it.node.id }.map { c ->
            Alert(
                id = "$idPrefix:n${c.node.id}",
                type = c.type,
                shape = AlertShape.Point(c.node.at),
                validity = Validity.ALWAYS,
                source = source,
                licence = licence,
                fetchedAt = fetchedAt,
                label = label(c.node.ref),
                limitKmh = c.limit,
                travelBearing = c.bearing,
            )
        }
    }

    /** "147 Safety Camera 50 Km/h" → "Safety camera 147"; "613. 615. 617 Safety…" → "Safety cameras 613, 615, 617". */
    private fun label(ref: String?): String {
        val numbers = ref?.let { Regex("""^\s*(\d+(?:\s*[,.]\s*\d+)*)""").find(it) }?.groupValues?.get(1)
            ?.split(',', '.')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: return NO_REF_LABEL
        return if (numbers.size == 1) "Safety camera ${numbers.single()}" else "Safety cameras ${numbers.joinToString(", ")}"
    }

    /** "60", "60 km/h" → 60; mph and anything else → null. */
    private fun limitKmh(maxspeed: String?): Int? =
        maxspeed?.trim()?.let { Regex("""^(\d{1,3})(\s*km/h)?$""", RegexOption.IGNORE_CASE).find(it) }?.groupValues?.get(1)?.toIntOrNull()

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.tags(): Map<String, String> =
        (this["tags"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty()
}
