package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.links.LinkParser
import app.calm.maps.core.links.LinkTarget
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.RankedResult
import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import java.time.Instant
import java.util.Locale

/** What one run of the search box found. */
data class SearchOutcome(
    /** The text that was searched (the box's text, trimmed). */
    val text: String,
    val results: List<RankedResult>,
    /** The text was a short map link that needs one online request to open (ADR 0006 decision 9). */
    val needsSignal: Boolean = false,
)

/** The nearest known address to a spot, and how far the spot is from it. */
data class NearestAddress(val place: Place, val metres: Double)

/**
 * Search for the screens: [LinkParser] first, then `:core`'s [Search] (parse and rank) over what [source]
 * finds (ADR 0006 decisions 4, 5 and 9). Also the reverse lookup a dropped pin or pasted coordinates use.
 * Pure apart from [source]; callers pass the search point and `now`.
 */
class PlaceSearch(private val search: Search, private val source: CandidateSource) {

    suspend fun search(text: String, searchPoint: LatLng, now: Instant): SearchOutcome {
        val trimmed = text.trim()
        return when (val target = LinkParser.parse(trimmed)) {
            null -> SearchOutcome(trimmed, emptyList())
            is LinkTarget.NeedsExpanding -> SearchOutcome(trimmed, emptyList(), needsSignal = true)
            is LinkTarget.Coordinate -> SearchOutcome(trimmed, listOf(coordinateResult(target, searchPoint)))
            is LinkTarget.Query -> {
                val query = search.parse(target.text)
                if (query.isEmpty) SearchOutcome(trimmed, emptyList())
                else SearchOutcome(trimmed, search.rank(query, source.find(query, searchPoint), searchPoint, now))
            }
        }
    }

    /** The nearest address to [point] within [radiusMetres], or null. */
    suspend fun nearestAddress(point: LatLng, radiusMetres: Double = NEAR_RADIUS_METRES): NearestAddress? =
        source.near(point, radiusMetres)
            .filter { it.address.street != null }
            .map { NearestAddress(it, Geo.distanceMetres(point, it.point)) }
            .minByOrNull { it.metres }

    /**
     * Pasted coordinates (or a link to a spot) as one row: the link's name, else the address standing there
     * (within [AT_ADDRESS_METRES]), else the coordinates themselves.
     */
    private suspend fun coordinateResult(target: LinkTarget.Coordinate, searchPoint: LatLng): RankedResult {
        val at = nearestAddress(target.point, AT_ADDRESS_METRES)
        val name = target.label ?: if (at == null) coordinateText(target.point) else null
        val place = Place(
            point = target.point,
            address = at?.place?.address ?: Address(),
            name = name,
            source = PlaceSource.USER,
        )
        return RankedResult(
            place = place,
            layer = SearchLayer.OWN_PLACES,
            group = if (place.isNamedPlace) ResultGroup.PLACES else ResultGroup.ADDRESSES,
            exactAddress = true,
            distanceMetres = Geo.distanceMetres(searchPoint, target.point),
            textScore = 1.0,
        )
    }

    companion object {
        /** How far a dropped pin looks for "Near 14 Church St". */
        const val NEAR_RADIUS_METRES = 150.0

        /** A spot this close to an address is at it (ADR 0006 decision 9's reverse lookup). */
        const val AT_ADDRESS_METRES = 30.0

        /** `−33.8978, 151.1801`: four decimals (about 10 m) with true minus signs, as mockup 04 writes them. */
        fun coordinateText(p: LatLng): String =
            String.format(Locale.ROOT, "%.4f, %.4f", p.lat, p.lng).replace('-', '\u2212')

        /** `-33.897800, 151.180100`: what copying puts on the clipboard (plain ASCII, six decimals). */
        fun coordinateClipText(p: LatLng): String = String.format(Locale.ROOT, "%.6f, %.6f", p.lat, p.lng)
    }
}
