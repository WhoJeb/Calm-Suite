package app.calm.maps.data.index.osm

import app.calm.maps.core.search.Normalise
import app.calm.maps.data.index.IndexPlace
import app.calm.maps.data.index.IndexSchema
import app.calm.maps.data.index.IndexWriter
import app.calm.maps.data.index.SqlOpener
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.search.PhotonJson
import java.io.File
import java.io.InputStream
import kotlin.math.cos

/** How an OpenStreetMap build went. */
data class OsmBuildStats(
    val places: Int,
    val localities: Int,
    val streets: Int,
    val addresses: Int,
    val bytes: Long,
    val timestamp: Long?,
    val streetLines: Int = 0,
)

/**
 * Builds a city's `search.sqlite` (ADR 0006 decision 8) from an OpenStreetMap extract, in three passes over the file so
 * a phone never holds the whole map:
 *
 * 0. **Relations:** suburb boundaries, for the street lines ([StreetLines]).
 * 1. **Ways:** named roads and the boundaries' ways are kept with their node ids, for the street lines. Also shops, cafes and other places drawn as outlines (and, outside Australia, buildings with addresses) are
 *    kept with their node ids; every other way is dropped as it is read.
 * 2. **Nodes:** tagged nodes become places, suburbs and addresses; the positions of the kept ways' nodes are caught
 *    on the way past, so each way becomes a place at the middle of its nodes.
 *
 * A place is kept when it has a name (or a brand) and a category, or is a kind worth finding unnamed (fuel, toilets,
 * ATMs, EV charging). Categories map to `:core` Categories through the same table as online search. A place with no
 * `addr:suburb` gets the nearest suburb's name. In Australia, addresses come from G-NAF instead
 * ([osmAddresses] false); elsewhere OSM's `addr:*` addresses are kept too.
 */
