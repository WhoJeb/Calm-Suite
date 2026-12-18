package app.calm.calendar.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.calm.calendar.core.EditError
import app.calm.calendar.core.Event
import app.calm.calendar.core.EventChanges
import app.calm.calendar.core.Ics
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.OccurrenceDetail
import app.calm.calendar.core.Override
import app.calm.calendar.core.Scope
import app.calm.calendar.core.SeriesEdit
import app.calm.calendar.core.Time
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** Full-screen pages on top of the four views. */
sealed interface Page {
    data class Detail(val eventId: String, val recurrenceId: String?) : Page
    /** An existing occurrence (eventId set) or a new event from [draft]. */
    data class Editor(val eventId: String? = null, val recurrenceId: String? = null, val draft: Draft? = null) : Page
    data object Search : Page
    data object Settings : Page
}

/** A new event's starting values (from quick create, a tapped slot or the + button). */
data class Draft(
    val title: String = "",
    val allDay: Boolean = false,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val calendarId: String? = null,
    val location: String = "",
    val rrule: String? = null,
)

/** Where quick create starts: a day, and a time when a slot was tapped. */
data class CreateSeed(val date: LocalDate, val time: LocalTime?, val allDay: Boolean = false)

data class Snack(val text: String, val undo: Boolean, val id: Long = System.nanoTime())

/** The occurrence an event id + recurrence id names, with its series and override. */
data class Target(val series: Event, val override: Override?, val recurrenceId: String?) {
    val detail: OccurrenceDetail get() = SeriesEdit.detail(series, override, recurrenceId.takeIf { series.rrule != null })
    val recurring: Boolean get() = series.rrule != null && recurrenceId != null
}

fun Snapshot.target(eventId: String, recurrenceId: String?): Target? {
    val e = events.firstOrNull { it.id == eventId && it.isLive() } ?: return null
    val rid = recurrenceId?.let { r -> runCatching { Time.canonical(r, e.allDay) }.getOrDefault(r) }
    val ov = if (rid == null) null else overrides.firstOrNull {
        it.isLive() && it.eventId == e.id && runCatching { Time.canonical(it.recurrenceId, e.allDay) }.getOrNull() == rid
    }
    return Target(e, ov, rid)
}

fun Snapshot.target(o: Occurrence) = target(o.event.id, o.recurrenceId)

/**
 * Every change the screens make goes through here: it calls the repository, then shows a
 * snackbar with Undo (the repository keeps one step of undo), or the problem.
 */
class Actions(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val snack: (Snack) -> Unit,
    /** Ask "this / following / all" for a repeating event. */
    val askScope: (delete: Boolean, allowThis: Boolean, (Scope) -> Unit) -> Unit,
) {
    private fun quote(t: String) = "“${t.ifBlank { "Untitled" }}”"

    private fun problem(t: Throwable?): String = when (t) {
        is EditError -> "Couldn't save: ${t.message}"
        null -> "Something went wrong"
        else -> "Couldn't save: ${t.message ?: t.javaClass.simpleName}"
    }

    fun create(e: Event, verb: String = "Added", then: () -> Unit = {}) = scope.launch {
        val r = repo.createEvent(e)
        if (r.isSuccess) { then(); snack(Snack("$verb ${quote(r.getOrThrow().title)}", true)) } else snack(Snack(problem(r.exceptionOrNull()), false))
    }

    fun edit(t: Target, scopeChoice: Scope, changes: EventChanges, verb: String = "Saved", then: () -> Unit = {}) = scope.launch {
        val r = repo.editEvent(t.series, t.recurrenceId.takeIf { t.series.rrule != null }, scopeChoice, changes)
        if (r.isSuccess) { then(); snack(Snack("$verb ${quote(changes.title ?: t.detail.title)}", true)) } else snack(Snack(problem(r.exceptionOrNull()), false))
    }

    /** Delete an occurrence, asking the scope first when it repeats. */
    fun delete(t: Target, then: () -> Unit = {}) {
        val title = t.detail.title
        fun go(s: Scope) = scope.launch {
            val r = repo.deleteEvent(t.series, t.recurrenceId.takeIf { t.series.rrule != null && s != Scope.ALL }, s)
            if (r.isSuccess) { then(); snack(Snack("Deleted ${quote(title)}", true)) } else snack(Snack(problem(r.exceptionOrNull()), false))
        }
        if (t.recurring) askScope(true, true) { go(it) } else go(Scope.ALL)
    }

    /** A copy of this one occurrence, on the same day; it doesn't repeat (as on the Mac). */
    fun duplicate(t: Target, then: () -> Unit = {}) {
        val d = t.detail
        create(
            Event(
                id = UUID.randomUUID().toString(), calendarId = d.calendarId, title = d.title, description = d.description,
                location = d.location, allDay = d.allDay, start = d.start, end = d.end, timezone = d.timezone,
                labelIds = d.labelIds, attendees = d.attendees, reminders = d.reminders,
            ),
            verb = "Duplicated",
        ) { then() }
    }

    /** Move an occurrence by whole days and minutes (drag in Day and Week). */
    fun move(t: Target, days: Long, minutes: Long) {
        if (days == 0L && minutes == 0L) return
        val d = t.detail
        val s = Time.parseLocal(d.start).plusDays(days).plusMinutes(minutes)
        val e = Time.parseLocal(d.end).plusDays(days).plusMinutes(minutes)
        val ch = EventChanges(start = Time.formatNaive(s, d.allDay), end = Time.formatNaive(e, d.allDay))
        if (t.recurring) askScope(false, true) { edit(t, it, ch, "Moved") } else edit(t, Scope.ALL, ch, "Moved")
    }

    fun saveCalendar(cal: app.calm.calendar.core.Calendar, isNew: Boolean) = scope.launch {
        val r = repo.putCalendar(cal)
        if (r.isSuccess) snack(Snack(if (isNew) "Added calendar ${quote(cal.name)}" else "Saved ${quote(cal.name)}", true))
        else snack(Snack(problem(r.exceptionOrNull()), false))
    }

    fun deleteCalendar(cal: app.calm.calendar.core.Calendar) = scope.launch {
        val r = repo.deleteCalendar(cal.id)
        if (r.isSuccess) snack(Snack("Deleted calendar ${quote(cal.name)}", true)) else snack(Snack(problem(r.exceptionOrNull()), false))
    }

    fun undo() = scope.launch {
        val r = repo.undo()
        snack(Snack(if (r.isSuccess) "Undone" else "Nothing to undo", false))
    }

    fun say(text: String) = snack(Snack(text, false))
}

