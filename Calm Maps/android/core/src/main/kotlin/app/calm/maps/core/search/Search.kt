package app.calm.maps.core.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.OpeningHours
import app.calm.maps.core.place.Place
import java.time.Instant
import java.time.ZoneId

/** The groups the search list shows (mockup 02). */
enum class ResultGroup { YOUR_PLACES, PLACES, ADDRESSES }

/**
 * One row of the search list, ranked. [exactAddress] means every typed address part matched with no typo fix.
 * [nearestListed] is set on the closest-house row (decision 7): the UI shows "Nearest listed" and lets the pin
 * be dragged.
 */
data class RankedResult(
    val place: Place,
    val layer: SearchLayer,
    val group: ResultGroup,
    val exactAddress: Boolean,
    val distanceMetres: Double,
    val textScore: Double,
    val nearestListed: Place? = null,
    /**
     * For an address: the street's name and (when one is typed) the suburb's name are typed in full, so "smith st
     * fitzroy" puts Smith St, Fitzroy before Little Smith St or Fitzroy North. Always true for named places.
     */
    val wholeNames: Boolean = true,
) {
    val inexact: Boolean get() = nearestListed != null
}

/**
 * Search's rules in one place (ADR 0006 decisions 4 and 5): [parse] the typed text, then [rank] what the
 * search layers found. Pure: the search point and `now` are passed in.
 */
class Search(userAliases: List<UserAlias> = emptyList()) {
    private val vocabulary = Vocabulary(userAliases)
    private val parser = QueryParser(vocabulary)

    fun parse(text: String): ParsedQuery = parser.parse(text)

    /**
     * Merges [candidates] from every layer, drops those that fail the gate, and sorts the rest: own places,
     * then exact address matches, then distance bands from [searchPoint], then text score, then exact distance,
     * use count and id.
     */
    fun rank(
        query: ParsedQuery,
        candidates: List<Candidate>,
        searchPoint: LatLng,
        now: Instant,
        zoneOf: (Place) -> ZoneId = TimeZones::forPlace,
    ): List<RankedResult> {
        if (query.isEmpty) return emptyList()
        return Duplicates.merge(candidates)
            .mapNotNull { evaluate(query, it, searchPoint, now, zoneOf) }
            .sortedWith(order)
    }

    private val order: Comparator<RankedResult> = compareBy<RankedResult> { ownTier(it.place) }
        .thenBy { if (it.exactAddress) 0 else 1 }
        .thenBy { if (it.wholeNames) 0 else 1 }
        .thenBy { band(it.distanceMetres) }
        .thenByDescending { it.textScore }
        .thenBy { it.distanceMetres }
        .thenByDescending { it.place.useCount }
        .thenBy { it.place.id?.toString() ?: it.place.sourceId ?: "" }

    /** A labelled place comes before anything else; then other saved places and address fixes. */
    private fun ownTier(p: Place): Int = when {
        p.label != null -> 0
        p.isOwn -> 1
        else -> 2
    }

    private fun evaluate(q: ParsedQuery, c: Candidate, searchPoint: LatLng, now: Instant, zoneOf: (Place) -> ZoneId): RankedResult? {
        var place = c.place
        val a = place.address
        val closestHouseRow = c.nearestListed != null

        // The gate: typed address parts.
        var exact = q.houseNumber != null
        if (q.houseNumber != null && !closestHouseRow) {
            when (houseNumberMatch(q.houseNumber, a.houseNumber)) {
                NumberMatch.NONE -> return null
                NumberMatch.CLOSE -> exact = false
                NumberMatch.EXACT -> {}
            }
        }
        if (closestHouseRow) exact = false
        if (q.unit != null) {
            when {
                a.unit == null -> {
                    exact = false
                    if (q.houseNumber != null) place = place.copy(address = a.copy(unit = q.unit, unitType = q.unitType))
                }
                !a.unit.equals(q.unit, ignoreCase = true) -> return null
            }
        }
        val fields = fieldsOf(place)
        if (q.streetType != null) {
            val candidateType = a.street?.let { StreetTypes.split(it).type }
            if (candidateType != q.streetType) {
                val inName = fields.filter { it.kind == FieldKind.NAME || it.kind == FieldKind.LABEL }
                    .any { f -> q.streetType in f.words || StreetTypes.fullName(q.streetType) in f.words }
                if (!inName) return null
                exact = false
            }
        }
        if (q.state != null) {
            if (a.state == null) exact = false else if (!a.state.equals(q.state, ignoreCase = true)) return null
        }
        if (q.postcode != null) {
            if (a.postcode == null) exact = false else if (a.postcode != q.postcode) return null
        }

        // The gate: modifiers.
        for ((key, value) in q.attributes) {
            val ok = if (key == "opening_hours") place.openingHours?.trim() == value else place.attributes[key] == value
            if (!ok) return null
        }
        if (q.openNow) {
            val hours = place.openingHours ?: return null
            if (OpeningHours.isOpen(hours, now.atZone(zoneOf(place)).toLocalDateTime()) != true) return null
        }

        // The gate: every word and alias must match something. Each scores hit × field weight.
        val scored = mutableListOf<Hit>()
        if (q.aliases.isNotEmpty()) exact = false
        for (run in q.aliases) scored += aliasHit(run, place, fields) ?: return null
        val lastIndex = q.words.lastIndex
        var streetWordHit = false
        q.words.forEachIndexed { i, word ->
            val hit = wordHit(word, i == lastIndex && q.lastWordIsPrefix, fields)
            if (hit == null) {
                if (q.isOptional(word)) return@forEachIndexed
                return null
            }
            if (q.isOptional(word)) return@forEachIndexed
            scored += hit
            val prefixOfLocality = hit.kind == FieldKind.LOCALITY && hit.wordHit == WordHit.PREFIX && i == lastIndex
            val exactInAddress = hit.wordHit == WordHit.EXACT && (hit.kind == FieldKind.STREET || hit.kind == FieldKind.LOCALITY)
            if (!exactInAddress && !prefixOfLocality) exact = false
            if (hit.kind == FieldKind.STREET && hit.wordHit == WordHit.EXACT) streetWordHit = true
        }
        if (!streetWordHit) exact = false
        // Every word of the street's name must be typed: "collins st" is exact for Collins St, not Little Collins St.
        val wholeNames = place.isOwn || place.isNamedPlace || wholeNames(q, a)
        if (exact && a.street != null && !allTyped(q, StreetTypes.split(a.street).nameWords)) exact = false

        val distance = Geo.distanceMetres(searchPoint, place.point)
        return RankedResult(
            place = place,
            layer = c.layer,
            group = when {
                place.isOwn -> ResultGroup.YOUR_PLACES
                place.isNamedPlace -> ResultGroup.PLACES
                else -> ResultGroup.ADDRESSES
            },
            exactAddress = exact,
            distanceMetres = distance,
            textScore = textScore(scored),
            nearestListed = c.nearestListed,
            wholeNames = wholeNames,
        )
    }

