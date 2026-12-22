package app.calm.maps.data.index.osm

import app.calm.maps.core.driving.SiteNames
import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.index.SqlDb
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.index.gnaf.GnafStates
import app.calm.maps.data.routing.Polyline6
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The `street_line` table of a city's `search.sqlite`: every named road's shape, cut into the suburbs it runs through,
 * so street-and-suburb camera sites can be drawn on the actual road (ADR 0008 point 3). Rows are keyed by
 * [SiteNames.street] and [SiteNames.suburb], the keys `:core` matching looks them up by.
 *
 * Fed by [OsmIndexBuilder]'s passes over the extract: suburb boundary relations first ([onRelation]), then named roads
 * and the boundaries' member ways ([onWay]), then the positions of their nodes. Which suburb a stretch of road is in:
 *
 * 1. **OpenStreetMap suburb boundaries** (`boundary=administrative`, `admin_level` 9 or 10, as Victoria's localities
 *    are mapped). Each road segment is tested a little to either side ([SIDE_METRES]), so a road that is itself the
 *    boundary between two suburbs (Punt Road between Richmond and South Yarra) is kept in both.
 * 2. Where no boundary covers it (the edge of the extract, or a place with no boundaries mapped): the nearest G-NAF
 *    street-locality point **of the same street** within [GNAF_REACH_METRES], when the state's addresses are on the
 *    phone;
 * 3. else the nearest suburb or town point.
 *
 * Shapes are thinned to within [SIMPLIFY_METRES] and stored as polyline6, one row per street per suburb, with joined
 * ways chained into one line where they meet.
 */
