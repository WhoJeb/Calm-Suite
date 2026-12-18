package app.calm.calendar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val GRID_PAGES = 20000
private const val GRID_BASE = GRID_PAGES / 2

/** One timed occurrence placed in a day column: minutes from midnight, and its side-by-side lane. */
data class Placed(val o: Occurrence, val startMin: Int, val endMin: Int, val col: Int, val cols: Int)

/**
 * Lay out the timed occurrences of [day]: each clipped to the day, overlapping ones side by side
 * (a cluster of overlaps shares its columns). Pure.
 */
fun layoutDay(occ: List<Occurrence>, day: LocalDate, zone: ZoneId): List<Placed> {
    val dayStart = day.atStartOfDay()
    val dayEnd = day.plusDays(1).atStartOfDay()
    data class Item(val o: Occurrence, val s: Int, val e: Int)
    val items = occ.filter { !it.allDay }.mapNotNull { o ->
        val s = maxOf(o.startLocal(zone), dayStart)
        val e = minOf(o.endLocal(zone), dayEnd)
        if (s.isAfter(e) || (s == e && s != o.startLocal(zone)) || !s.isBefore(dayEnd)) return@mapNotNull null
        val sm = ChronoUnit.MINUTES.between(dayStart, s).toInt()
        val em = ChronoUnit.MINUTES.between(dayStart, e).toInt()
        Item(o, sm, maxOf(em, sm + 20).coerceAtMost(24 * 60).let { if (it <= sm) sm + 1 else it })
    }.sortedWith(compareBy<Item>({ it.s }, { -(it.e - it.s) }, { it.o.title }))
    val out = ArrayList<Placed>()
    var cluster = ArrayList<Pair<Item, Int>>()
    val colEnds = ArrayList<Int>()
    var clusterEnd = -1
    fun flush() {
        val n = colEnds.size.coerceAtLeast(1)
        for ((it, col) in cluster) out += Placed(it.o, it.s, it.e, col, n)
        cluster = ArrayList(); colEnds.clear(); clusterEnd = -1
    }
    for (it in items) {
        if (cluster.isNotEmpty() && it.s >= clusterEnd) flush()
        var col = colEnds.indexOfFirst { end -> end <= it.s }
        if (col < 0) { col = colEnds.size; colEnds += it.e } else colEnds[col] = it.e
        cluster += it to col
        clusterEnd = maxOf(clusterEnd, it.e)
    }
    flush()
    return out
}

/**
 * Week (7 columns) and Day (1 column) in Meridian's layout: a date header, an all-day lane,
 * then the hours with a teal now line. Swipe sideways for other weeks or days; tap an empty
 * time to add an event there; long-press an event and drag to move it; pinch to make hours
 * taller or shorter.
 */
@Composable
fun TimeGridView(
    days: Int,
    snap: Snapshot,
    now: LocalDateTime,
    selected: LocalDate,
    zone: ZoneId,
    prefs: UiPrefs,
    onSelect: (LocalDate) -> Unit,
    onDayHeader: (LocalDate) -> Unit,
    onCreateAt: (LocalDate, LocalTime?, Boolean) -> Unit,
    onOpen: (Occurrence) -> Unit,
    onMove: (Occurrence, Long, Long) -> Unit,
) {
    val monday = snap.weekStartMonday
    val today = now.toLocalDate()
    val base = remember(days, monday) { if (days == 7) Fmt.weekStart(today, monday) else today }
    fun firstDay(page: Int): LocalDate = base.plusDays((page - GRID_BASE).toLong() * days)
    fun pageOf(d: LocalDate): Int = GRID_BASE + (ChronoUnit.DAYS.between(base, if (days == 7) Fmt.weekStart(d, monday) else d) / days).toInt()
    val pager = rememberPagerState(initialPage = pageOf(selected)) { GRID_PAGES }

    LaunchedEffect(selected, days, monday) {
        val p = pageOf(selected)
        if (p != pager.currentPage) {
            if (kotlin.math.abs(p - pager.currentPage) <= 2) pager.animateScrollToPage(p) else pager.scrollToPage(p)
        }
    }
    LaunchedEffect(pager, days, monday) {
        snapshotFlow { pager.settledPage }.collect { p ->
            val first = firstDay(p)
            if (pageOf(selected) != p) {
                onSelect(if (days == 7) first.plusDays(ChronoUnit.DAYS.between(Fmt.weekStart(selected, monday), selected)) else first)
            }
        }
    }

    val shared = remember { mutableIntStateOf(-1) }
    var hourH by remember { mutableFloatStateOf(prefs.hourHeight) }
    val second = prefs.secondZone?.let { runCatching { ZoneId.of(it) }.getOrNull() }?.takeIf { it.rules != zone.rules || it.id != zone.id }

    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { it }) { page ->
        val dates = (0 until days).map { firstDay(page).plusDays(it.toLong()) }
        GridPage(
            dates, snap, now, zone, second, hourH.dp, pager, page, shared,
            onDayHeader = onDayHeader, onCreateAt = onCreateAt, onOpen = onOpen, onMove = onMove,
            onZoom = { z -> hourH = (hourH * z).coerceIn(UiPrefs.MIN_HOUR, UiPrefs.MAX_HOUR) },
            onZoomEnd = { prefs.updateHourHeight(hourH) },
        )
    }
}

