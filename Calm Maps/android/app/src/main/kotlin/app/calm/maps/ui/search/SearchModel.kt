package app.calm.maps.ui.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.RankedResult
import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.ResultLines
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.core.search.Segment
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.search.OnlineStatus
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.data.search.SearchOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** The chips above the list (ADR 0006 decision 5): All, Addresses, Places, Near me (within 5 km). */
enum class SearchFilter(val label: String) {
    ALL("All"), ADDRESSES("Addresses"), PLACES("Places"), NEAR_ME("Near me");

    fun keeps(row: SearchRow): Boolean = when (this) {
        ALL -> true
        ADDRESSES -> !row.place.isNamedPlace
        PLACES -> row.place.isNamedPlace
        NEAR_ME -> row.distanceMetres <= NEAR_ME_METRES
    }

    companion object {
        const val NEAR_ME_METRES = 5_000.0
    }
}

/**
 * One result row: the ranked result and the lines `:core` formatted for it. A [hint] row isn't a place to open but
 * a nudge ("Set Home"): it has no ↖ arrow and does nothing when tapped.
 */
data class SearchRow(val result: RankedResult, val lines: ResultLines, val hint: Boolean = false) {
    val place: Place get() = result.place
    val group: ResultGroup get() = result.group
    val distanceMetres: Double get() = result.distanceMetres
}

/** A group header and its rows, in rank order. [heading] replaces the group's own title (the empty box's "Recent"). */
data class RowGroup(val group: ResultGroup, val rows: List<SearchRow>, val heading: String? = null) {
    /** `Place` / `Places`, `Address` / `Addresses`, `Your place` / `Your places`, as mockup 02 labels them. */
    val title: String
        get() = heading ?: when (group) {
            ResultGroup.YOUR_PLACES -> if (rows.size == 1) "Your place" else "Your places"
            ResultGroup.PLACES -> if (rows.size == 1) "Place" else "Places"
            ResultGroup.ADDRESSES -> if (rows.size == 1) "Address" else "Addresses"
        }

    /** Mockup 02's "closest first" note: true when the addresses happen to be in distance order. */
    val closestFirst: Boolean
        get() = group == ResultGroup.ADDRESSES && rows.size > 1 && rows.zipWithNext().all { (a, b) -> a.distanceMetres <= b.distanceMetres }
}

/** Everything the search sheet draws. */
data class SearchUi(
    val text: String,
    val filter: SearchFilter,
    val groups: List<RowGroup>,
    /** Rows passing the filter (the N in "Show all N results on the map"). */
    val total: Int,
    /** Distances are from the map centre because the user's location is unknown (ADR 0006 decision 6). */
    val fromMapCentre: Boolean,
    /** Text was searched and nothing passed: "No match for '…'" with "Drop a pin instead". */
    val noMatch: Boolean,
    val needsSignal: Boolean = false,
    /** The online layer couldn't answer: "Offline: showing saved places". */
    val offline: Boolean = false,
    /** The box is empty and [groups] are Home, Work and recents, not results. */
    val suggestions: Boolean = false,
    /** The words to offer teaching for ("Didn't find it? Tell me what you meant", [TeachWords.offer]), if any. */
    val teach: String? = null,
) {
    val rows: List<SearchRow> get() = groups.flatMap { it.rows }

    companion object {
        /** Formats [outcome]'s results into rows ([from] is where distances are measured from). */
        fun rows(outcome: SearchOutcome, from: LatLng, now: Instant): List<SearchRow> = outcome.results.map {
            SearchRow(it, ResultLineFormatter.format(it.place, from, now, nearestListed = it.nearestListed))
        }

        fun of(
            outcome: SearchOutcome?,
            rows: List<SearchRow>,
            filter: SearchFilter,
            fromMapCentre: Boolean,
            suggestions: List<RowGroup> = emptyList(),
            teach: String? = null,
        ): SearchUi {
            if (outcome == null || outcome.text.isEmpty()) {
                val shown = suggestions.filter { it.rows.isNotEmpty() }
                return SearchUi(
                    text = "", filter = filter, groups = shown, total = shown.sumOf { it.rows.size },
                    fromMapCentre = fromMapCentre, noMatch = false, suggestions = true,
                )
            }
            val kept = rows.filter(filter::keeps)
            val groups = Search.group(kept.map { it.result }).map { (group, results) ->
                RowGroup(group, results.map { r -> kept.first { it.result === r } })
            }
            return SearchUi(
                text = outcome.text,
                filter = filter,
                groups = groups,
                total = kept.size,
                fromMapCentre = fromMapCentre,
                noMatch = rows.isEmpty() && !outcome.needsSignal,
                needsSignal = outcome.needsSignal,
                offline = outcome.online == OnlineStatus.UNAVAILABLE,
                teach = teach,
            )
        }
    }
}

