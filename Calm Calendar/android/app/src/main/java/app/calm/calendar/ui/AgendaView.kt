package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One line of a day-grouped list. */
sealed interface ListItem {
    data class Day(val date: LocalDate, val label: String) : ListItem
    data class Row(val o: Occurrence, val date: LocalDate) : ListItem
}

/**
 * Meridian's "Upcoming": the next twelve months, a letter-spaced date over each day's events.
 * Swipe an event left to delete it (with Undo) or right to duplicate it.
 */
@Composable
fun AgendaView(
    snap: Snapshot,
    today: LocalDate,
    now: LocalDateTime,
    zone: ZoneId,
    onOpen: (Occurrence) -> Unit,
    onDelete: (Occurrence) -> Unit,
    onDuplicate: (Occurrence) -> Unit,
) {
    val items = remember(snap, today) {
        val occ = Occurrences.inRange(snap.events, snap.overrides, today, today.plusYears(1), zone, snap.hiddenIds)
        val days = byDay(occ, zone)
        buildList {
            for (d in days.keys.filter { !it.isBefore(today) }.sorted()) {
                // Finished timed events of today drop off; a multi-day event shows on its first visible day only.
                val list = days.getValue(d).filter { o ->
                    val first = maxOf(o.startLocal(zone).toLocalDate(), today)
                    first == d && (o.allDay || d != today || o.endLocal(zone).isAfter(now))
                }
                if (list.isEmpty()) continue
                add(ListItem.Day(d, Fmt.eyebrow(d, today)))
                list.forEach { add(ListItem.Row(it, d)) }
            }
        }
    }
    if (items.isEmpty()) {
        EmptyState("Nothing coming up", "Events for the next twelve months show here. Tap + to add one.", Modifier.padding(top = 40.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        items(items, key = { when (it) { is ListItem.Day -> "d" + it.date; is ListItem.Row -> it.o.key + "@" + it.date } }) { item ->
            when (item) {
                is ListItem.Day -> Eyebrow(item.label, Modifier.padding(start = 20.dp, top = 18.dp, bottom = 4.dp))
                is ListItem.Row -> SwipeRow(item.o, onDelete = { onDelete(item.o) }, onDuplicate = { onDuplicate(item.o) }) {
                    BarRow(
                        item.o.title.ifBlank { "Untitled" }, agendaSubtitle(item.o, item.date, zone), snap.colourOf(item.o.calendarId),
                        Modifier.background(M.colors.background),
                    ) { onOpen(item.o) }
                }
            }
        }
    }
}

/** "All day", "09:00 – 10:00 · Cafe Rosa", "Fri 25 – Sun 27 Dec · All day". */
fun agendaSubtitle(o: Occurrence, day: LocalDate, zone: ZoneId): String {
    val days = o.days(zone)
    val time = if (days.size > 1) {
        val a = days.first(); val b = days.last()
        val range = if (a.month == b.month) "${Fmt.dow(a)} ${a.dayOfMonth} – ${Fmt.dow(b)} ${b.dayOfMonth} ${Fmt.mon(b)}"
        else "${Fmt.dow(a)} ${a.dayOfMonth} ${Fmt.mon(a)} – ${Fmt.dow(b)} ${b.dayOfMonth} ${Fmt.mon(b)}"
        if (o.allDay) "$range · All day" else "$range · ${Fmt.hm(o.startLocal(zone))} – ${Fmt.hm(o.endLocal(zone))}"
    } else Fmt.rowTime(o, day, zone)
    return time + if (o.location.isNotBlank()) " · ${o.location}" else ""
}

/** Swipe left = delete, right = duplicate; the row springs back and the change shows a snackbar. */
@Composable
fun SwipeRow(o: Occurrence, onDelete: () -> Unit, onDuplicate: () -> Unit, content: @Composable () -> Unit) {
    val c = M.colors
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val dir = state.dismissDirection
            val delete = dir == SwipeToDismissBoxValue.EndToStart
            Row(
                Modifier.fillMaxSize().background(if (delete) c.danger.copy(alpha = 0.22f) else c.segmentActive).padding(horizontal = 24.dp),
                horizontalArrangement = if (delete) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dir != SwipeToDismissBoxValue.Settled) {
                    Icon(if (delete) Ic.TRASH else Ic.COPY, if (delete) c.danger else c.accentText)
                    Spacer(Modifier.width(10.dp))
                    Text(if (delete) "Delete" else "Duplicate", style = M.type.button.copy(color = if (delete) c.danger else c.accentText))
                }
            }
        },
        onDismiss = { v ->
            when (v) {
                SwipeToDismissBoxValue.EndToStart -> onDelete()
                SwipeToDismissBoxValue.StartToEnd -> onDuplicate()
                else -> {}
            }
            scope.launch { state.reset() }
        },
    ) { Box { content() } }
}
