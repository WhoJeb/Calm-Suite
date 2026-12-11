package app.calm.calendar.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

const val PAST_DAYS = 120L
const val FUTURE_DAYS = 500L

fun weekStartOf(d: LocalDate, monday: Boolean): LocalDate =
    d.with(TemporalAdjusters.previousOrSame(if (monday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY))

fun monthTitle(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + d.year

fun hhmm(t: LocalDateTime) = "%02d:%02d".format(t.hour, t.minute)

/** Occurrences per viewer-local day. */
fun groupByDay(occ: List<Occurrence>, zone: ZoneId): Map<LocalDate, List<Occurrence>> {
    val m = HashMap<LocalDate, MutableList<Occurrence>>()
    for (o in occ) for (d in o.days(zone)) m.getOrPut(d) { ArrayList() }.add(o)
    return m
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgendaScreen(
    snap: Snapshot,
    today: LocalDate,
    anchor: LocalDate,
    jump: Int,
    onAnchor: (LocalDate) -> Unit,
    onTitle: () -> Unit,
    onOpen: (Occurrence) -> Unit,
    onDay: (LocalDate) -> Unit,
    onLongDay: (LocalDate) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val first = remember(today) { today.minusDays(PAST_DAYS) }
    val days = remember(first) { (0 until PAST_DAYS + FUTURE_DAYS).map { first.plusDays(it) } }
    val byDay = remember(snap, first) {
        groupByDay(Occurrences.inRange(snap.events, snap.overrides, first, first.plusDays(PAST_DAYS + FUTURE_DAYS), zone, snap.hiddenIds), zone)
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = ChronoUnit.DAYS.between(first, anchor).toInt().coerceIn(0, days.lastIndex))
    LaunchedEffect(jump) {
        list.scrollToItem(ChronoUnit.DAYS.between(first, anchor).toInt().coerceIn(0, days.lastIndex))
    }
    val visibleDay by remember { derivedStateOf { days[list.firstVisibleItemIndex.coerceIn(0, days.lastIndex)] } }
    LaunchedEffect(visibleDay) { onAnchor(visibleDay) }

    // Week strip pages are weeks counted from the first day's week.
    val monday = snap.weekStartMonday
    val baseWeek = weekStartOf(first, monday)
    val weekCount = (ChronoUnit.WEEKS.between(baseWeek, days.last()) + 1).toInt()
    fun weekIndex(d: LocalDate) = ChronoUnit.WEEKS.between(baseWeek, weekStartOf(d, monday)).toInt().coerceIn(0, weekCount - 1)
    val pager = rememberPagerState(initialPage = weekIndex(anchor)) { weekCount }
    LaunchedEffect(visibleDay) {
        if (!pager.isScrollInProgress && pager.currentPage != weekIndex(visibleDay)) pager.scrollToPage(weekIndex(visibleDay))
    }
    LaunchedEffect(pager.settledPage) {
        if (pager.settledPage != weekIndex(visibleDay)) {
            val ws = baseWeek.plusWeeks(pager.settledPage.toLong())
            val target = if (today >= ws && today < ws.plusWeeks(1)) today else ws
            list.scrollToItem(ChronoUnit.DAYS.between(first, target).toInt().coerceIn(0, days.lastIndex))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header(
            title = monthTitle(baseWeek.plusWeeks(pager.currentPage.toLong()).plusDays(3)),
            hint = "Month view", onTitle = onTitle, onSearch = onSearch, onSettings = onSettings,
        )
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth()) { page ->
            val ws = baseWeek.plusWeeks(page.toLong())
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                for (i in 0..6) {
                    val d = ws.plusDays(i.toLong())
                    DayCell(d, today, selected = d == visibleDay, hasEvents = !byDay[d].isNullOrEmpty(), Modifier.weight(1f)) {
                        onAnchor(d)
                        list.requestScrollToItem(ChronoUnit.DAYS.between(first, d).toInt().coerceIn(0, days.lastIndex))
                    }
                }
            }
        }
        Hairline(Modifier.padding(top = 8.dp))
        PermissionPrompt()
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            items(days, key = { it.toEpochDay() }) { d ->
                DaySection(d, byDay[d].orEmpty(), today, zone, onOpen, onDay, onLongDay)
            }
        }
    }
}

@Composable
fun Header(title: String, hint: String, onTitle: () -> Unit, onSearch: () -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, style = Calm.type.title,
            modifier = Modifier.weight(1f).clickable(onClickLabel = hint, onClick = onTitle).padding(vertical = 6.dp),
        )
        IconAction(CalmIcon.SEARCH, "Search", onClick = onSearch)
        IconAction(CalmIcon.SETTINGS, "Settings", onClick = onSettings)
    }
}