@Composable
private fun GridPage(
    dates: List<LocalDate>,
    snap: Snapshot,
    now: LocalDateTime,
    zone: ZoneId,
    second: ZoneId?,
    hourH: Dp,
    pager: PagerState,
    page: Int,
    shared: MutableIntState,
    onDayHeader: (LocalDate) -> Unit,
    onCreateAt: (LocalDate, LocalTime?, Boolean) -> Unit,
    onOpen: (Occurrence) -> Unit,
    onMove: (Occurrence, Long, Long) -> Unit,
    onZoom: (Float) -> Unit,
    onZoomEnd: () -> Unit,
) {
    val c = M.colors
    val today = now.toLocalDate()
    val week = dates.size > 1
    val gutter = if (second != null) 86.dp else 50.dp
    val occ = remember(snap, dates.first(), dates.size) {
        Occurrences.inRange(snap.events, snap.overrides, dates.first(), dates.last().plusDays(1), zone, snap.hiddenIds)
    }
    val perDay = remember(occ) { byDay(occ, zone) }
    val density = LocalDensity.current
    val hourPx = with(density) { hourH.toPx() }

    // Keep every page at the same scroll position as the one in view.
    val scroll = rememberScrollState(shared.intValue.coerceAtLeast(0))
    val isCurrent = pager.currentPage == page
    LaunchedEffect(isCurrent) {
        if (isCurrent) {
            if (shared.intValue < 0) {
                val startHour = if (today in dates) (now.hour - 1).coerceIn(0, 16) else 7
                scroll.scrollTo((startHour * hourPx).roundToInt())
            }
            snapshotFlow { scroll.value }.collect { shared.intValue = it }
        } else {
            snapshotFlow { shared.intValue }.collect { if (it >= 0 && it != scroll.value) scroll.scrollTo(it) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Date header.
        Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.width(gutter), contentAlignment = Alignment.BottomCenter) {
                if (second != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    Text(Fmt.city(second.id).take(3).uppercase(), style = M.type.caption.copy(fontSize = 10.sp, color = c.faint),
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    Text(Fmt.city(zone.id).take(3).uppercase(), style = M.type.caption.copy(fontSize = 10.sp),
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
            }
            for (d in dates) {
                val isToday = d == today
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .let { if (week) it.clickable(onClickLabel = "Open day") { onDayHeader(d) } else it }
                        .semantics { contentDescription = Fmt.short(d, today) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (week) Fmt.dow(d).take(1) else Fmt.dow(d).uppercase(),
                        style = M.type.eyebrow.copy(color = if (isToday) c.accentText else c.ink2, letterSpacing = if (week) 0.sp else M.type.eyebrow.letterSpacing),
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.size(34.dp).let { if (isToday) it.background(c.accent, CircleShape) else it },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(d.dayOfMonth.toString(), style = M.type.rowTitle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold,
                            color = if (isToday) c.accentInk else c.ink))
                    }
                }
            }
        }
        // All-day lane.
        val allDay = dates.map { d -> perDay[d].orEmpty().filter { it.allDay } }
        if (allDay.any { it.isNotEmpty() }) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Text("all day", style = M.type.caption.copy(fontSize = 11.sp), textAlign = TextAlign.End,
                    modifier = Modifier.width(gutter).padding(end = 6.dp, top = 4.dp))
                for ((i, list) in allDay.withIndex()) {
                    val d = dates[i]
                    Column(
                        Modifier.weight(1f).heightIn(min = 24.dp).clickable(onClickLabel = "New all-day event") { onCreateAt(d, null, true) },
                    ) {
                        val max = if (week) 2 else 3
                        val shown = if (list.size > max) list.take(max - 1) else list
                        for (o in shown) AllDayPill(o, snap, week) { onOpen(o) }
                        if (list.size > shown.size) Text(
                            "+${list.size - shown.size}", style = M.type.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(start = 4.dp, top = 1.dp),
                        )
                    }
                }
            }
        }
        Hairline()
        // Hours.
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var zoomed = false
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.none { it.pressed }) break
                            if (ev.changes.count { it.pressed } >= 2) {
                                val z = ev.calculateZoom()
                                if (z != 1f) { onZoom(z); zoomed = true }
                                ev.changes.forEach { it.consume() }
                            }
                        }
                        if (zoomed) onZoomEnd()
                    }
                }
                .verticalScroll(scroll),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(hourH * 24 + 8.dp)) {
                val colW = (maxWidth - gutter) / dates.size
                val colPx = with(density) { colW.toPx() }
                val gutterPx = with(density) { gutter.toPx() }
                val topPad = 4.dp
                val topPx = with(density) { topPad.toPx() }
                // Lines.
                Canvas(Modifier.fillMaxSize()
                    .pointerInput(dates.first(), dates.size, hourPx, colPx) {
                        detectTapGestures { p ->
                            if (p.x < gutterPx) return@detectTapGestures
                            val i = ((p.x - gutterPx) / colPx).toInt().coerceIn(0, dates.size - 1)
                            val minutes = (((p.y - topPx) / hourPx) * 60).toInt().coerceIn(0, 24 * 60 - 30)
                            onCreateAt(dates[i], LocalTime.of(minutes / 60, (minutes % 60) / 30 * 30), false)
                        }
                    },
                ) {
                    val w = size.width
                    for (h in 0..24) {
                        val y = topPx + h * hourPx
                        drawLine(c.hairline, Offset(gutterPx - 6f, y), Offset(w, y), 1f)
                        if (h < 24) drawLine(c.gridLine, Offset(gutterPx, y + hourPx / 2), Offset(w, y + hourPx / 2), 1f)
                    }
                    for (i in 0..dates.size - 1) {
                        val x = gutterPx + i * colPx
                        drawLine(c.hairline, Offset(x, topPx), Offset(x, size.height), 1f)
                    }
                }
                // Hour labels (and the second time zone's).
                for (h in 1..23) {
                    Row(Modifier.offset(y = topPad + hourH * h - 8.dp).width(gutter).padding(end = 6.dp)) {
                        if (second != null) {
                            val t = dates.first().atTime(h, 0).atZone(zone).withZoneSameInstant(second).toLocalTime()
                            Text(Fmt.hm(t), style = M.type.caption.copy(fontSize = 11.sp, color = c.faint), textAlign = TextAlign.End,
                                modifier = Modifier.weight(1f))
                        }
                        Text("%02d:00".format(h), style = M.type.caption.copy(fontSize = 11.sp), textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    }
                }
                // Events.
                for ((i, d) in dates.withIndex()) {
                    for (p in layoutDay(perDay[d].orEmpty(), d, zone)) {
                        androidx.compose.runtime.key(p.o.key, d) {
                            EventBlock(
                                p, snap, x = gutter + colW * i, colW = colW, hourH = hourH, top = topPad, week = week,
                                hourPx = hourPx, colPx = colPx, canMoveDays = week,
                                onOpen = { onOpen(p.o) }, onMove = { dd, mm -> onMove(p.o, dd, mm) },
                            )
                        }
                    }
                }
                // Now line.
                val ti = dates.indexOf(today)
                if (ti >= 0) {
                    val y = topPad + hourH * ((now.hour * 60 + now.minute) / 60f)
                    Box(Modifier.offset(x = gutter + colW * ti, y = y - 1.dp).width(colW).height(2.dp).background(c.now).zIndex(2f))
                    Box(Modifier.offset(x = gutter + colW * ti - 4.5.dp, y = y - 4.5.dp).size(9.dp).background(c.now, CircleShape).zIndex(2f))
                }
            }
        }
    }
}

