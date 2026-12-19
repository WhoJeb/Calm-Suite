package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Circuits from OpenStreetMap, as Overpass returns them (`out tags geom`): motor-sport raceway and track ways joined
 * end to end into courses (ADR 0009 decision 5). Pure, so it is tested on Sandown's real ways.
 */
object OverpassCourses {
    /** Shorter than this is a scrap (a link, a grid box), not a course. */
    const val MIN_LENGTH_METRES = 200.0

    /** The Overpass QL for raceways and motor-sport tracks within [radiusMetres] of a point. */
    fun query(lat: Double, lng: Double, radiusMetres: Int = 50_000): String {
        val around = "around:$radiusMetres,${"%.2f".format(java.util.Locale.ROOT, lat)},${"%.2f".format(java.util.Locale.ROOT, lng)}"
        return "[out:json][timeout:25];(" +
            "way[\"highway\"=\"raceway\"]($around);" +
            "way[\"leisure\"=\"track\"][\"sport\"~\"motor|karting|motocross\"]($around);" +
            ");out tags geom;"
    }

    private val json = Json { ignoreUnknownKeys = true }

    private class Way(val id: Long, val name: String?, val sport: String?, val oneway: Boolean, val points: List<LatLng>) {
        val start get() = key(points.first())
        val end get() = key(points.last())
    }

    /** The courses in an Overpass answer, longest first; empty for anything that isn't one. */
    fun parse(text: String): List<Course> {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val elements = (root["elements"] as? JsonArray) ?: return emptyList()
        val ways = elements.mapNotNull { (it as? JsonObject)?.let(::wayOf) }.filter(::wanted)
        val courses = mutableListOf<Course>()
        // Named ways join only with ways of the same name; unnamed ones with each other.
        for ((_, group) in ways.groupBy { it.name }) {
            val left = group.sortedBy { it.id }.toMutableList()
            while (left.isNotEmpty()) {
                val chain = chainFrom(left)
                courseOf(chain)?.let { courses += it }
            }
        }
        return courses.sortedByDescending { it.lengthMetres }
    }

    private fun wayOf(o: JsonObject): Way? {
        if (o["type"]?.jsonPrimitive?.contentOrNull != "way") return null
        val id = o["id"]?.jsonPrimitive?.longOrNull ?: return null
        val tags = (o["tags"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() } ?: emptyMap()
        val points = (o["geometry"] as? JsonArray)?.mapNotNull { g ->
            val p = g as? JsonObject ?: return@mapNotNull null
            val lat = p["lat"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val lon = p["lon"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            LatLng.orNull(lat, lon)
        } ?: return null
        if (points.size < 2) return null
        val highway = tags["highway"]
        val leisure = tags["leisure"]
        val sport = tags["sport"]
        if (highway != "raceway" && leisure != "track") return null
        if (highway != "raceway" && (sport == null || !MOTOR_SPORTS.any { sport.contains(it) })) return null
        if (tags["disused"] == "yes" || tags["abandoned"] == "yes" || tags["area"] == "yes") return null
        if (tags["raceway"] == "pit_lane" || tags["service"] == "pit_lane") return null
        val name = tags["name"]?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null && name.contains("pit", ignoreCase = true)) return null
        if (sport != null && OTHER_SPORTS.any { sport.split(';').map(String::trim).contains(it) }) return null
        return Way(id, name, sport, tags["oneway"] == "yes", points)
    }

    private fun wanted(way: Way) = way.points.size >= 2

    /**
     * Takes one chain of ways out of [left]: from a dead end if there is one (a point-to-point course), else from the
     * lowest way id, following each joined way on, turned round where it isn't oneway, the straightest at a fork.
     */
    private fun chainFrom(left: MutableList<Way>): Pair<List<LatLng>, Pair<Way, Boolean>> {
        val ends = left.flatMap { listOf(it.start, it.end) }.groupingBy { it }.eachCount()
        val first = left.firstOrNull { ends[it.start] == 1 }
            ?: left.firstOrNull { !it.oneway && ends[it.end] == 1 }?.let { w -> left.remove(w); return chainOn(left, w, reversed = true) }
            ?: left.first()
        left.remove(first)
        return chainOn(left, first, reversed = false)
    }

    private fun chainOn(left: MutableList<Way>, first: Way, reversed: Boolean): Pair<List<LatLng>, Pair<Way, Boolean>> {
        val points = (if (reversed) first.points.reversed() else first.points).toMutableList()
        val startKey = key(points.first())
        while (key(points.last()) != startKey || points.size < 3) {
            val endKey = key(points.last())
            val heading = Geo.bearingDegrees(points[points.size - 2], points.last())
            val options = left.mapNotNull { w ->
                when {
                    w.start == endKey -> w to w.points
                    !w.oneway && w.end == endKey -> w to w.points.reversed()
                    else -> null
                }
            }
            val (next, nextPoints) = options.minByOrNull { (_, pts) -> turn(heading, Geo.bearingDegrees(pts[0], pts[1])) } ?: break
            left.remove(next)
            points += nextPoints.drop(1)
        }
        return points to (first to reversed)
    }

    private fun courseOf(chain: Pair<List<LatLng>, Pair<Way, Boolean>>): Course? {
        val (raw, firstWay) = chain
        val closed = raw.size >= 4 && key(raw.first()) == key(raw.last())
        val points = if (closed) raw.dropLast(1) else raw
        val way = firstWay.first
        val course = Course(
            id = "osm-${way.id}",
            name = way.name ?: plainName(way.sport),
            points = points,
            closed = closed,
            source = CourseSource.OSM,
        )
        return course.takeIf { it.points.size >= 2 && it.lengthMetres >= MIN_LENGTH_METRES }
    }

    private fun plainName(sport: String?) = when {
        sport == null -> "Raceway"
        sport.contains("karting") -> "Karting track"
        sport.contains("motocross") -> "Motocross track"
        else -> "Raceway"
    }

    private fun turn(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** Ways join where their end points are the same node: the same position to 1e-7 degrees. */
    private fun key(p: LatLng): Long = (p.lat * 1e7).roundToLong() * 4_000_000_000L + (p.lng * 1e7).roundToLong()

    private val MOTOR_SPORTS = listOf("motor", "karting", "motocross")
    private val OTHER_SPORTS = setOf("bmx", "rc_car", "cycling", "running", "athletics", "horse_racing", "model_aerodrome", "skateboard")
}