/** Share one occurrence as an .ics file (FileProvider, cache/shared). */
fun shareOccurrence(context: Context, d: OccurrenceDetail, calendarName: String?): Boolean = runCatching {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val name = d.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "event" }.take(40)
    val file = File(dir, "$name.ics")
    file.writeText(Ics.event(d, UUID.randomUUID().toString() + "@calm"))
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val s = Time.parseLocal(d.start)
    val e = Time.parseLocal(d.end)
    val text = buildString {
        append(d.title)
        append("\n").append(Fmt.span(d.allDay, s, e, LocalDate.now()))
        if (d.location.isNotBlank()) append("\n").append(d.location)
        if (calendarName != null) append("\n").append(calendarName)
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/calendar"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, d.title)
        putExtra(Intent.EXTRA_TEXT, text)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share event"))
}.isSuccess

val LocalPrefs = compositionLocalOf<UiPrefs?> { null }

/** Month view publishes the month it shows, for the header. */
val LocalShownMonth = compositionLocalOf<MutableState<LocalDate?>?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalmRoot(repo: Repository, prefs: UiPrefs) {
    val snap by repo.state.collectAsState()
    val zone = ZoneId.systemDefault()
    val scope = rememberCoroutineScope()

    var view by rememberSaveable { mutableStateOf(prefs.startView()) }
    var selectedText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val selected = LocalDate.parse(selectedText)
    fun select(d: LocalDate) { selectedText = d.toString() }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val today = now.toLocalDate()
    LaunchedEffect(Unit) {
        while (true) { delay(20_000); now = LocalDateTime.now() }
    }
    fun setView(v: View) { view = v; prefs.updateLastView(v) }
    val shownMonth = remember { mutableStateOf<LocalDate?>(null) }

    val pages = remember { mutableStateListOf<Page>() }
    fun open(p: Page) { pages.add(p) }
    fun close() { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }

    var createSeed by remember { mutableStateOf<CreateSeed?>(null) }
    var calendarsOpen by rememberSaveable { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }

    var snack by remember { mutableStateOf<Snack?>(null) }
    var scopeAsk by remember { mutableStateOf<Triple<Boolean, Boolean, (Scope) -> Unit>?>(null) }
    val actions = remember(repo) {
        Actions(repo, scope, { snack = it }, { delete, allowThis, pick -> scopeAsk = Triple(delete, allowThis, pick) })
    }

    // A tapped reminder: once the data is loaded (cold start), show that day and the occurrence's details.
    val openRequest by repo.openRequest.collectAsState()
    LaunchedEffect(openRequest, snap.loaded) {
        val r = openRequest ?: return@LaunchedEffect
        if (!snap.loaded) return@LaunchedEffect
        pages.clear(); createSeed = null; calendarsOpen = false
        r.date?.let { select(it) }
        if (snap.target(r.eventId, r.recurrenceId) != null) open(Page.Detail(r.eventId, r.recurrenceId))
        repo.requestOpen(null)
    }

    BackHandler(enabled = pages.isNotEmpty()) { close() }

    fun openOcc(o: Occurrence) = open(Page.Detail(o.event.id, o.recurrenceId))
    val c = M.colors

    CompositionLocalProvider(LocalShownMonth provides shownMonth, LocalPrefs provides prefs) {
        Box(Modifier.fillMaxSize().background(c.background)) {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).statusBarsPadding()) {
                    Header(
                        view = view, selected = selected, today = today,
                        onTitle = { goTo = true },
                        onToday = { select(today) },
                        onSearch = { open(Page.Search) },
                        onCalendars = { calendarsOpen = true },
                    )
                    PermissionPrompt()
                    Box(Modifier.weight(1f)) {
                        when (view) {
                            View.MONTH -> MonthView(
                                snap, today, selected, zone, prefs.weekNumbers,
                                onSelect = ::select,
                                onCreate = { d -> createSeed = CreateSeed(d, null) },
                                onOpen = ::openOcc,
                            )
                            View.WEEK, View.DAY -> TimeGridView(
                                days = if (view == View.WEEK) 7 else 1, snap = snap, now = now,
                                selected = selected, zone = zone, prefs = prefs,
                                onSelect = ::select,
                                onDayHeader = { d -> select(d); setView(View.DAY) },
                                onCreateAt = { d, t, allDay -> createSeed = CreateSeed(d, t, allDay) },
                                onOpen = ::openOcc,
                                onMove = { o, days, minutes -> snap.target(o)?.let { actions.move(it, days, minutes) } },
                            )
                            View.AGENDA -> AgendaView(
                                snap, today, now, zone,
                                onOpen = ::openOcc,
                                onDelete = { o -> snap.target(o)?.let { actions.delete(it) } },
                                onDuplicate = { o -> snap.target(o)?.let { actions.duplicate(it) } },
                            )
                        }
                        // + : new event on the selected day (Agenda: today).
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 16.dp).size(60.dp)
                                .shadow(6.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(c.accent)
                                .clickable(onClickLabel = "New event", role = Role.Button) {
                                    createSeed = CreateSeed(if (view == View.AGENDA) today else selected, null)
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Ic.PLUS, c.accentInk, size = 28.dp) }
                        if (pages.isEmpty()) SnackbarHost(snack, bottom = 88.dp, onUndo = { snack = null; actions.undo() }, onGone = { if (snack?.id == it) snack = null })
                    }
                }
                BottomBar(view) { setView(it) }
            }

            for (p in pages) {
                Box(Modifier.fillMaxSize().background(c.background).systemBarsPadding()) {
                    when (p) {
                        is Page.Detail -> DetailPage(
                            snap, p, today, zone, actions,
                            onBack = { pages.remove(p) },
                            onEdit = { open(Page.Editor(p.eventId, p.recurrenceId)) },
                        )
                        is Page.Editor -> EditorPage(
                            snap, p, zone, actions,
                            onClose = { pages.remove(p) },
                            onSaved = { pages.removeAll { it is Page.Editor } },
                        )
                        Page.Search -> SearchPage(snap, today, zone, onBack = { pages.remove(p) }, onOpen = ::openOcc)
                        Page.Settings -> SettingsPage(repo, snap, prefs, onBack = { pages.remove(p) })
                    }
                }
            }
            // Over pages the snackbar sits at the bottom (after a save or delete from a page).
            if (pages.isNotEmpty()) Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                SnackbarHost(snack, bottom = 16.dp, onUndo = { snack = null; actions.undo() }, onGone = { if (snack?.id == it) snack = null })
            }
        }

        createSeed?.let { seed ->
            QuickCreateSheet(
                snap, seed, today, zone, prefs, actions,
                onDismiss = { createSeed = null },
                onMore = { draft -> createSeed = null; open(Page.Editor(draft = draft)) },
            )
        }
        if (calendarsOpen) CalendarsSheet(
            repo, snap, actions,
            onDismiss = { calendarsOpen = false },
            onSettings = { calendarsOpen = false; open(Page.Settings) },
        )
        scopeAsk?.let { (delete, allowThis, pick) ->
            ScopeDialog(delete, allowThis, onDismiss = { scopeAsk = null }) { s -> scopeAsk = null; pick(s) }
        }
        if (goTo) {
            val st = rememberDatePickerState(initialSelectedDateMillis = selected.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { goTo = false },
                confirmButton = {
                    TextLink("Go") {
                        st.selectedDateMillis?.let { select(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                        if (view == View.AGENDA) setView(View.DAY)
                        goTo = false
                    }
                },
                dismissButton = { TextLink("Cancel", color = M.colors.ink) { goTo = false } },
            ) { DatePicker(state = st, title = { Text("Go to date", style = M.type.small, modifier = Modifier.padding(start = 24.dp, top = 16.dp)) }) }
        }
    }
}

