package app.calm.maps.data.index

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ClosestHouse
import app.calm.maps.core.search.Normalise
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.core.search.Typos
import java.io.Closeable
import java.util.Locale
import kotlin.math.cos

/**
 * One open index file (`gnaf.sqlite` or a city's `search.sqlite`), asked for candidates (ADR 0006 decision 8). SQLite
 * only finds them; `:core` gates and ranks. Everything here follows an index: full-text lookups, `(street_id,
 * number_first)`, grid cells; nothing scans a table.
 *
 * - **Words** are looked up in the file's word list first: an exact word, else (the last word, still being typed) a
 *   prefix, else up to [Typos.MAX_EXPANSIONS] typo fixes through `term_del`. Each mix of choices is one FTS4 query of
 *   plain AND-ed terms (never `OR`, which reads differently in SQLite's two query syntaxes).
 * - **Addresses** go through streets: free words find streets (street name and suburb together); the typed number is
 *   then looked up on the nearest of them, with the closest-house row when it isn't listed (decision 7).
 * - **Places** are found by words (name, brand, category words, address) and, for a category query ("servo"), every
 *   place of that category in grid cells ring by ring out from the search point.
 */
class IndexFile(private val db: SqlDb) : Closeable {
    private val meta: Map<String, String> = db.list("SELECT key, value FROM meta") { it.string(0).orEmpty() to it.string(1).orEmpty() }.toMap()
    val schema: Int = meta["schema"]?.toIntOrNull() ?: 0
    private val country = meta["country"] ?: "AU"
    private val hasPlaces = db.firstLong("SELECT 1 FROM place LIMIT 1") != null
    private val hasStreets = db.firstLong("SELECT 1 FROM street LIMIT 1") != null

    /** The area the file covers, when its builder wrote one (`south,west,north,east`). */
    val bbox: DoubleArray? = meta["bbox"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 }?.toDoubleArray()