internal class StreetLines(
    private val bbox: Bbox?,
    private val gnafStreets: GnafStreetPoints = GnafStreetPoints.NONE,
) {
    private var nearestSuburb: (lat: Double, lon: Double) -> String? = { _, _ -> null }

    private class Boundary(val key: String, val wayIds: LongArray)
    private class Road(val keys: List<String>, val refs: LongArray)

    private val boundaries = ArrayList<Boundary>()
    private val memberWays = HashSet<Long>()
    private val boundaryRefs = HashMap<Long, LongArray>()
    private val roads = ArrayList<Road>()

    /** Pass 0: keeps suburb boundaries. */
    fun onRelation(r: OsmRelation) {
        val t = r.tags
        if (t["boundary"] != "administrative" || t["admin_level"] !in SUBURB_LEVELS) return
        val name = t["name"] ?: return
        val outer = r.wayIds.filterIndexed { i, _ -> r.wayRoles[i] != "inner" }.toLongArray()
        if (outer.isEmpty()) return
        boundaries += Boundary(SiteNames.suburb(name), outer)
        outer.forEach { memberWays += it }
    }

    /** Pass 1: keeps named roads and boundary member ways; returns the node ids it will need positions for. */
    fun onWay(w: OsmWay): LongArray? {
        var needed: LongArray? = null
        if (w.id in memberWays) {
            boundaryRefs[w.id] = w.refs
            needed = w.refs
        }
        if (w.tags["highway"] in ROADS && w.refs.size >= 2) {
            val keys = listOfNotNull(w.tags["name"], w.tags["alt_name"], w.tags["official_name"])
                .flatMap { it.split(';') }
                .map(SiteNames::street)
                .filter { it.isNotEmpty() }
                .distinct()
            if (keys.isNotEmpty()) {
                roads += Road(keys, w.refs)
                needed = if (needed == null) w.refs else needed + w.refs
            }
        }
        return needed
    }

    /** One street's stretches inside one suburb. */
    class Row(val street: String, val suburb: String, val state: String?, val pieces: List<List<LatLng>>)

    /**
     * After pass 2: cuts every road into suburbs. [position] finds a node's position, null when it wasn't read;
     * [nearestSuburb] names the nearest suburb point, the last fallback.
     */
    fun rows(position: (Long) -> LatLng?, nearestSuburb: (lat: Double, lon: Double) -> String? = { _, _ -> null }): List<Row> {
        this.nearestSuburb = nearestSuburb
        val areas = SuburbAreas(boundaries.mapNotNull { b -> area(b, position) })
        val pieces = HashMap<Pair<String, String>, MutableList<List<LatLng>>>()
        for (road in roads) {
            val pts = road.refs.asList().mapNotNull(position)
            if (pts.size < 2 || (bbox != null && pts.none { bbox.contains(it.lat, it.lng) })) continue
            val segmentSuburbs = Array(pts.size - 1) { i -> suburbsOf(pts[i], pts[i + 1], areas, road.keys.first()) }
            val inSuburbs = segmentSuburbs.flatMapTo(LinkedHashSet()) { it }
            for (suburb in inSuburbs) {
                var i = 0
                while (i < segmentSuburbs.size) {
                    if (suburb !in segmentSuburbs[i]) { i++; continue }
                    val start = i
                    while (i < segmentSuburbs.size && suburb in segmentSuburbs[i]) i++
                    val run = pts.subList(start, i + 1)
                    // A side street's last few metres poking over a boundary road isn't that street being in the next suburb.
                    if (inSuburbs.size > 1 && lengthMetres(run) < MIN_PIECE_METRES) continue
                    val piece = simplify(run, SIMPLIFY_METRES)
                    for (street in road.keys) pieces.getOrPut(street to suburb) { ArrayList() } += piece
                }
            }
        }
        return pieces.map { (key, list) ->
            val chained = chain(list)
            val first = chained.first().first()
            Row(key.first, key.second, GnafStates.at(first.lat, first.lng), chained)
        }
    }

    /** The suburbs a segment is in: tested [SIDE_METRES] to either side of its middle, else the fallbacks. */
    private fun suburbsOf(a: LatLng, b: LatLng, areas: SuburbAreas, street: String): Set<String> {
        val midLat = (a.lat + b.lat) / 2
        val midLon = (a.lng + b.lng) / 2
        val k = cos(midLat * PI / 180.0)
        val dx = (b.lng - a.lng) * k
        val dy = b.lat - a.lat
        val len = hypot(dx, dy)
        val found = LinkedHashSet<String>()
        if (len > 0) {
            val off = SIDE_METRES / METRES_PER_DEGREE
            val nx = -dy / len * off / k // a unit normal, in degrees of longitude
            val ny = dx / len * off
            areas.at(midLat + ny, midLon + nx, found)
            areas.at(midLat - ny, midLon - nx, found)
        } else {
            areas.at(midLat, midLon, found)
        }
        if (found.isNotEmpty()) return found
        val fallback = gnafStreets.nearest(street, midLat, midLon, GNAF_REACH_METRES) ?: nearestSuburb(midLat, midLon)
        return fallback?.let { setOf(SiteNames.suburb(it)) } ?: emptySet()
    }

    private fun area(b: Boundary, position: (Long) -> LatLng?): SuburbAreas.Area? {
        val rings = joinRings(b.wayIds.asList().mapNotNull { boundaryRefs[it] }).mapNotNull { ring ->
            val pts = ring.map { position(it) ?: return@mapNotNull null }
            DoubleArray(pts.size * 2) { i -> if (i % 2 == 0) pts[i / 2].lat else pts[i / 2].lng }
        }
        return if (rings.isEmpty()) null else SuburbAreas.Area(b.key, rings)
    }

    companion object {
        /** Victoria maps its suburbs and localities at level 9; other states use 10. */
        private val SUBURB_LEVELS = setOf("9", "10")

        /** Roads a camera can be on: everything drivable with a name. */
        private val ROADS = setOf(
            "motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street",
            "service", "road", "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link",
        )

        /** How far to each side of a road its suburb is looked up: past the middle of a wide road, inside the next block. */
        const val SIDE_METRES = 20.0

        /** How far a G-NAF point of the same street may be and still name the suburb. */
        const val GNAF_REACH_METRES = 3_000.0

        /** A road's stretch in a suburb shorter than this, when the road is also in another suburb, is left out. */
        const val MIN_PIECE_METRES = 30.0

        /** How far a thinned shape may stray from the mapped road: well under a lane's width. */
        const val SIMPLIFY_METRES = 2.0

        private const val METRES_PER_DEGREE = 111_195.0

        fun write(db: SqlDb, rows: List<Row>) {
            db.transaction {
                db.prepare("INSERT INTO street_line(suburb_norm, street_norm, state, geometry, south, west, north, east) VALUES(?,?,?,?,?,?,?,?)").use { s ->
                    fun e6(d: Double) = Math.round(d * 1e6)
                    for (r in rows) {
                        val all = r.pieces.flatten()
                        s.run(
                            r.suburb, r.street, r.state, r.pieces.joinToString(" ") { Polyline6.encode(it) },
                            e6(all.minOf { it.lat }), e6(all.minOf { it.lng }), e6(all.maxOf { it.lat }), e6(all.maxOf { it.lng }),
                        )
                    }
                }
            }
        }

        /** Joins ways into closed rings by their end nodes; chains that never close are dropped. */
        internal fun joinRings(ways: List<LongArray>): List<LongArray> {
            val pool = ways.filter { it.size >= 2 }.toMutableList()
            val rings = ArrayList<LongArray>()
            while (pool.isNotEmpty()) {
                var chain = pool.removeAt(pool.size - 1).toMutableList()
                while (chain.first() != chain.last()) {
                    val end = chain.last()
                    val i = pool.indexOfFirst { it.first() == end || it.last() == end }
                    if (i < 0) break
                    val next = pool.removeAt(i)
                    val oriented = if (next.first() == end) next.asList() else next.reversed()
                    chain.addAll(oriented.subList(1, oriented.size))
                }
                if (chain.size >= 4 && chain.first() == chain.last()) rings += chain.toLongArray()
                chain = ArrayList()
            }
            return rings
        }

        /** Chains pieces that meet end to end (either way round) into longer lines. */
        internal fun chain(pieces: List<List<LatLng>>): List<List<LatLng>> {
            val open = pieces.map { it.toMutableList() }.toMutableList()
            var merged = true
            while (merged) {
                merged = false
                loop@ for (i in open.indices) for (j in open.indices) {
                    if (i == j) continue
                    val a = open[i]
                    val b = open[j]
                    val joined = when {
                        a.last() == b.first() -> a + b.drop(1)
                        a.last() == b.last() -> a + b.reversed().drop(1)
                        a.first() == b.last() -> b + a.drop(1)
                        a.first() == b.first() -> b.reversed() + a.drop(1)
                        else -> continue
                    }
                    open[i] = joined.toMutableList()
                    open.removeAt(j)
                    merged = true
                    break@loop
                }
            }
            return open.map { it.toList() }.distinct()
        }

        internal fun lengthMetres(points: List<LatLng>): Double {
            var total = 0.0
            for (i in 0 until points.size - 1) {
                val k = cos(points[i].lat * PI / 180.0)
                total += hypot(points[i + 1].lat - points[i].lat, (points[i + 1].lng - points[i].lng) * k) * METRES_PER_DEGREE
            }
            return total
        }

        /** Douglas–Peucker in local metres: drops points within [tolerance] of the line through their neighbours. */
        internal fun simplify(points: List<LatLng>, tolerance: Double): List<LatLng> {
            if (points.size <= 2) return points.toList()
            val k = cos(points[0].lat * PI / 180.0) * METRES_PER_DEGREE
            val keep = BooleanArray(points.size)
            keep[0] = true
            keep[points.size - 1] = true
            val stack = ArrayDeque<Pair<Int, Int>>().apply { add(0 to points.size - 1) }
            while (stack.isNotEmpty()) {
                val (s, e) = stack.removeLast()
                val ax = points[s].lng * k
                val ay = points[s].lat * METRES_PER_DEGREE
                val bx = points[e].lng * k - ax
                val by = points[e].lat * METRES_PER_DEGREE - ay
                val lenSq = bx * bx + by * by
                var worst = -1.0
                var at = -1
                for (i in s + 1 until e) {
                    val px = points[i].lng * k - ax
                    val py = points[i].lat * METRES_PER_DEGREE - ay
                    val t = if (lenSq == 0.0) 0.0 else ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
                    val d = hypot(px - t * bx, py - t * by)
                    if (d > worst) { worst = d; at = i }
                }
                if (worst > tolerance) {
                    keep[at] = true
                    stack.add(s to at)
                    stack.add(at to e)
                }
            }
            return points.filterIndexed { i, _ -> keep[i] }
        }
    }
}

