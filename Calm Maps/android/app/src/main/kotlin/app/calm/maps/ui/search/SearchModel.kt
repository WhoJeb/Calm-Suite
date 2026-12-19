package app.calm.maps.ui.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.RankedResult
import app.calm.maps.core.search.ResultGroup
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.ResultLines
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.data.search.SearchOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/** One result row: the ranked result and the lines `:core` formatted for it. */
data class SearchRow(val result: RankedResult, val lines: ResultLines) {
    val place: Place get() = result.place
    val group: ResultGroup get() = result.group
    val distanceMetres: Double get() = result.distanceMetres
}

/** A group header and its rows, in rank order. */
data class RowGroup(val group: ResultGroup, val rows: List<SearchRow>) {
    /** `Place` / `Places`, `Address` / `Addresses`, `Your place` / `Your places`, as mockup 02 labels them. */
    val title: String
        get() = when (group) {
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
) {
    val rows: List<SearchRow> get() = groups.flatMap { it.rows }

    companion object {
        /** Formats [outcome]'s results into rows ([from] is where distances are measured from). */
        fun rows(outcome: SearchOutcome, from: LatLng, now: Instant): List<SearchRow> = outcome.results.map {
            SearchRow(it, ResultLineFormatter.format(it.place, from, now, nearestListed = it.nearestListed))
        }

        fun of(outcome: SearchOutcome?, rows: List<SearchRow>, filter: SearchFilter, fromMapCentre: Boolean): SearchUi {
            val kept = rows.filter(filter::keeps)
            val groups = Search.group(kept.map { it.result }).map { (group, results) ->
                RowGroup(group, results.map { r -> kept.first { it.result === r } })
            }
            return SearchUi(
                text = outcome?.text.orEmpty(),
                filter = filter,
                groups = groups,
                total = kept.size,
                fromMapCentre = fromMapCentre,
                noMatch = outcome != null && outcome.text.isNotEmpty() && rows.isEmpty() && !outcome.needsSignal,
                needsSignal = outcome?.needsSignal == true,
            )
        }
    }
}

/**
 * The search screen's state: the box's text, the chip, and the latest results. Every keystroke reruns the search
 * off the main thread; a newer keystroke cancels an older run, and the old rows stay until the new ones are ready,
 * so typing never waits on the list.
 */
@Stable
class SearchModel(
    private val engine: PlaceSearch,
    scope: CoroutineScope,
    initialText: String,
    /** Where distances and "Near me" are measured from: the user, or the map centre until location exists. */
    val origin: LatLng,
    val fromMapCentre: Boolean,
    private val now: () -> Instant,
) {
    var field by mutableStateOf(TextFieldValue(initialText, TextRange(initialText.length)))
    var filter by mutableStateOf(SearchFilter.ALL)
    private var outcome by mutableStateOf<SearchOutcome?>(null)
    private var rows by mutableStateOf<List<SearchRow>>(emptyList())

    val ui: SearchUi get() = SearchUi.of(outcome, rows, filter, fromMapCentre)

    init {
        scope.launch {
            snapshotFlow { field.text }.distinctUntilChanged().collectLatest { text ->
                val (found, formatted) = withContext(Dispatchers.Default) {
                    val t = now()
                    val o = engine.search(text, origin, t)
                    o to SearchUi.rows(o, origin, t)
                }
                outcome = found
                rows = formatted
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
