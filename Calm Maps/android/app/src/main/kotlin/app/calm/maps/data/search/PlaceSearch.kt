package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.links.LinkParser
import app.calm.maps.core.links.LinkTarget
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.RankedResult
import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import java.time.Instant
import java.util.Locale

/** Whether the online layer took part in a search. */
enum class OnlineStatus {
    /** Not asked (yet): local layers only. */
    NOT_ASKED,

    /** Asked, and its answers are merged in. */
    ANSWERED,

    /** Asked and couldn't answer (no signal, an error): own places only, "Offline: showing saved places". */
    UNAVAILABLE,
}

/** What one run of the search box found. */
data class SearchOutcome(
    /** The text that was searched (the box's text, trimmed). */
    val text: String,
    val results: List<RankedResult>,
    /** The text was a short map link that needs one online request to open (ADR 0006 decision 9). */
    val needsSignal: Boolean = false,
    val online: OnlineStatus = OnlineStatus.NOT_ASKED,
    /** The text was a search query (not a link or coordinates), so the online layer may help. */
    val isQuery: Boolean = false,
)

/** The nearest known address to a spot, and how far the spot is from it. */
data class NearestAddress(val place: Place, val metres: Double)

/**
 * Search for the screens: [LinkParser] first, then `:core`'s [Search] (parse and rank) over what the layers find
 * (ADR 0006 decisions 2, 4, 5 and 9). [local] is every layer on the phone (own places now; the on-phone index
 * later), asked on every keystroke; [online] (Photon) only through [searchWithOnline], once the screen has waited
 * for typing to pause. Also the reverse lookup a dropped pin or pasted coordinates use.
 * Pure apart from the layers; callers pass the search point and `now`.
 */
class PlaceSearch(
    private val search: Search,
    private val local: CandidateSource,
    private val online: CandidateSource? = null,
) {

    /** The local layers only: fast enough for every keystroke. */
    suspend fun search(text: String, searchPoint: LatLng, now: Instant): SearchOutcome = run(text, searchPoint, now, withOnline = false)

    /**
     * Local and online layers merged into one ranked list. If the online layer can't answer, the local results come
     * back with [OnlineStatus.UNAVAILABLE].
     */
    suspend fun searchWithOnline(text: String, searchPoint: LatLng, now: Instant): SearchOutcome =
        run(text, searchPoint, now, withOnline = online != null)

    /**
     * Whether to ask the online layer after [local] (ADR 0006 decision 2.3): there is one; the text is a query of at
     * least [ONLINE_MIN_CHARS] characters; and either the search point is outside every on-phone index, or the local
     * layers found no exact address match and fewer than [ENOUGH_LOCAL] results.
     */
    fun wantsOnline(local: SearchOutcome, insideOnPhoneIndex: Boolean = false): Boolean {
        if (online == null || !local.isQuery || local.text.length < ONLINE_MIN_CHARS) return false
        if (!insideOnPhoneIndex) return true
        return local.results.none { it.exactAddress } && local.results.size < ENOUGH_LOCAL
    }

    private suspend fun run(text: String, searchPoint: LatLng, now: Instant, withOnline: Boolean): SearchOutcome {
        val trimmed = text.trim()
        return when (val target = LinkParser.parse(trimmed)) {
            null -> SearchOutcome(trimmed, emptyList())
            is LinkTarget.NeedsExpanding -> SearchOutcome(trimmed, emptyList(), needsSignal = true)
            is LinkTarget.Coordinate -> SearchOutcome(trimmed, listOf(coordinateResult(target, searchPoint)))
            is LinkTarget.Query -> {
                val query = search.parse(target.text)
                if (query.isEmpty) return SearchOutcome(trimmed, emptyList(), isQuery = true)
                val found = local.find(query, searchPoint)
                val layer = online
                if (!withOnline || layer == null) {
                    return SearchOutcome(trimmed, search.rank(query, found, searchPoint, now), isQuery = true)
                }
                val (more, status) = try {
                    layer.find(query, searchPoint) to OnlineStatus.ANSWERED
                } catch (_: OnlineUnavailable) {
                    emptyList<Candidate>() to OnlineStatus.UNAVAILABLE
                }
                SearchOutcome(trimmed, search.rank(query, found + more, searchPoint, now), online = status, isQuery = true)
            }
        }
    }

    /**
     * The nearest address to [point] within [radiusMetres], or null: the local layers first, then (when [useOnline]
     * and there is an online layer) Photon's reverse lookup. Offline, it is just the local answer.
     */
    suspend fun nearestAddress(point: LatLng, radiusMetres: Double = NEAR_RADIUS_METRES, useOnline: Boolean = false): NearestAddress? {
        nearest(local.near(point, radiusMetres), point)?.let { return it }
        val layer = online?.takeIf { useOnline } ?: return null
        return try {
            nearest(layer.near(point, radiusMetres), point)
        } catch (_: OnlineUnavailable) {
            null
        }
    }

    private fun nearest(places: List<Place>, point: LatLng): NearestAddress? = places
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

        /** Online search waits for this many characters (ADR 0006 decision 2.3). */
        const val ONLINE_MIN_CHARS = 3

        /** And for typing to pause this long. */
        const val ONLINE_DEBOUNCE_MS = 400L

        /** Inside an on-phone index, this many local results (with no exact address) is enough. */
        const val ENOUGH_LOCAL = 5

        /** `−33.8978, 151.1801`: four decimals (about 10 m) with true minus signs, as mockup 04 writes them. */
        fun coordinateText(p: LatLng): String =
            String.format(Locale.ROOT, "%.4f, %.4f", p.lat, p.lng).replace('-', '\u2212')

        /** `-33.897800, 151.180100`: what copying puts on the clipboard (plain ASCII, six decimals). */
        fun coordinateClipText(p: LatLng): String = String.format(Locale.ROOT, "%.6f, %.6f", p.lat, p.lng)
    }
}