/** Eyebrow (year, or AGENDA) over the big title, and the today, search and calendars buttons. */
@Composable
private fun Header(view: View, selected: LocalDate, today: LocalDate, onTitle: () -> Unit, onToday: () -> Unit, onSearch: () -> Unit, onCalendars: () -> Unit) {
    val c = M.colors
    val shown = LocalShownMonth.current?.value
    val month = when {
        view == View.MONTH && shown != null -> shown
        view == View.WEEK -> Fmt.weekStart(selected, true).plusDays(3)
        else -> selected
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Go to date", onClick = onTitle)
                .padding(vertical = 2.dp),
        ) {
            Eyebrow(if (view == View.AGENDA) "Agenda" else month.year.toString())
            Text(if (view == View.AGENDA) "Upcoming" else Fmt.month(month), style = M.type.display, maxLines = 1)
        }
        // Today: a calendar with today's date in it.
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClickLabel = "Today", role = Role.Button, onClick = onToday)
                .semantics { contentDescription = "Today, ${Fmt.short(today, today)}" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Ic.CALENDAR, c.ink, size = 27.dp)
            Text(
                today.dayOfMonth.toString(),
                style = M.type.caption.copy(color = c.ink, fontSize = 9.sp, fontWeight = FontWeight.Bold, lineHeight = 10.sp),
                modifier = Modifier.padding(top = 5.dp),
            )
        }
        IconBtn(Ic.SEARCH, "Search", onClick = onSearch)
        IconBtn(Ic.TUNE, "Calendars and settings", onClick = onCalendars)
    }
}