/**
 * What the empty box lists (ADR 0006 decision 5): Home and Work (or a nudge to set them), then recents by when they
 * were last used. [from] is where distances are measured from.
 */
fun suggestionGroups(home: Place?, work: Place?, recents: List<Place>, from: LatLng, now: Instant, maxRecents: Int = MAX_RECENTS): List<RowGroup> {
    fun row(place: Place) = SearchRow(
        RankedResult(place, SearchLayer.OWN_PLACES, ResultGroup.YOUR_PLACES, exactAddress = false,
            distanceMetres = Geo.distanceMetres(from, place.point), textScore = 1.0),
        ResultLineFormatter.format(place, from, now),
    )
    fun hint(label: String) = SearchRow(
        RankedResult(Place(from, label = label, source = PlaceSource.USER), SearchLayer.OWN_PLACES, ResultGroup.YOUR_PLACES,
            exactAddress = false, distanceMetres = 0.0, textScore = 0.0),
        ResultLines("Set $label", listOf(Segment("Search for it, then Save it as $label"))),
        hint = true,
    )
    val mine = listOf(home?.let(::row) ?: hint(SavedPlacesRepository.HOME_LABEL), work?.let(::row) ?: hint(SavedPlacesRepository.WORK_LABEL))
    val skip = setOfNotNull(home?.id, work?.id)
    val recent = recents.filter { it.id !in skip }.take(maxRecents).map(::row)
    return listOf(RowGroup(ResultGroup.YOUR_PLACES, mine, heading = "Home and Work"), RowGroup(ResultGroup.PLACES, recent, heading = "Recent"))
}

/** Recents the empty box lists at most. */
const val MAX_RECENTS = 6

/**
 * The search screen's state: the box's text, the chip, and the latest results. Every keystroke reruns the local
 * layers off the main thread; once typing pauses ([PlaceSearch.ONLINE_DEBOUNCE_MS]) the online layer is asked too
 * and its answers merged in. A newer keystroke cancels an older run, and the old rows stay until the new ones are
 * ready, so typing never waits on the list.
 */
@Stable
class SearchModel(
    engine: PlaceSearch,
    scope: CoroutineScope,
    initialText: String,
    /** Where distances and "Near me" are measured from: the user, or the map centre when that's unknown. */
    val origin: LatLng,
    val fromMapCentre: Boolean,
    private val now: () -> Instant,
    /** Where results are ranked and biased around (the user while the map is around them, else the map centre). */
    private val searchPoint: LatLng = origin,
) {
    /** The engine; swapped when the user's aliases change, and used from the next keystroke. */
    var engine: PlaceSearch = engine
    var field by mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    var filter by mutableStateOf(SearchFilter.ALL)
    /** Home, Work and recents, for the empty box. */
    var suggestions by mutableStateOf<List<RowGroup>>(emptyList())
    private var outcome by mutableStateOf<SearchOutcome?>(null)
    private var rows by mutableStateOf<List<SearchRow>>(emptyList())
    /** Bumped by [refresh] to run the same text again (a word was just taught). */
    private var generation by mutableStateOf(0)
    /** Only reads addresses and links, to tell words worth teaching from addresses ([TeachWords.offer]). */
    private val reader = Search()

    val ui: SearchUi get() = SearchUi.of(outcome, rows, filter, fromMapCentre, suggestions, outcome?.let { TeachWords.offer(it, reader) })

    /** Runs the box's text again with the current [engine] (after the user's words changed). */
    fun refresh() {
        generation++
    }

    init {
        scope.launch {
            snapshotFlow { field.text to generation }.distinctUntilChanged().collectLatest { (text, _) ->
                val engine = engine
                val local = withContext(Dispatchers.Default) {
                    val t = now()
                    val o = engine.search(text, searchPoint, t)
                    o to SearchUi.rows(o, origin, t)
                }
                outcome = local.first
                rows = local.second
                if (!engine.wantsOnline(local.first)) return@collectLatest
                delay(PlaceSearch.ONLINE_DEBOUNCE_MS)
                val merged = withContext(Dispatchers.IO) {
                    val t = now()
                    val o = engine.searchWithOnline(text, searchPoint, t)
                    o to SearchUi.rows(o, origin, t)
                }
                outcome = merged.first
                rows = merged.second
            }
        }
    }

    /** The ↖ arrow: puts the row's line 1 and suburb in the box, ready for more typing. */
    fun fill(row: SearchRow) {
        val locality = row.place.address.locality?.takeIf { !row.place.isNamedPlace && it !in row.lines.line1 }
        val text = listOfNotNull(row.lines.line1, locality).joinToString(" ") + " "
        field = TextFieldValue(text, TextRange(text.length))
    }

    fun clear() {
        field = TextFieldValue("")
    }
}
