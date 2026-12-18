package app.calm.calendar.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private const val MONTH_PAGES = 2400
private const val MONTH_BASE = MONTH_PAGES / 2

/** Occurrences per viewer-local day (all-day and long ones first). */
fun byDay(occ: List<Occurrence>, zone: ZoneId): Map<LocalDate, List<Occurrence>> {
    val out = HashMap<LocalDate, MutableList<Occurrence>>()
    for (o in occ) for (d in o.days(zone)) out.getOrPut(d) { ArrayList() }.add(o)
    return out.mapValues { (_, l) ->
        l.sortedWith(compareBy<Occurrence>({ !it.allDay }, { -it.days(zone).size }, { it.start.epochSeconds() }, { it.title }))
    }
}

/**
 * Meridian's month: a 6-week grid (optional week numbers down the side) with filled pills,
 * today in peach, the selected day raised; the selected day's events listed underneath.
 * Swipe sideways for other months. Tap a day to select it, tap it again (or long-press) to add.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MonthView(
    snap: Snapshot,
    today: LocalDate,
    selected: LocalDate,
    zone: ZoneId,
    weekNumbers: Boolean,
    onSelect: (LocalDate) -> Unit,
    onCreate: (LocalDate) -> Unit,
    onOpen: (Occurrence) -> Unit,
) {
    val c = M.colors
    val baseMonth = remember { YearMonth.from(today) }
    fun monthOf(page: Int): YearMonth = baseMonth.plusMonths((page - MONTH_BASE).toLong())
    fun pageOf(d: LocalDate) = MONTH_BASE + ChronoUnit.MONTHS.between(baseMonth, YearMonth.from(d)).toInt()
    val pager = rememberPagerState(initialPage = pageOf(selected)) { MONTH_PAGES }
    val shown = LocalShownMonth.current

    // Selected date moved elsewhere (Today, Go to date): bring its month into view.
    LaunchedEffect(selected) {
        val p = pageOf(selected)
        if (p != pager.currentPage) {
            if (kotlin.math.abs(p - pager.currentPage) <= 2) pager.animateScrollToPage(p) else pager.scrollToPage(p)
        }
    }
    // Swiped to another month: select today there, else its first day.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p ->
            val ym = monthOf(p)
            if (YearMonth.from(selected) != ym) onSelect(if (YearMonth.from(today) == ym) today else ym.atDay(1))
        }
    }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { shown?.value = monthOf(it).atDay(1) } }

    val monday = snap.weekStartMonday
    Column(Modifier.fillMaxSize()) {
        // Weekday names.
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
            if (weekNumbers) Spacer(Modifier.width(26.dp))
            val first = Fmt.weekStart(today, monday)
            for (i in 0..6) Text(
                Fmt.dow(first.plusDays(i.toLong())), style = M.type.caption.copy(fontSize = 13.sp),
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().height(408.dp), beyondViewportPageCount = 1) { page ->
            MonthGrid(snap, monthOf(page), today, selected, zone, monday, weekNumbers, onSelect, onCreate)
        }
        Hairline(Modifier.padding(top = 4.dp))
        // The selected day's events.
        val dayOcc = remember(snap, selected) {
            Occurrences.inRange(snap.events, snap.overrides, selected, selected.plusDays(1), zone, snap.hiddenIds)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                Eyebrow(Fmt.eyebrow(selected, today), Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp))
            }
            items(dayOcc, key = { it.key }) { o ->
                BarRow(o.title, Fmt.rowTime(o, selected, zone) + if (o.location.isNotBlank()) " · ${o.location}" else "",
                    snap.colourOf(o.calendarId), onClick = { onOpen(o) })
            }
            if (dayOcc.isEmpty()) item {
                Text(
                    "Nothing planned. Tap + to add an event.", style = M.type.small,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonthGrid(
    snap: Snapshot, ym: YearMonth, today: LocalDate, selected: LocalDate, zone: ZoneId, monday: Boolean, weekNumbers: Boolean,
    onSelect: (LocalDate) -> Unit, onCreate: (LocalDate) -> Unit,
) {
    val c = M.colors
    val start = Fmt.weekStart(ym.atDay(1), monday)
    val days = remember(snap, ym, monday) {
        byDay(Occurrences.inRange(snap.events, snap.overrides, start, start.plusDays(42), zone, snap.hiddenIds), zone)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
        for (w in 0 until 6) {
            val rowStart = start.plusWeeks(w.toLong())
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (weekNumbers) Box(Modifier.width(26.dp).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        Fmt.isoWeek(if (monday) rowStart else rowStart.plusDays(1)).toString(),
                        style = M.type.caption.copy(fontSize = 11.sp), modifier = Modifier.padding(start = 4.dp),
                    )
                }
                for (i in 0..6) {
                    val d = rowStart.plusDays(i.toLong())
                    DayCell(
                        d, inMonth = YearMonth.from(d) == ym, today = d == today, selected = d == selected,
                        occ = days[d].orEmpty(), snap = snap, modifier = Modifier.weight(1f).fillMaxHeight(),
                        onClick = { if (d == selected) onCreate(d) else onSelect(d) },
                        onLongClick = { onSelect(d); onCreate(d) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayCell(
    d: LocalDate, inMonth: Boolean, today: Boolean, selected: Boolean, occ: List<Occurrence>, snap: Snapshot,
    modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val c = M.colors
    val shape = RoundedCornerShape(10.dp)
    BoxWithConstraints(
        modifier.padding(1.dp).clip(shape).background(if (selected) c.surface else c.background)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onClickLabel = "Select", onLongClickLabel = "New event")
            .semantics { contentDescription = "${Fmt.short(d, d)}, ${occ.size} event${if (occ.size == 1) "" else "s"}" },
    ) {
        val pillH = 14.dp
        val room = ((maxHeight - 32.dp) / (pillH + 2.dp)).toInt().coerceAtLeast(0)
        val shown = minOf(occ.size, room)
        val more = occ.size - shown
        if (more > 0) Text(
            "+$more", style = M.type.caption.copy(fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp),
        )
        Column(Modifier.fillMaxSize().padding(top = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val numberColour = when {
                today && selected -> c.accentInk
                today -> c.accentText
                !inMonth -> c.faint
                else -> c.ink
            }
            Box(
                Modifier.size(27.dp).let {
                    when {
                        today && selected -> it.background(c.accent, CircleShape)
                        today -> it.border(1.5.dp, c.accent, CircleShape)
                        else -> it
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    d.dayOfMonth.toString(),
                    style = M.type.body.copy(fontSize = 15.sp, color = numberColour, fontWeight = if (today) FontWeight.Bold else FontWeight.Medium),
                )
            }
            Spacer(Modifier.height(2.dp))
            for (o in occ.take(shown)) {
                val fill = snap.colourOf(o.calendarId).let { if (inMonth) it else it.copy(alpha = 0.55f) }
                Box(
                    Modifier.padding(horizontal = 2.dp, vertical = 1.dp).fillMaxWidth().height(pillH)
                        .clip(RoundedCornerShape(4.dp)).background(fill).padding(horizontal = 3.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        o.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                        style = M.type.caption.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = inkOn(fill.copy(alpha = 1f))),
                    )
                }
            }
        }
    }
}