@Composable
private fun BottomBar(view: View, onView: (View) -> Unit) {
    val c = M.colors
    Column(Modifier.fillMaxWidth().background(c.background)) {
        Hairline()
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(74.dp), verticalAlignment = Alignment.CenterVertically) {
            for (v in View.entries) {
                val on = v == view
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab) { onView(v) }.semantics { selected = on }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val icon = when (v) { View.MONTH -> Ic.MONTH; View.WEEK -> Ic.WEEK; View.DAY -> Ic.DAY; View.AGENDA -> Ic.AGENDA }
                    Icon(icon, if (on) c.accent else c.ink2, size = 26.dp, filled = on)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        v.label,
                        style = M.type.caption.copy(fontSize = 13.sp, color = if (on) c.accentText else c.ink2,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
                    )
                }
            }
        }
    }
}

@Composable
private fun BoxScope.SnackbarHost(snack: Snack?, bottom: androidx.compose.ui.unit.Dp, onUndo: () -> Unit, onGone: (Long) -> Unit) {
    val c = M.colors
    LaunchedEffect(snack?.id) {
        val s = snack ?: return@LaunchedEffect
        delay(if (s.undo) 6000 else 3500)
        onGone(s.id)
    }
    AnimatedVisibility(
        visible = snack != null, modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
    ) {
        val s = snack ?: return@AnimatedVisibility
        Row(
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = bottom).fillMaxWidth()
                .shadow(8.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
                .background(if (c.dark) c.surface else c.ink).padding(start = 18.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                s.text, style = M.type.body.copy(color = if (c.dark) c.ink else c.background), maxLines = 2,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            if (s.undo) TextLink("Undo", color = c.accent, onClick = onUndo)
        }
    }
}

// ---------------------------------------------------------------------------
// Permissions: asked from within the app, with a plain explanation.
// ---------------------------------------------------------------------------

@Composable
private fun PermissionPrompt() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean("perm_dismissed", false)) }
    var notifOk by remember { mutableStateOf(hasNotif(ctx)) }
    var exactOk by remember { mutableStateOf(hasExact(ctx)) }
    LifecycleResumeEffect(Unit) { notifOk = hasNotif(ctx); exactOk = hasExact(ctx); onPauseOrDispose { } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifOk = it }
    if (dismissed || (notifOk && exactOk)) return
    val c = M.colors
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(c.surface).padding(16.dp),
    ) {
        Text("Reminders", style = M.type.rowTitle)
        Text(
            "Calm Calendar can remind you before events. It needs your permission to show notifications" +
                (if (!exactOk) " and to ring at the exact minute." else "."),
            style = M.type.small, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!notifOk) PeachButton("Allow") { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            else if (!exactOk) PeachButton("Exact times") {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            }
            TextLink("Not now", color = c.ink) { dismissed = true; prefs.edit().putBoolean("perm_dismissed", true).apply() }
        }
    }
}

fun hasNotif(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
fun hasExact(ctx: Context) = ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

/** Shared empty-state block ("Nothing planned"). */
@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = M.type.rowTitle, textAlign = TextAlign.Center)
        Text(text, style = M.type.small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The calendar colour of an occurrence. */
fun Snapshot.colourOf(calendarId: String) = calendarColour(calendar(calendarId)?.colour)