    fun find(q: ParsedQuery, point: LatLng): List<Candidate> {
        val out = ArrayList<Candidate>()
        val words = q.words.withIndex().filter { !q.isOptional(it.value) }
        val terms = words.map { (i, w) -> alternatives(w, i == q.words.lastIndex && q.lastWordIsPrefix) }
        val wordsMatch = terms.isNotEmpty() && terms.none { it.isEmpty() }

        if (hasStreets && wordsMatch) out += addresses(q, terms, point)
        if (hasPlaces) {
            val ids = LinkedHashSet<Long>()
            if (wordsMatch) ids += placeIdsByText(terms, point)
            for (brand in q.brands) {
                val brandWords = Normalise.words(brand).ifEmpty { continue }
                val brandTerms = listOf(listOf(phrase(brandWords))) + if (wordsMatch) terms else emptyList()
                ids += placeIdsByText(brandTerms, point)
            }
            if (q.categories.isNotEmpty() && (wordsMatch || words.isEmpty())) {
                val centre = if (words.isEmpty()) point else localityCentre(words.map { it.value }) ?: point
                for (category in q.categories) ids += placeIdsByCategory(category, centre)
            }
            out += places(ids).map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }
        }
        return out
    }

    /** Addresses within [radiusMetres] of [point], nearest first (the reverse lookup for pins and links). */
    fun near(point: LatLng, radiusMetres: Double): List<Place> {
        if (!hasStreets) return emptyList()
        val rings = (radiusMetres / IndexSchema.cellMetres(point.lat)).toInt() + 1
        val cells = (0..rings).flatMap { IndexSchema.ring(point.lat, point.lng, it) }
        return addressRows("a.cell IN (${cells.joinToString(",")})", emptyList())
            .filter { Geo.distanceMetres(point, it.point) <= radiusMetres }
            .sortedBy { Geo.distanceMetres(point, it.point) }
            .take(NEAR_LIMIT)
    }

    // ---- Words ---------------------------------------------------------------------------------------------------

    /** FTS4 terms that may stand for query word [w]: itself, its prefix while typing, its canonical form, or typo fixes. */
    private fun alternatives(w: String, isLast: Boolean): List<String> {
        if (isLast && hasPrefix(w)) return listOf(quote("$w*"))
        if (isTerm(w)) return listOf(quote(w))
        val canonical = Normalise.canonicalWord(w)
        if (canonical != w && isTerm(canonical)) return listOf(quote(canonical))
        return typoFixes(w, isLast).map(::quote)
    }

    private fun isTerm(w: String) = db.firstLong("SELECT 1 FROM term WHERE word = ?", listOf(w)) != null

    private fun hasPrefix(w: String) = db.firstLong("SELECT 1 FROM term WHERE word >= ? AND word < ? LIMIT 1", listOf(w, w + '\uFFFF')) != null

    /** Symmetric deletes (ADR 0006 decision 4.4): words sharing a one-letter deletion, checked by true edit distance. */
    private fun typoFixes(w: String, isLast: Boolean): List<String> {
        val budget = Typos.allowedEdits(w)
        if (budget == 0) return emptyList()
        val keys = (Typos.deletions(w) + w).toList()
        val marks = keys.joinToString(",") { "?" }
        val found = HashMap<String, Long>()
        db.query("SELECT t.word, t.count FROM term_del d JOIN term t ON t.word = d.word WHERE d.del IN ($marks)", keys) { found[it.string(0)!!] = it.long(1) }
        val dels = Typos.deletions(w).toList()
        if (dels.isNotEmpty()) {
            db.query("SELECT word, count FROM term WHERE word IN (${dels.joinToString(",") { "?" }})", dels) { found[it.string(0)!!] = it.long(1) }
        }
        return found.entries
            .mapNotNull { (cand, count) -> Typos.distance(w, cand, budget)?.let { Triple(cand, it, count) } }
            .sortedWith(compareBy<Triple<String, Int, Long>> { it.second }.thenByDescending { it.third }.thenBy { it.first })
            .take(Typos.MAX_EXPANSIONS)
            .map { it.first }
    }

    /** Every mix of one term per word, as FTS4 queries; at most [MAX_COMBOS]. */
    private fun combos(terms: List<List<String>>): List<String> {
        var acc = listOf("")
        for (alts in terms) {
            acc = acc.flatMap { prefix -> alts.map { if (prefix.isEmpty()) it else "$prefix $it" } }.take(MAX_COMBOS)
        }
        return acc.filter { it.isNotEmpty() }
    }

    // ---- Addresses -----------------------------------------------------------------------------------------------

    private class StreetRow(val id: Long, val place: Place, val d2: Double)

    private fun addresses(q: ParsedQuery, terms: List<List<String>>, point: LatLng): List<Candidate> {
        val typeTerm = q.streetType?.let { listOf(listOf("street:" + quote(it))) }.orEmpty()
        val streets = HashMap<Long, StreetRow>()
        for (match in combos(terms + typeTerm)) {
            db.query(
                "SELECT s.id, s.name, s.type, s.suffix, s.postcode, s.lat, s.lon, s.source, s.source_id, l.name, l.state, ${dist("s", point)} AS d2 " +
                    "FROM street s LEFT JOIN locality l ON l.id = s.locality_id " +
                    "WHERE s.id IN (SELECT docid FROM street_fts WHERE street_fts MATCH ?) ORDER BY d2 LIMIT $STREET_LIMIT",
                listOf(match),
            ) { r ->
                val street = IndexText.streetDisplay(r.string(1)!!, r.string(2), r.string(3))
                val place = Place(
                    point = LatLng(r.double(5), r.double(6)),
                    address = Address(street = street, locality = r.string(9), state = r.string(10), postcode = r.string(4), country = country),
                    source = source(r.string(7)),
                    sourceId = r.string(8),
                )
                streets[r.long(0)] = StreetRow(r.long(0), place, r.double(11))
            }
        }
        val nearest = streets.values.sortedBy { it.d2 }.take(STREET_LIMIT)
        val number = q.houseNumber?.let(::leadingNumber)
        if (number == null && q.lot == null) return nearest.map { Candidate(it.place, SearchLayer.ON_PHONE_INDEX) }

        val out = ArrayList<Candidate>()
        nearest.forEachIndexed { i, s ->
            val rows = if (number != null) {
                addressRows(
                    "a.street_id = ? AND a.number_first <= ? AND (a.number_first = ? OR a.number_last >= ?)",
                    listOf(s.id, number, number, number),
                ).filter { a -> holds(a, number) }
            } else {
                addressRows("a.street_id = ? AND a.lot = ?", listOf(s.id, q.lot))
            }
            if (rows.isNotEmpty()) {
                out += pickUnits(rows, q).map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }
            } else if (number != null && i < CLOSEST_HOUSE_STREETS) {
                // Not listed: one row for the typed address, placed between its neighbours (ADR 0006 decision 7).
                val houses = addressRows("a.street_id = ? AND a.number_first IS NOT NULL", listOf(s.id), groupByNumber = true)
                out += ClosestHouse.find(q, houses).map { it.toCandidate(SearchLayer.ON_PHONE_INDEX) }
            }
        }
        return out
    }

    /**
     * Units at one number: with a unit typed, that unit and the building (which `:core` then shows with the typed
     * unit); with none typed, the building only, or, where only units are listed, one row for the building at the
     * first unit's spot. Floors listed without a unit ("Level 7, 1 Collins St") count as units, not as the building:
     * otherwise one tower comes back as forty rows.
     */
    private fun pickUnits(rows: List<Place>, q: ParsedQuery): List<Place> {
        val byNumber = rows.groupBy { it.address.houseNumber }
        return byNumber.values.flatMap { atNumber ->
            val buildings = atNumber.filter { it.address.unit == null && it.address.level == null }
            val units = atNumber - buildings.toSet()
            val typed = q.unit
            when {
                typed != null -> {
                    val unit = units.filter { it.address.unit.equals(typed, ignoreCase = true) }
                    unit + buildings.ifEmpty { if (unit.isEmpty()) listOfNotNull(units.firstOrNull()?.let(::asBuilding)) else emptyList() }
                }
                buildings.isNotEmpty() -> buildings
                else -> listOfNotNull(units.firstOrNull()?.let(::asBuilding))
            }
        }
    }

    /** The row is house [n], or a building whose range holds it (the same rule as `:core`'s gate). */
    private fun holds(a: Place, n: Long): Boolean {
        val parts = a.address.houseNumber?.split('-')?.map { Regex("^\\d+").find(it)?.value?.toIntOrNull() } ?: return false
        val first = parts.firstOrNull() ?: return false
        val last = parts.getOrNull(1) ?: return first.toLong() == n
        return first.toLong() == n || Search.inRange(n.toInt(), first, last)
    }

    private fun asBuilding(unit: Place): Place =
        unit.copy(address = unit.address.copy(unit = null, unitType = null, level = null), sourceId = null)

    private fun addressRows(where: String, args: List<Any?>, groupByNumber: Boolean = false): List<Place> {
        val group = if (groupByNumber) " GROUP BY a.number_first" else ""
        return db.list(
            "SELECT a.unit_type, a.unit, a.level, a.number_first, a.number_last, a.number_suffix, a.lat, a.lon, a.source, a.source_id, " +
                "s.name, s.type, s.suffix, s.postcode, l.name, l.state " +
                "FROM address a JOIN street s ON s.id = a.street_id LEFT JOIN locality l ON l.id = s.locality_id WHERE $where$group",
            args,
        ) { r ->
            val first = if (r.isNull(3)) null else r.long(3)
            val house = first?.let { f ->
                buildString {
                    append(f)
                    r.string(5)?.let(::append)
                    if (!r.isNull(4)) append('-').append(r.long(4))
                }
            }
            Place(
                point = LatLng(r.double(6), r.double(7)),
                address = Address(
                    unit = r.string(1), unitType = r.string(0), level = r.string(2), houseNumber = house,
                    street = IndexText.streetDisplay(r.string(10)!!, r.string(11), r.string(12)),
                    locality = r.string(14), state = r.string(15), postcode = r.string(13), country = country,
                ),
                source = source(r.string(8)),
                sourceId = r.string(9),
            )
        }
    }

    // ---- Places --------------------------------------------------------------------------------------------------

    private fun placeIdsByText(terms: List<List<String>>, point: LatLng): List<Long> {
        val ids = LinkedHashMap<Long, Double>()
        for (match in combos(terms)) {
            db.query(
                "SELECT p.id, ${dist("p", point)} AS d2 FROM place p WHERE p.id IN " +
                    "(SELECT docid FROM place_fts WHERE place_fts MATCH ?) ORDER BY d2 LIMIT $PLACE_LIMIT",
                listOf(match),
            ) { ids[it.long(0)] = it.double(1) }
        }
        return ids.entries.sortedBy { it.value }.take(PLACE_LIMIT).map { it.key }
    }

    /** Places of [category] nearest [centre]: grid cells ring by ring until there are enough, up to about 25 km out. */
    private fun placeIdsByCategory(category: String, centre: LatLng): List<Long> {
        val found = LinkedHashMap<Long, Double>()
        val maxRing = (MAX_CATEGORY_METRES / IndexSchema.cellMetres(centre.lat)).toInt()
        var ring = 0
        while (ring <= maxRing) {
            // Rings are read in growing bands, so a band costs one indexed query, not one per cell.
            val band = (ring..minOf(maxRing, ring * 2 + 1)).flatMap { IndexSchema.ring(centre.lat, centre.lng, it) }
            db.query(
                "SELECT c.place_id, ${dist("p", centre)} FROM place_cat c JOIN place p ON p.id = c.place_id " +
                    "WHERE c.category = ? AND c.cell IN (${band.joinToString(",")})",
                listOf(category),
            ) { found[it.long(0)] = it.double(1) }
            ring = minOf(maxRing, ring * 2 + 1) + 1
            if (found.size >= PLACE_LIMIT) break
        }
        return found.entries.sortedBy { it.value }.take(PLACE_LIMIT).map { it.key }
    }

    /** The centre of a locality named by [words] ("servo newtown" searches around Newtown), or null. */
    private fun localityCentre(words: List<String>): LatLng? {
        val name = words.joinToString(" ")
        return db.list("SELECT lat, lon FROM locality WHERE name = ? COLLATE NOCASE AND lat IS NOT NULL LIMIT 1", listOf(name)) {
            LatLng(it.double(0), it.double(1))
        }.firstOrNull()
    }

    private fun places(ids: Collection<Long>): List<Place> {
        if (ids.isEmpty()) return emptyList()
        return db.list(
            "SELECT name, brand, category, attributes, unit, house_number, street, locality, state, postcode, country, lat, lon, " +
                "phone, website, hours, source, source_id FROM place WHERE id IN (${ids.joinToString(",")})",
        ) { r ->
            Place(
                point = LatLng(r.double(11), r.double(12)),
                address = Address(
                    unit = r.string(4), houseNumber = r.string(5), street = r.string(6), locality = r.string(7),
                    state = r.string(8), postcode = r.string(9), country = r.string(10) ?: country,
                ),
                name = r.string(0),
                brand = r.string(1),
                category = r.string(2),
                attributes = r.string(3)?.split('|')?.mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap().orEmpty(),
                phone = r.string(13),
                website = r.string(14),
                openingHours = r.string(15),
                source = source(r.string(16)),
                sourceId = r.string(17),
            )
        }
    }

    // ---- Helpers -------------------------------------------------------------------------------------------------

    /** Squared distance in degrees of latitude, longitude scaled for [p]'s latitude; numbers inline (see [SqlDb]). */
    private fun dist(table: String, p: LatLng): String {
        val k = cos(Math.toRadians(p.lat)).let { it * it }
        fun n(d: Double) = String.format(Locale.ROOT, "%.7f", d)
        return "(($table.lat - ${n(p.lat)}) * ($table.lat - ${n(p.lat)}) + ($table.lon - ${n(p.lng)}) * ($table.lon - ${n(p.lng)}) * ${n(k)})"
    }

    private fun source(s: String?): PlaceSource = s?.let { runCatching { PlaceSource.valueOf(it) }.getOrNull() } ?: PlaceSource.OSM

    override fun close() = db.close()

    companion object {
        const val STREET_LIMIT = 30
        const val PLACE_LIMIT = 50
        const val CLOSEST_HOUSE_STREETS = 5
        const val NEAR_LIMIT = 10
        private const val MAX_COMBOS = 24
        private const val MAX_CATEGORY_METRES = 25_000.0

        private fun quote(term: String) = "\"" + term.replace("\"", "") + "\""
        private fun phrase(words: List<String>) = "\"" + words.joinToString(" ") + "\""
        private fun leadingNumber(s: String): Long? = Regex("^\\d+").find(s.trim())?.value?.toLongOrNull()
    }
}