    /** The street's name words are all typed, and so are the suburb's if any of them is. */
    private fun wholeNames(q: ParsedQuery, a: Address): Boolean {
        val street = a.street?.let { StreetTypes.split(it).nameWords }.orEmpty()
        if (!allTyped(q, street)) return false
        val locality = a.locality?.let(Normalise::words).orEmpty()
        return locality.none { lw -> typedAs(q, lw) } || allTyped(q, locality)
    }

    private fun allTyped(q: ParsedQuery, words: List<String>): Boolean = words.all { typedAs(q, it) }

    /** Some typed word is [word] (allowing typos, and the last word's prefix while it is being typed). */
    private fun typedAs(q: ParsedQuery, word: String): Boolean = q.words.withIndex().any { (i, w) ->
        Typos.match(w, word, i == q.words.lastIndex && q.lastWordIsPrefix) != null
    }

    // ---- Fields and hits -----------------------------------------------------------------------------------

    private enum class FieldKind(val weight: Double) {
        LABEL(1.0), NAME(1.0), BRAND(0.6), STREET(0.9), LOCALITY(0.7), CATEGORY(0.6), OTHER(0.5)
    }

    /** A field's words, plus each adjacent pair run together (`bottle o` also gives `bottleo`). */
    private class Field(val kind: FieldKind, val words: List<String>) {
        val joined: List<String> = words.zipWithNext { x, y -> x + y }
        val padded: String = " ${words.joinToString(" ")} "
    }

    private class Hit(val kind: FieldKind, val wordHit: WordHit, val position: Int) {
        val score: Double get() = wordHit.score * kind.weight
    }

    private fun fieldsOf(p: Place): List<Field> {
        val out = mutableListOf<Field>()
        p.label?.let { out += Field(FieldKind.LABEL, Normalise.words(it)) }
        p.name?.let { out += Field(FieldKind.NAME, Normalise.words(it)) }
        p.brand?.let { out += Field(FieldKind.BRAND, Normalise.words(it)) }
        p.address.street?.let { street ->
            val parts = StreetTypes.split(street)
            val typeWords = parts.type?.let { listOfNotNull(it, StreetTypes.fullName(it)) }.orEmpty()
            out += Field(FieldKind.STREET, parts.nameWords + typeWords + listOfNotNull(parts.suffix))
        }
        p.address.locality?.let { out += Field(FieldKind.LOCALITY, Normalise.words(it)) }
        p.category?.let { key ->
            val words = linkedSetOf<String>()
            Categories.displayName(key)?.let { words += Normalise.words(it) }
            words += key.split('_')
            vocabulary.wordsFor(key).forEach { words += it }
            out += Field(FieldKind.CATEGORY, words.toList())
        }
        p.note?.let { out += Field(FieldKind.OTHER, Normalise.words(it)) }
        return out
    }

    private fun wordHit(word: String, isLast: Boolean, fields: List<Field>): Hit? {
        var best: Hit? = null
        for ((fi, field) in fields.withIndex()) {
            val all = field.words.withIndex().map { it.value to it.index } + field.joined.withIndex().map { it.value to it.index }
            for ((w, pos) in all) {
                val wh = Typos.match(word, w, isLast) ?: continue
                val hit = Hit(field.kind, wh, fi * 1000 + pos)
                if (best == null || hit.score > best.score) best = hit
            }
        }
        return best
    }