@Composable
private fun DayCell(d: LocalDate, today: LocalDate, selected: Boolean, hasEvents: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Calm.colors
    val isToday = d == today
    if (c.todayFill != null) {
        // Daylight: today is a filled sun-amber disc; the selected day gets an ink ring; a dot marks days with events.
        Column(
            modifier.clickable(onClick = onClick).padding(vertical = 6.dp)
                .semantics { contentDescription = d.toString() + (if (isToday) ", today" else "") + (if (hasEvents) ", has events" else "") },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = Calm.type.caption)
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.size(38.dp)
                    .then(if (isToday) Modifier.background(c.todayFill, CircleShape) else Modifier)
                    .then(if (selected) Modifier.border(1.5.dp, c.ink, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    d.dayOfMonth.toString(),
                    style = Calm.type.date.copy(
                        color = if (isToday) c.todayInk else c.ink,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                )
            }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.size(4.dp).background(if (hasEvents) c.ink2 else Color.Transparent, CircleShape))
        }
        return
    }
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 6.dp)
            .semantics { contentDescription = d.toString() + if (isToday) ", today" else "" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = Calm.type.caption)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.size(38.dp)
                .then(if (selected) Modifier.background(c.ink, CircleShape) else Modifier)
                .then(if (isToday) Modifier.border(2.dp, c.accent, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                d.dayOfMonth.toString(),
                style = Calm.type.date.copy(color = if (selected) c.background else c.ink),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DaySection(
    d: LocalDate,
    occ: List<Occurrence>,
    today: LocalDate,
    zone: ZoneId,
    onOpen: (Occurrence) -> Unit,
    onDay: (LocalDate) -> Unit,
    onLongDay: (LocalDate) -> Unit,
) {
    val c = Calm.colors
    val isToday = d == today
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().background(c.band)
                .combinedClickable(onClick = { onDay(d) }, onLongClick = { onLongDay(d) }, onLongClickLabel = "Add event on this day")
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when (d) {
                today -> "Today"
                today.plusDays(1) -> "Tomorrow"
                else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            }
            Text("$label ${d.dayOfMonth}", style = Calm.type.date.copy(fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal))
            if (d.dayOfMonth == 1 || d == today.minusDays(PAST_DAYS)) {
                Spacer(Modifier.width(8.dp))
                Text(d.month.getDisplayName(TextStyle.FULL, Locale.getDefault()), style = Calm.type.small)
            }
            if (isToday) {
                Spacer(Modifier.weight(1f))
                if (c.cards) SunDisc(size = 16.dp) else Box(Modifier.size(8.dp).background(c.accent, CircleShape))
            }
        }
        val now = LocalDateTime.now(zone)
        var lineDrawn = !isToday
        if (occ.isEmpty()) {
            if (isToday) NowLine(now)
            Spacer(Modifier.height(6.dp))
        } else if (c.cards) Spacer(Modifier.height(4.dp))
        for (o in occ) {
            if (!lineDrawn && !o.allDay && o.startLocal(zone).isAfter(now)) { NowLine(now); lineDrawn = true }
            EventLine(o, d, zone, onOpen)
        }
        if (!lineDrawn && occ.isNotEmpty()) NowLine(now)
        if (c.cards && occ.isNotEmpty()) Spacer(Modifier.height(4.dp))
    }
}

@Composable
fun NowLine(now: LocalDateTime) {
    val c = Calm.colors
    if (c.cards) {
        // Daylight: the time in strong amber, a small sun, a 2dp line.
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(hhmm(now), style = Calm.type.caption.copy(color = c.accentText, fontWeight = FontWeight.Bold), modifier = Modifier.width(56.dp))
            SunDisc(size = 16.dp)
            Box(Modifier.weight(1f).height(2.dp).background(c.accent))
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(hhmm(now), style = Calm.type.caption.copy(color = c.accent), modifier = Modifier.width(64.dp))
        Box(Modifier.size(7.dp).background(c.accent, CircleShape))
        Box(Modifier.weight(1f).height(1.5.dp).background(c.accent))
    }
}

@Composable
fun EventLine(o: Occurrence, day: LocalDate, zone: ZoneId, onOpen: (Occurrence) -> Unit) {
    val snapCal = LocalSnapshot.current?.calendar(o.calendarId)
    val c = Calm.colors
    val startL = o.startLocal(zone)
    val time = when {
        o.allDay -> "All day"
        startL.toLocalDate().isBefore(day) -> "…" + hhmm(o.endLocal(zone)).let { if (o.endLocal(zone).toLocalDate() == day) " $it" else "" }
        else -> hhmm(startL)
    }
    if (c.cards) {
        // Daylight: a frosted card per event.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).eventCard(c, c.shapeLarge)
                .clickable { onOpen(o) }.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(time, style = Calm.type.line.copy(color = c.ink2), modifier = Modifier.width(64.dp).padding(top = 2.dp))
            GlyphText(snapCal, Modifier.width(24.dp).padding(top = 1.dp), Calm.type.body)
            Column(Modifier.weight(1f)) {
                OneLine(o.title, Calm.type.body.copy(fontWeight = FontWeight.Bold))
                if (o.location.isNotBlank()) OneLine(o.location, Calm.type.small)
            }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(o) }.padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(time, style = Calm.type.line.copy(color = c.ink2), modifier = Modifier.width(64.dp).padding(top = 2.dp))
        GlyphText(snapCal, Modifier.width(24.dp).padding(top = 1.dp), Calm.type.body)
        Column(Modifier.weight(1f)) {
            OneLine(o.title, Calm.type.body)
            if (o.location.isNotBlank()) OneLine(o.location, Calm.type.small)
        }
    }
}

// ---------------------------------------------------------------------------
// Permissions: asked from within the app, with a calm explanation.
// ---------------------------------------------------------------------------

@Composable
fun PermissionPrompt() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean("perm_dismissed", false)) }
    var notifOk by remember { mutableStateOf(hasNotif(ctx)) }
    var exactOk by remember { mutableStateOf(hasExact(ctx)) }
    LifecycleResumeEffect(Unit) { notifOk = hasNotif(ctx); exactOk = hasExact(ctx); onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifOk = it }
    if (dismissed || (notifOk && exactOk)) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text("Reminders", style = Calm.type.section)
        Text(
            "Calm Calendar can remind you before events. It needs your permission to show notifications" +
                (if (!exactOk) " and to ring at the exact minute." else "."),
            style = Calm.type.small, modifier = Modifier.padding(vertical = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!notifOk) Choice("Allow notifications", true) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            if (!exactOk) Choice("Exact times", notifOk) {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            }
            Choice("Not now", false) { dismissed = true; prefs.edit().putBoolean("perm_dismissed", true).apply() }
        }
    }
    Hairline()
}

private fun hasNotif(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
private fun hasExact(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
