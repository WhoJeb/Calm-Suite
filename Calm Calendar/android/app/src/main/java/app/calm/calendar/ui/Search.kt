package app.calm.calendar.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId

/** Upcoming and past occurrences matching [q] (title, place, notes), from two years back to two ahead. */
fun searchOccurrences(snap: Snapshot, q: String, today: LocalDate, zone: ZoneId, limit: Int = 150): Pair<List<Occurrence>, List<Occurrence>> {
    val needle = q.trim()
    if (needle.isEmpty()) return emptyList<Occurrence>() to emptyList()
    fun hit(s: String?) = s != null && s.contains(needle, ignoreCase = true)
    val ids = snap.events.filter { it.isLive() && (hit(it.title) || hit(it.location) || hit(it.description)) }.map { it.id }.toMutableSet()
    snap.overrides.filter { it.isLive() && (hit(it.title) || hit(it.location) || hit(it.description)) }.forEach { ids += it.eventId }
    val pool = snap.events.filter { it.id in ids }
    val all = Occurrences.inRange(pool, snap.overrides, today.minusYears(2), today.plusYears(2), zone, snap.hiddenIds)
        .filter { hit(it.title) || hit(it.location) || hit(it.description) }
    val (up, past) = all.partition { it.days(zone).last() >= today }
    return up.sortedBy { it.start.epochSeconds() }.take(limit) to past.sortedByDescending { it.start.epochSeconds() }.take(limit)
}

/** Meridian's search: the query in the top bar, results under day labels, upcoming first, then past. */
@Composable
fun SearchPage(snap: Snapshot, today: LocalDate, zone: ZoneId, onBack: () -> Unit, onOpen: (Occurrence) -> Unit) {
    val c = M.colors
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
    val (up, past) = remember(q, snap) { searchOccurrences(snap, q, today, zone) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 6.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.BACK, "Back", onClick = onBack)
            Spacer(Modifier.width(12.dp))
            PlainField(
                q, { q = it }, "Search events", Modifier.weight(1f).focusRequester(focus),
                style = M.type.body.copy(fontSize = 18.sp), keyboard = KeyboardOptions(imeAction = ImeAction.Search),
            )
            if (q.isNotEmpty()) IconBtn(Ic.CLOSE, "Clear", tint = c.ink2, size = 20.dp) { q = "" }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            if (q.isBlank()) item {
                EmptyState("Search your calendars", "Titles, places and notes, in every calendar you can see.", Modifier.padding(top = 24.dp))
            } else if (up.isEmpty() && past.isEmpty()) item {
                EmptyState("No matches", "Nothing in the two years either side of today.", Modifier.padding(top = 24.dp))
            }
            section(up, if (past.isNotEmpty() && up.isNotEmpty()) "Upcoming" else null, snap, today, zone, onOpen)
            section(past, if (past.isNotEmpty()) "Past" else null, snap, today, zone, onOpen, faded = true)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    list: List<Occurrence>, heading: String?, snap: Snapshot, today: LocalDate, zone: ZoneId, onOpen: (Occurrence) -> Unit, faded: Boolean = false,
) {
    if (list.isEmpty()) return
    if (heading != null) item(key = "h$heading") {
        Eyebrow(heading, Modifier.padding(start = 20.dp, top = 22.dp, bottom = 2.dp), color = M.colors.accentText)
    }
    var last: LocalDate? = null
    val rows = ArrayList<Pair<LocalDate?, Occurrence>>()
    for (o in list) {
        val d = o.startLocal(zone).toLocalDate()
        rows += (if (d != last) d else null) to o
        last = d
    }
    items(rows, key = { (heading ?: "") + it.second.key }) { (day, o) ->
        Column {
            if (day != null) Eyebrow(Fmt.eyebrow(day, today), Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp))
            val d = o.startLocal(zone).toLocalDate()
            BarRow(
                o.title.ifBlank { "Untitled" }, agendaSubtitle(o, d, zone), snap.colourOf(o.calendarId), faded = faded,
            ) { onOpen(o) }
        }
    }
}