@Composable
private fun AllDayPill(o: Occurrence, snap: Snapshot, week: Boolean, onClick: () -> Unit) {
    val fill = snap.colourOf(o.calendarId)
    Box(
        Modifier.padding(horizontal = 2.dp, vertical = 1.dp).fillMaxWidth().height(if (week) 22.dp else 26.dp)
            .clip(RoundedCornerShape(6.dp)).background(fill).clickable(onClick = onClick).padding(horizontal = 5.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            o.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = M.type.caption.copy(fontSize = if (week) 11.sp else 13.sp, fontWeight = FontWeight.Bold, color = inkOn(fill)),
        )
    }
}

@Composable
private fun EventBlock(
    p: Placed, snap: Snapshot, x: Dp, colW: Dp, hourH: Dp, top: Dp, week: Boolean, hourPx: Float, colPx: Float,
    canMoveDays: Boolean, onOpen: () -> Unit, onMove: (Long, Long) -> Unit,
) {
    val fill = snap.colourOf(p.o.calendarId)
    val ink = inkOn(fill)
    val haptics = LocalHapticFeedback.current
    var drag by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val laneW = colW / p.cols
    val y = top + hourH * (p.startMin / 60f)
    val h = maxOf(hourH * ((p.endMin - p.startMin) / 60f) - 2.dp, 18.dp)
    val deltaMin = (drag.y / hourPx * 4).roundToLong() * 15
    val deltaDays = if (canMoveDays) (drag.x / colPx).roundToLong() else 0L
    Box(
        Modifier.offset(x = x + laneW * p.col + 1.dp, y = y + 1.dp).width(laneW - 2.dp).height(h)
            .zIndex(if (dragging) 3f else 1f)
            .graphicsLayer {
                translationX = if (canMoveDays) drag.x else 0f
                translationY = drag.y
                alpha = if (dragging) 0.88f else 1f
                shadowElevation = if (dragging) 12f else 0f
            }
            .clip(RoundedCornerShape(7.dp)).background(fill)
            .pointerInput(p.o.key) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { dragging = true; haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragEnd = {
                        val dm = (drag.y / hourPx * 4).roundToLong() * 15
                        val dd = if (canMoveDays) (drag.x / colPx).roundToLong() else 0L
                        dragging = false; drag = Offset.Zero
                        if (dm != 0L || dd != 0L) onMove(dd, dm)
                    },
                    onDragCancel = { dragging = false; drag = Offset.Zero },
                    onDrag = { change, amount -> change.consume(); drag += amount },
                )
            }
            .clickable(onClickLabel = "Open event", onClick = onOpen)
            .padding(horizontal = if (week) 4.dp else 8.dp, vertical = 3.dp),
    ) {
        Column {
            val start = p.o.startLocal(ZoneId.systemDefault())
            if (dragging) {
                val t = start.plusMinutes(deltaMin)
                Text(
                    (if (deltaDays != 0L) Fmt.dow(t.toLocalDate().plusDays(deltaDays)) + " " else "") + Fmt.hm(t),
                    style = M.type.caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ink),
                )
            }
            Text(
                p.o.title.ifBlank { "Untitled" }, maxLines = if (h > 40.dp) 3 else 1, overflow = TextOverflow.Ellipsis,
                style = M.type.caption.copy(fontSize = if (week) 11.sp else 14.sp, lineHeight = if (week) 13.sp else 17.sp,
                    fontWeight = FontWeight.Bold, color = ink),
            )
            if (!week && h > 38.dp) {
                val end = p.o.endLocal(ZoneId.systemDefault())
                Text(
                    "${Fmt.hm(start)} – ${Fmt.hm(end)}" + if (p.o.location.isNotBlank()) " · ${p.o.location}" else "",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = M.type.caption.copy(fontSize = 12.sp, color = ink.copy(alpha = 0.8f)),
                )
            }
        }
    }
}