/**
 * Suburb outlines for point-in-suburb tests over millions of road segments: a coarse grid finds the outlines near a
 * point, and each outline's edges are filed in horizontal slabs, so a test casts its ray through one slab's edges only.
 */
internal class SuburbAreas(private val areas: List<Area>) {
    /** One suburb: its rings as `lat, lon, lat, lon…` (first point repeated last), outer and holes alike (even–odd). */
    class Area(val key: String, rings: List<DoubleArray>) {
        val south: Double
        val north: Double
        val west: Double
        val east: Double
        private val lat0: DoubleArray
        private val lon0: DoubleArray
        private val lat1: DoubleArray
        private val lon1: DoubleArray
        private val slabHeight: Double
        private val slabs: Array<IntArray>

        init {
            val n = rings.sumOf { it.size / 2 - 1 }
            lat0 = DoubleArray(n); lon0 = DoubleArray(n); lat1 = DoubleArray(n); lon1 = DoubleArray(n)
            var e = 0
            for (r in rings) for (i in 0 until r.size / 2 - 1) {
                lat0[e] = r[2 * i]; lon0[e] = r[2 * i + 1]; lat1[e] = r[2 * i + 2]; lon1[e] = r[2 * i + 3]
                e++
            }
            south = rings.minOf { r -> (r.indices step 2).minOf { r[it] } }
            north = rings.maxOf { r -> (r.indices step 2).maxOf { r[it] } }
            west = rings.minOf { r -> (1 until r.size step 2).minOf { r[it] } }
            east = rings.maxOf { r -> (1 until r.size step 2).maxOf { r[it] } }
            val count = (n / 8).coerceIn(1, 4096)
            slabHeight = ((north - south) / count).takeIf { it > 0 } ?: 1.0
            val lists = Array(count) { ArrayList<Int>() }
            for (i in 0 until n) {
                val from = slab(minOf(lat0[i], lat1[i]), count)
                val to = slab(maxOf(lat0[i], lat1[i]), count)
                for (s in from..to) lists[s] += i
            }
            slabs = Array(count) { lists[it].toIntArray() }
        }