    /**
     * An alias matches by the particular place it was taught for, by category, by brand (tag or name), or by its own
     * words in the name, street or suburb.
     */
    private fun aliasHit(run: AliasRun, p: Place, fields: List<Field>): Hit? {
        val hits = mutableListOf<Hit>()
        if (p.id != null && p.id.toString() in run.meaning.placeIds) hits += Hit(FieldKind.LABEL, WordHit.EXACT, 0)
        val categoryField = fields.indexOfFirst { it.kind == FieldKind.CATEGORY }
        if (p.category != null && p.category in run.meaning.categories) hits += Hit(FieldKind.CATEGORY, WordHit.EXACT, categoryField * 1000)
        for (brand in run.meaning.brands) {
            if (p.brand != null && Normalise.compact(p.brand) == Normalise.compact(brand)) {
                hits += Hit(FieldKind.BRAND, WordHit.EXACT, fields.indexOfFirst { it.kind == FieldKind.BRAND } * 1000)
            }
            val padded = " ${Normalise.text(brand)} "
            fields.withIndex().filter { it.value.kind == FieldKind.NAME || it.value.kind == FieldKind.LABEL }
                .filter { it.value.padded.contains(padded) }
                .forEach { hits += Hit(it.value.kind, WordHit.EXACT, it.index * 1000) }
        }
        val phrase = " ${run.words.joinToString(" ")} "
        val compact = run.words.joinToString("")
        fields.withIndex()
            .filter { it.value.kind in setOf(FieldKind.LABEL, FieldKind.NAME, FieldKind.STREET, FieldKind.LOCALITY) }
            .filter { it.value.padded.contains(phrase) || compact in it.value.words || compact in it.value.joined }
            .forEach { hits += Hit(it.value.kind, WordHit.EXACT, it.index * 1000) }
        return hits.maxByOrNull { it.score }
    }

    /** The mean hit score, plus a small bonus when the words hit in the order typed; 1.0 with nothing to score. */
    private fun textScore(hits: List<Hit>): Double {
        if (hits.isEmpty()) return 1.0
        val mean = hits.sumOf { it.score } / hits.size
        val inOrder = hits.size > 1 && hits.zipWithNext().all { (x, y) -> x.position <= y.position }
        return minOf(1.0, mean + if (inOrder) ORDER_BONUS else 0.0)
    }

    // ---- House numbers -------------------------------------------------------------------------------------

    private enum class NumberMatch { EXACT, CLOSE, NONE }

    private data class Num(val value: Int, val suffix: String)

    private fun parseNumber(s: String): Num? {
        val m = Regex("^(\\d+)([a-z]*)$").find(s.trim().lowercase()) ?: return null
        return Num(m.groupValues[1].toInt(), m.groupValues[2])
    }

    private fun ends(s: String): List<Num>? = s.split('-').map { parseNumber(it) ?: return null }

    /**
     * A typed number matches the candidate's number or range: either end of a typed range may match, and a number
     * inside the candidate's range matches (same building). A plain `12` matching `12A` is a match, not exact;
     * a typed suffix must match.
     */
    private fun houseNumberMatch(typed: String, candidate: String?): NumberMatch {
        if (candidate == null) return NumberMatch.NONE
        val t = ends(typed) ?: return if (typed.equals(candidate, ignoreCase = true)) NumberMatch.EXACT else NumberMatch.NONE
        val c = ends(candidate) ?: return NumberMatch.NONE
        return when {
            t.any { it in c } -> NumberMatch.EXACT
            c.size > 1 && t.any { inRange(it.value, c.first().value, c.last().value) } -> NumberMatch.EXACT
            t.any { n -> n.suffix.isEmpty() && c.any { it.value == n.value } } -> NumberMatch.CLOSE
            else -> NumberMatch.NONE
        }
    }

    companion object {
        /**
         * Whether house [n] is in the building numbered [first]–[last]. Australian ranges run along one side of the
         * street (`11-13` is 11 and 13, not 12), so a number inside must share the range's odd or even; a range whose
         * ends differ (`11-14`, a corner block) holds every number inside.
         */
        fun inRange(n: Int, first: Int, last: Int): Boolean {
            if (n !in minOf(first, last)..maxOf(first, last)) return false
            return first % 2 != last % 2 || n % 2 == first % 2
        }

        /** Distance bands from the search point, in metres; within a band, text score decides. */
        val DISTANCE_BANDS = listOf(500.0, 2_000.0, 5_000.0, 15_000.0, 50_000.0, 200_000.0)

        private const val ORDER_BONUS = 0.05

        fun band(metres: Double): Int = DISTANCE_BANDS.indexOfFirst { metres < it }.let { if (it < 0) DISTANCE_BANDS.size else it }

        /** Rows grouped as Your places, Places and Addresses, each group in rank order, groups ordered by best row. */
        fun group(results: List<RankedResult>): List<Pair<ResultGroup, List<RankedResult>>> =
            results.groupBy { it.group }.toList()
    }
}
