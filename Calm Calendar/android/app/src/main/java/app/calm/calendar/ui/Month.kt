package app.calm.calendar.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Paper month: hairline-separated weeks, Literata numbers, "glyph Title" lines, "+N". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MonthScreen(
    snap: Snapshot,
    today: LocalDate,
    initial: LocalDate,
    onDay: (LocalDate) -> Unit,
    onLongDay: (LocalDate) -> Unit,
    onTitle: () -> Unit,
    onVisibleMonth: (LocalDate) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val base = remember(today) { YearMonth.from(today).minusMonths(24) }
    val pages = 24 + 36
    val pager = rememberPagerState(initialPage = ChronoUnit.MONTHS.between(base, YearMonth.from(initial)).toInt().coerceIn(0, pages - 1)) { pages }
    val current = base.plusMonths(pager.currentPage.toLong())
    LaunchedEffect(pager.settledPage) {
        val ym = base.plusMonths(pager.settledPage.toLong())
        if (YearMonth.from(initial) != ym) onVisibleMonth(if (ym == YearMonth.from(today)) today else ym.atDay(1))
    }
    Column(Modifier.fillMaxSize()) {
        Header(monthTitle(current.atDay(1)), "Back to agenda", onTitle, onSearch, onSettings)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            val ws = weekStartOf(today, snap.weekStartMonday)
            for (i in 0..6) Text(
                ws.plusDays(i.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()).take(3),
                style = Calm.type.caption, modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
        }
        Hairline()
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            MonthGrid(snap, base.plusMonths(page.toLong()), today, zone, onDay, onLongDay)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MonthGrid(snap: Snapshot, ym: YearMonth, today: LocalDate, zone: ZoneId, onDay: (LocalDate) -> Unit, onLongDay: (LocalDate) -> Unit) {
    val start = weekStartOf(ym.atDay(1), snap.weekStartMonday)
    val weeks = ((ChronoUnit.DAYS.between(start, ym.atEndOfMonth()) / 7) + 1).toInt()
    val byDay = remember(snap, ym) {
        groupByDay(Occurrences.inRange(snap.events, snap.overrides, start, start.plusWeeks(weeks.toLong()), zone, snap.hiddenIds), zone)
    }
    Column(Modifier.fillMaxSize().padding(bottom = 88.dp)) {
        for (w in 0 until weeks) {
            Row(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp)) {
                for (i in 0..6) {
                    val d = start.plusDays(w * 7L + i)
                    DayBox(d, ym, today, byDay[d].orEmpty(), Modifier.weight(1f).fillMaxHeight(), onDay, onLongDay)
                }
            }
            Hairline()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DayBox(
    d: LocalDate, ym: YearMonth, today: LocalDate, occ: List<Occurrence>, modifier: Modifier,
    onDay: (LocalDate) -> Unit, onLongDay: (LocalDate) -> Unit,
) {
    val c = Calm.colors
    val inMonth = YearMonth.from(d) == ym
    val snap = LocalSnapshot.current
    Column(
        modifier.combinedClickable(onClick = { onDay(d) }, onLongClick = { onLongDay(d) })
            .padding(top = 4.dp, start = 2.dp, end = 2.dp),
    ) {
        val isToday = d == today
        val fill = c.todayFill
        Box(
            Modifier.size(30.dp).then(
                when {
                    !isToday -> Modifier
                    fill != null -> Modifier.background(fill, CircleShape) // Daylight: a filled sun-amber disc
                    else -> Modifier.border(2.dp, c.accent, CircleShape)
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                d.dayOfMonth.toString(),
                style = Calm.type.date.copy(
                    fontSize = 16.sp,
                    color = when {
                        isToday && fill != null -> c.todayInk
                        inMonth -> c.ink
                        else -> c.ink2.copy(alpha = 0.6f)
                    },
                    fontWeight = if (isToday && fill != null) FontWeight.Bold else Calm.type.date.fontWeight,
                ),
            )
        }
        val small = Calm.type.caption.copy(color = if (inMonth) c.ink else c.ink2, fontSize = 12.sp, lineHeight = 15.sp)
        val max = 3
        val shown = occ.take(if (occ.size > max) max - 1 else max)
        for (o in shown) {
            if (o.allDay && c.cards) {
                // Daylight: a small rounded chip.
                Text(
                    glyphTitle(snap?.calendar(o.calendarId), o.title), style = small, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false,
                    modifier = Modifier.padding(vertical = 1.dp).fillMaxWidth().background(c.band, RoundedCornerShape(4.dp)).padding(horizontal = 3.dp),
                )
            } else if (o.allDay) {
                // Ruled banner: hairlines above and below.
                Column(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.ink2))
                    Text(o.title, style = small, maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.background(c.band).fillMaxWidth().padding(horizontal = 2.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.ink2))
                }
            } else {
                if (c.colouredGlyphs) Text(
                    glyphTitle(snap?.calendar(o.calendarId), o.title),
                    style = small, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false,
                ) else Text(
                    (snap?.calendar(o.calendarId)?.glyph ?: "●") + " " + o.title,
                    style = small, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false,
                )
            }
        }
        if (occ.size > shown.size) Text("+${occ.size - shown.size}", style = small.copy(color = c.ink2))
    }
}
