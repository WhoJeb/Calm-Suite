package app.calm.maps.core.search

import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Geo
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource

/** The three places search looks, in order (GLOSSARY "Search layer"). */
enum class SearchLayer { OWN_PLACES, ON_PHONE_INDEX, ONLINE }

/**
 * One place a search layer found. [nearestListed] marks the closest-house row: [place] is the typed address,
 * placed by [closestHouse], and [nearestListed] is the nearest address the index has on that street.
 */
data class Candidate(val place: Place, val layer: SearchLayer, val nearestListed: Place? = null)

/**
 * Removing duplicates across layers (ADR 0006 decision 2). Also used when a city download's index is built, to
 * merge OSM and Overture places.
 */
object Duplicates {
    /** Two addresses with the same unit, number and street closer than this are one address. */
    const val SAME_ADDRESS_METRES = 30.0

    /** Two places with agreeing names closer than this are one place. */
    const val SAME_PLACE_METRES = 75.0

    /** Best source first, after the layer: own place, G-NAF, OSM, Overture, Photon (OSM, online), Stadia. */
    private val sourceRank = listOf(
        PlaceSource.USER, PlaceSource.GNAF, PlaceSource.OSM, PlaceSource.OVERTURE, PlaceSource.FOURSQUARE,
        PlaceSource.GOOGLE_LINK, PlaceSource.STADIA,
    )

    /** One row per real place or address, best layer and source first. */
    fun merge(candidates: List<Candidate>): List<Candidate> {
        val fixes = candidates.filter { it.place.correctedByUser }
        val unfixed = candidates.filter { c -> c.place.correctedByUser || fixes.none { replaces(it, c) } }
        val bestFirst = unfixed.sortedWith(
            compareBy<Candidate> { it.layer.ordinal }.thenBy { sourceRank.indexOf(it.place.source) },
        )
        val kept = mutableListOf<Candidate>()
        for (c in bestFirst) {
            val i = kept.indexOfFirst { isDuplicate(it, c) }
            if (i < 0) kept += c else kept[i] = combine(kept[i], c)
        }
        return kept
    }

    /** An address fix wins over the record it corrects, and over the same address from anywhere else. */
    private fun replaces(fix: Candidate, c: Candidate): Boolean {
        if (c.layer == SearchLayer.OWN_PLACES) return false
        if (sameRecord(fix.place, c.place)) return true
        return !c.place.isNamedPlace && fix.place.addressKey == c.place.addressKey
    }

    private fun sameRecord(a: Place, b: Place): Boolean =
        a.sourceId != null && a.source == b.source && a.sourceId == b.sourceId

    private fun isDuplicate(a: Candidate, b: Candidate): Boolean {
        val p = a.place
        val q = b.place
        if (sameRecord(p, q)) return true
        if (a.nearestListed != null || b.nearestListed != null) return false
        if (!p.isNamedPlace && !q.isNamedPlace) return sameAddress(p, q)
        if (p.isNamedPlace && q.isNamedPlace) {
            return namesAgree(p, q) && Geo.distanceMetres(p.point, q.point) <= SAME_PLACE_METRES &&
                Categories.sameGroup(p.category, q.category)
        }
        return false
    }

    private fun sameAddress(p: Place, q: Place): Boolean {
        val a = p.address
        val b = q.address
        if (a.houseNumber == null && a.street == null) return false
        if (a.addressKey == b.addressKey) return true
        if (a.houseNumber == null || a.street == null || b.street == null) return false
        return a.unit?.lowercase() == b.unit?.lowercase() &&
            a.houseNumber.lowercase() == b.houseNumber?.lowercase() &&
            Normalise.street(a.street) == Normalise.street(b.street) &&
            Geo.distanceMetres(p.point, q.point) <= SAME_ADDRESS_METRES
    }

    private fun namesAgree(p: Place, q: Place): Boolean {
        if (p.brand != null && q.brand != null && Normalise.compact(p.brand) == Normalise.compact(q.brand)) return true
        val a = p.name?.let { " ${Normalise.text(it)} " } ?: return false
        val b = q.name?.let { " ${Normalise.text(it)} " } ?: return false
        return a == b || a.contains(b) || b.contains(a)
    }

    /**
     * [kept] is the better row. An own place stays as it is and only borrows missing details. Otherwise a merged
     * place keeps OSM's name, coordinates and hours, which can be fixed in OSM; the other fills in the gaps.
     */
    private fun combine(kept: Candidate, other: Candidate): Candidate {
        val k = kept.place
        val o = other.place
        if (kept.layer == SearchLayer.OWN_PLACES || k.isOwn || !k.isNamedPlace || !o.isNamedPlace) {
            return kept.copy(place = fill(k, o))
        }
        val base = if (o.source == PlaceSource.OSM && k.source != PlaceSource.OSM) fill(o, k) else fill(k, o)
        return kept.copy(place = base)
    }

    private fun fill(base: Place, from: Place): Place = base.copy(
        category = base.category ?: from.category,
        phone = base.phone ?: from.phone,
        website = base.website ?: from.website,
        openingHours = base.openingHours ?: from.openingHours,
        brand = base.brand ?: from.brand,
    )
}