class OsmIndexBuilder(
    private val opener: SqlOpener,
    private val bbox: Bbox?,
    private val country: String = "AU",
    private val osmAddresses: Boolean = !country.equals("AU", ignoreCase = true),
    /** Home-state `gnaf.sqlite` files, whose street-locality points name suburbs where no boundary is mapped. */
    private val gnafFiles: List<File> = emptyList(),
) {
    private class Locality(val name: String, val lat: Double, val lon: Double)

    private class Kept(val id: String, val tags: Map<String, String>, var lat: Double = Double.NaN, var lon: Double = Double.NaN)

    /** [open] opens the extract afresh for each pass; [fileBytes] is its size, for progress. */
    fun build(out: File, fileBytes: Long, meta: Map<String, String>, progress: (Float) -> Unit, open: () -> InputStream): OsmBuildStats {
        val gnaf = gnafFiles.filter { it.isFile }.firstNotNullOfOrNull { f ->
            runCatching { opener.read(f).use { GnafStreetPoints.read(it, bbox) } }.getOrNull()
        } ?: GnafStreetPoints.NONE
        val streetLines = StreetLines(bbox, gnaf)

        // Pass 0: suburb boundaries.
        open().use { input ->
            PbfReader(wantNodes = false, wantWays = false, wantRelations = true).read(
                input,
                onRelation = streetLines::onRelation,
                onBlock = { progress(0.15f * it / fileBytes.coerceAtLeast(1)) },
            )
        }

        // Pass 1: ways worth keeping, and the nodes they need.
        val ways = ArrayList<Pair<Kept, LongArray>>()
        var needed = LongArray(1 shl 16)
        var neededCount = 0
        fun need(refs: LongArray) {
            if (neededCount + refs.size > needed.size) needed = needed.copyOf(maxOf(needed.size * 2, neededCount + refs.size))
            refs.copyInto(needed, neededCount)
            neededCount += refs.size
        }
        open().use { input ->
            PbfReader(wantNodes = false, wantWays = true).read(
                input,
                onWay = { w ->
                    streetLines.onWay(w)?.let(::need)
                    if (wanted(w.tags) && w.refs.isNotEmpty()) {
                        val refs = if (w.refs.size > 1 && w.refs.first() == w.refs.last()) w.refs.copyOf(w.refs.size - 1) else w.refs
                        ways += Kept("way/${w.id}", slim(w.tags)) to refs
                        need(refs)
                    }
                },
                onBlock = { progress(0.15f + 0.3f * it / fileBytes.coerceAtLeast(1)) },
            )
        }
        val ids = needed.copyOf(neededCount).also { it.sort() }.distinctSorted()
        val lats = DoubleArray(ids.size) { Double.NaN }
        val lons = DoubleArray(ids.size) { Double.NaN }

        // Pass 2: tagged nodes, and the kept ways' node positions.
        val nodes = ArrayList<Kept>()
        val localities = ArrayList<Locality>()
        var timestamp: Long? = null
        open().use { input ->
            PbfReader(wantNodes = true, wantWays = false).read(
                input,
                onHeader = { timestamp = it.replicationTimestamp },
                onNode = { n ->
                    val place = n.tags["place"]
                    val name = n.tags["name"]
                    if (place in LOCALITY_PLACES && name != null && inside(n.lat, n.lon)) localities += Locality(name, n.lat, n.lon)
                    if (wanted(n.tags) && inside(n.lat, n.lon)) nodes += Kept("node/${n.id}", slim(n.tags), n.lat, n.lon)
                },
                onCoord = { id, lat, lon ->
                    val i = ids.binarySearch(id)
                    if (i >= 0) {
                        lats[i] = lat
                        lons[i] = lon
                    }
                },
                onBlock = { progress(0.45f + 0.35f * it / fileBytes.coerceAtLeast(1)) },
            )
        }
        for ((kept, refs) in ways) {
            var sumLat = 0.0
            var sumLon = 0.0
            var n = 0
            for (r in refs) {
                val i = ids.binarySearch(r)
                if (i >= 0 && !lats[i].isNaN()) {
                    sumLat += lats[i]
                    sumLon += lons[i]
                    n++
                }
            }
            if (n > 0 && inside(sumLat / n, sumLon / n)) {
                kept.lat = sumLat / n
                kept.lon = sumLon / n
                nodes += kept
            }
        }
        progress(0.85f)

        val suburbs = SuburbFinder(localities)
        val lineRows = streetLines.rows(
            position = { id ->
                val i = ids.binarySearch(id)
                if (i >= 0 && !lats[i].isNaN()) app.calm.maps.core.geo.LatLng(lats[i], lons[i]) else null
            },
            nearestSuburb = suburbs::nearest,
        )
        progress(0.9f)
        val stats = IndexWriter.atomically(out, opener) { w ->
            var localityCount = 0
            val localityIds = HashMap<String, Long>()
            fun localityId(name: String, lat: Double, lon: Double): Long =
                localityIds.getOrPut(Normalise.text(name)) {
                    val id = (++localityCount).toLong()
                    w.locality(id, name, emptyList(), null, null, lat, lon, null)
                    id
                }
            var places = 0
            val streets = HashMap<Pair<String, Long?>, StreetAcc>()
            w.db.transaction {
                for (l in localities) localityId(l.name, l.lat, l.lon)
                for (k in nodes) {
                    val t = k.tags
                    val locality = t["addr:suburb"] ?: t["addr:city"] ?: t["addr:place"] ?: suburbs.nearest(k.lat, k.lon)
                    val place = toPlace(k, locality)
                    if (place != null) w.place((++places).toLong(), place)
                    if (osmAddresses) {
                        val number = t["addr:housenumber"]
                        val street = t["addr:street"]
                        if (number != null && street != null) {
                            val locId = locality?.let { localityId(it, k.lat, k.lon) }
                            streets.getOrPut(Normalise.street(street) to locId) { StreetAcc(PhotonJson.streetDisplay(street), locId, locality) }
                                .add(k, number)
                        }
                    }
                }
            }
            var streetId = 0L
            var addresses = 0
            w.db.transaction {
                for (s in streets.values) {
                    val parts = app.calm.maps.core.search.StreetTypes.split(s.display)
                    val words = s.display.split(' ')
                    val name = if (parts.type == null) s.display else words.dropLast(if (parts.suffix != null) 2 else 1).joinToString(" ")
                    streetId++
                    w.street(
                        id = streetId, name = name, type = parts.type, suffix = parts.suffix, localityId = s.localityId,
                        localityWords = s.locality.orEmpty(), postcode = s.postcode, lat = s.lat / s.n, lon = s.lon / s.n,
                        source = SOURCE, sourceId = null,
                    )
                    for (a in s.addresses) {
                        val m = NUMBER.find(a.number.trim().lowercase())
                        val first = m?.groupValues?.get(1)?.toIntOrNull()
                        val last = m?.groupValues?.get(3)?.toIntOrNull()
                        w.address(
                            streetId, null, a.unit, null, first, last, m?.groupValues?.get(2)?.ifEmpty { null }?.uppercase(),
                            null, a.lat, a.lon, SOURCE, a.id,
                        )
                        addresses++
                    }
                }
            }
            StreetLines.write(w.db, lineRows)
            w.finish(meta + ("source" to SOURCE) + (IndexSchema.STREET_LINES_META to lineRows.size.toString()) + ("country" to country) + (bbox?.let { mapOf("bbox" to "${it.south},${it.west},${it.north},${it.east}") } ?: emptyMap()))
            OsmBuildStats(places, localityCount, streets.size, addresses, 0, timestamp, streetLines = lineRows.size)
        }
        progress(1f)
        return stats.copy(bytes = out.length())
    }

    private class AddressAt(val id: String, val number: String, val unit: String?, val lat: Double, val lon: Double)

    private class StreetAcc(val display: String, val localityId: Long?, val locality: String?) {
        val addresses = ArrayList<AddressAt>()
        var lat = 0.0
        var lon = 0.0
        var n = 0
        var postcode: String? = null

        fun add(k: Kept, number: String) {
            addresses += AddressAt(k.id, number, k.tags["addr:unit"], k.lat, k.lon)
            lat += k.lat
            lon += k.lon
            n++
            if (postcode == null) postcode = k.tags["addr:postcode"]
        }
    }

    private fun inside(lat: Double, lon: Double) = bbox == null || bbox.contains(lat, lon)

    /** Kept for the index: a place, or (outside Australia) an address. */
    private fun wanted(tags: Map<String, String>): Boolean =
        category(tags) != null || (osmAddresses && tags["addr:housenumber"] != null && tags["addr:street"] != null)

    /** Only the tags the index uses, so kept ways and nodes stay small. */
    private fun slim(tags: Map<String, String>): Map<String, String> = tags.filterKeys { k ->
        k in USED_TAGS || k.startsWith("addr:") || k.startsWith("name:") || k.startsWith("contact:")
    }

    private fun toPlace(k: Kept, locality: String?): IndexPlace? {
        val t = k.tags
        val category = category(t) ?: return null
        val name = t["name"] ?: t["name:en"] ?: t["brand"]
        if (name == null && category !in UNNAMED_OK) return null
        val attributes = buildMap {
            t["toilets"]?.let { if (it == "yes") put("toilets", "yes") }
            if (category == "fuel" && t["fuel:electricity"] == "yes") put("ev_charging", "yes")
        }
        return IndexPlace(
            name = name,
            altNames = listOfNotNull(t["name:en"], t["alt_name"], t["short_name"], t["old_name"], t["official_name"]).filter { it != name }.distinct(),
            brand = t["brand"],
            category = category,
            attributes = attributes,
            unit = t["addr:unit"],
            houseNumber = t["addr:housenumber"],
            street = t["addr:street"]?.let(PhotonJson::streetDisplay),
            locality = locality,
            state = t["addr:state"]?.let { PhotonJson.stateCode(it, country) },
            postcode = t["addr:postcode"],
            country = t["addr:country"]?.uppercase()?.takeIf { it.length == 2 } ?: country,
            lat = k.lat,
            lon = k.lon,
            phone = t["phone"] ?: t["contact:phone"],
            website = t["website"] ?: t["contact:website"],
            hours = t["opening_hours"],
            source = SOURCE,
            sourceId = k.id,
        )
    }

    /** Nearest suburb, town or village node: an approximation of the suburb a place is in (OSM has no `addr:suburb` on most). */
    private class SuburbFinder(private val all: List<Locality>) {
        private val cells = all.groupBy { cell(it.lat, it.lon) }

        fun nearest(lat: Double, lon: Double): String? {
            val (cx, cy) = cell(lat, lon)
            val k = cos(Math.toRadians(lat)).let { it * it }
            var best: Locality? = null
            var bestD = Double.MAX_VALUE
            for (r in 0..MAX_RING) {
                for (dx in -r..r) for (dy in -r..r) {
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != r) continue
                    for (l in cells[(cx + dx) to (cy + dy)].orEmpty()) {
                        val d = (l.lat - lat) * (l.lat - lat) + (l.lon - lon) * (l.lon - lon) * k
                        if (d < bestD) {
                            bestD = d
                            best = l
                        }
                    }
                }
                if (best != null && r >= 1) break
            }
            return best?.name
        }

        private fun cell(lat: Double, lon: Double) = (lon / CELL).toInt() to (lat / CELL).toInt()

        companion object {
            private const val CELL = 0.02
            private const val MAX_RING = 5
        }
    }

    companion object {
        const val SOURCE = "OSM"
        const val CREDIT = "© OpenStreetMap contributors (ODbL)"

        /** OSM keys tried in order for a place's category (the first that maps wins). */
        private val CATEGORY_KEYS = listOf("amenity", "shop", "tourism", "leisure", "club", "craft", "office", "healthcare", "railway", "historic")

        /** OSM values that are never worth a search result even with a name. */
        private val IGNORED = setOf(
            "bench", "waste_basket", "bicycle_parking", "vending_machine", "parking_entrance", "parking_space", "post_box",
            "telephone", "drinking_water", "shelter", "grit_bin", "clock", "fountain", "hunting_stand", "picnic_table",
            "level_crossing", "crossing", "switch", "buffer_stop", "signal", "milestone", "yes", "vacant",
        )

        /** Kinds of place worth finding even without a name. */
        private val UNNAMED_OK = setOf("fuel", "toilets", "atm", "charging_station", "pharmacy")

        private val LOCALITY_PLACES = setOf("suburb", "town", "village", "city", "hamlet", "quarter")

        private val USED_TAGS = setOf(
            "name", "brand", "alt_name", "short_name", "old_name", "official_name", "opening_hours", "phone", "website",
            "toilets", "fuel:electricity",
        ) + CATEGORY_KEYS

        private val NUMBER = Regex("^(\\d+)([a-z]?)(?:\\s*-\\s*(\\d+)[a-z]?)?")

        fun category(tags: Map<String, String>): String? {
            for (key in CATEGORY_KEYS) {
                val value = tags[key] ?: continue
                if (value in IGNORED) continue
                return PhotonJson.category(key, value) ?: value.takeIf { key == "healthcare" }
            }
            return null
        }
    }
}

private fun LongArray.distinctSorted(): LongArray {
    if (isEmpty()) return this
    var n = 1
    for (i in 1 until size) if (this[i] != this[n - 1]) this[n++] = this[i]
    return copyOf(n)
}