        private fun slab(lat: Double, count: Int) = floor((lat - south) / slabHeight).toInt().coerceIn(0, count - 1)

        fun contains(lat: Double, lon: Double): Boolean {
            if (lat < south || lat > north || lon < west || lon > east) return false
            var inside = false
            for (i in slabs[slab(lat, slabs.size)]) {
                if ((lat0[i] > lat) != (lat1[i] > lat)) {
                    val x = lon0[i] + (lat - lat0[i]) * (lon1[i] - lon0[i]) / (lat1[i] - lat0[i])
                    if (x > lon) inside = !inside
                }
            }
            return inside
        }
    }

    private val grid = HashMap<Long, MutableList<Area>>().also { g ->
        for (a in areas) for (x in cell(a.west)..cell(a.east)) for (y in cell(a.south)..cell(a.north)) {
            g.getOrPut(key(x, y)) { ArrayList(2) } += a
        }
    }

    /** Adds the keys of every suburb containing the point to [into]. */
    fun at(lat: Double, lon: Double, into: MutableSet<String>) {
        for (a in grid[key(cell(lon), cell(lat))].orEmpty()) if (a.contains(lat, lon)) into += a.key
    }

    private fun cell(deg: Double) = floor(deg / CELL).toInt()
    private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)

    private companion object {
        const val CELL = 0.02
    }
}

/** G-NAF street-locality points (a street's middle within each locality) by [SiteNames.street] key, for naming suburbs. */
class GnafStreetPoints(private val byStreet: Map<String, List<Point>>) {
    class Point(val lat: Double, val lon: Double, val locality: String)

    /** The locality of the nearest point of [street] within [reachMetres], or null. */
    fun nearest(street: String, lat: Double, lon: Double, reachMetres: Double): String? {
        val k = cos(lat * PI / 180.0)
        var best: Point? = null
        var bestD = Double.MAX_VALUE
        for (p in byStreet[street].orEmpty()) {
            val d = hypot(p.lat - lat, (p.lon - lon) * k) * 111_195.0
            if (d < bestD) { bestD = d; best = p }
        }
        return best?.takeIf { bestD <= reachMetres }?.locality
    }

    val size: Int get() = byStreet.values.sumOf { it.size }

    companion object {
        val NONE = GnafStreetPoints(emptyMap())

        /** Reads a `gnaf.sqlite`'s streets inside [bbox] (with a little margin). */
        fun read(db: SqlDb, bbox: Bbox?): GnafStreetPoints {
            val where = bbox?.let { b ->
                val m = 0.05
                " AND s.lat BETWEEN ${b.south - m} AND ${b.north + m} AND s.lon BETWEEN ${b.west - m} AND ${b.east + m}"
            }.orEmpty()
            val out = HashMap<String, MutableList<Point>>()
            db.query(
                "SELECT s.name, s.type, s.suffix, l.name, s.lat, s.lon FROM street s JOIN locality l ON l.id = s.locality_id " +
                    "WHERE s.lat IS NOT NULL$where",
            ) { r ->
                val name = listOfNotNull(r.string(0), r.string(1), r.string(2)).joinToString(" ")
                val locality = r.string(3) ?: return@query
                out.getOrPut(SiteNames.street(name)) { ArrayList(2) } += Point(r.double(4), r.double(5), locality)
            }
            return GnafStreetPoints(out)
        }
    }
}
