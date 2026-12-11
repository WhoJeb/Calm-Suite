package app.calm.calendar.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.Event
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.core.QuickAdd
import app.calm.calendar.core.Reminder
import app.calm.calendar.core.Time
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import app.calm.calendar.sync.SyncEngine
import app.calm.calendar.sync.SyncOutcome
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

// ---------------------------------------------------------------------------
// Quick add
// ---------------------------------------------------------------------------

@Composable
fun QuickAddScreen(repo: Repository, snap: Snapshot, date: LocalDate?, today: LocalDate, onDone: () -> Unit, onMore: (LocalDate) -> Unit) {
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val cals = snap.liveCalendars
    val parsed = remember(text, cals, snap.labels) {
        QuickAdd.parse(text, today, cals.map { QuickAdd.Tag(it.id, it.name) }, snap.labels.map { QuickAdd.Tag(it.id, it.name) }, defaultDate = date)
    }
    val cal = cals.firstOrNull { it.id == parsed.calendarId } ?: cals.firstOrNull { !it.hidden } ?: cals.firstOrNull()

    fun add() = scope.launch {
        if (text.isBlank() || cal == null) return@launch
        val p = parsed
        val e = Event(
            id = UUID.randomUUID().toString(), calendarId = cal.id, title = p.title, location = p.location,
            allDay = p.allDay,
            start = if (p.allDay) p.date.toString() else Time.formatNaive(p.date.atTime(p.start), false),
            end = if (p.allDay) p.endDate.toString() else Time.formatNaive(p.endDate.atTime(p.end), false),
            timezone = if (p.allDay) null else zone.id, rrule = p.rrule, labelIds = p.labelIds,
            reminders = cal.defaultReminders.ifEmpty { if (p.allDay) emptyList() else listOf(Reminder(minutesBefore = 10)) },
        )
        val r = repo.createEvent(e)
        if (r.isSuccess) onDone() else error = r.exceptionOrNull()?.message
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(CalmIcon.CLOSE, "Close", onClick = onDone)
            Text(if (date != null) "Add on ${dateText(date)}" else "Quick add", style = Calm.type.section, modifier = Modifier.weight(1f))
            TextAction("Add", strong = true, enabled = text.isNotBlank()) { add() }
        }
        Hairline()
        Column(Modifier.padding(horizontal = 20.dp)) {
            Field(
                text, { text = it }, "Lunch with Sam fri 1pm #personal",
                modifier = Modifier.focusRequester(focus),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            )
            VSpace(16.dp)
            if (text.isNotBlank()) {
                Text("Preview", style = Calm.type.caption)
                Row(Modifier.padding(vertical = 8.dp)) {
                    Text(
                        if (parsed.allDay) "All day" else parsed.start.toString(), style = Calm.type.line.copy(color = Calm.colors.ink2),
                        modifier = Modifier.width(64.dp).padding(top = 2.dp),
                    )
                    GlyphText(cal, Modifier.width(24.dp), Calm.type.body)
                    Column {
                        Text(parsed.title, style = Calm.type.body)
                        Text(
                            buildString {
                                append(dateText(parsed.date))
                                if (!parsed.allDay) append(", ${parsed.start}–${parsed.end}")
                                append(" · ${cal?.name ?: ""}")
                                if (parsed.location.isNotBlank()) append(" · ${parsed.location}")
                                if (parsed.rrule != null) append(" · repeats")
                                val ls = parsed.labelIds.mapNotNull { id -> snap.labels.firstOrNull { it.id == id }?.name }
                                if (ls.isNotEmpty()) append(" · " + ls.joinToString())
                            },
                            style = Calm.type.small,
                        )
                    }
                }
                Hairline()
            }
            error?.let { Text(it, style = Calm.type.line, modifier = Modifier.padding(top = 8.dp)) }
            VSpace(8.dp)
            Text("Try: “Dentist tue 10:30 for 30m @ High St”, “Book club every 2nd… ” — or", style = Calm.type.small)
            TextAction("Open the full editor") { onMore(parsed.date) }
        }
    }
}

// ---------------------------------------------------------------------------
// Search (local)
// ---------------------------------------------------------------------------

@Composable
fun SearchScreen(snap: Snapshot, today: LocalDate, onBack: () -> Unit, onOpen: (Occurrence) -> Unit) {
    val zone = ZoneId.systemDefault()
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val results = remember(q, snap) {
        if (q.isBlank()) emptyList() else {
            val needle = q.trim()
            fun hit(s: String) = s.contains(needle, ignoreCase = true)
            val events = snap.events.filter { it.isLive() && (hit(it.title) || hit(it.location) || hit(it.description)) }
            val ovEvents = snap.overrides.filter { it.isLive() && listOfNotNull(it.title, it.location, it.description).any(::hit) }.map { it.eventId }.toSet()
            val pool = snap.events.filter { it.isLive() && (it in events || it.id in ovEvents) }
            // Show each match's next occurrence (or its latest past one).
            Occurrences.inRange(pool, snap.overrides, today.minusYears(2), today.plusYears(2), zone)
                .filter { hit(it.title) || hit(it.location) || hit(it.description) }
                .groupBy { it.event.id }.values.map { occ ->
                    occ.firstOrNull { !it.startLocal(zone).toLocalDate().isBefore(today) } ?: occ.last()
                }.sortedBy { it.start.epochSeconds() }
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(CalmIcon.BACK, "Back", onClick = onBack)
            Field(q, { q = it }, "Search title, place, notes", Modifier.weight(1f).padding(end = 20.dp).focusRequester(focus))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.key }) { o ->
                Column {
                    Text(dateText(o.startLocal(zone).toLocalDate()), style = Calm.type.caption, modifier = Modifier.padding(start = 20.dp, top = 10.dp))
                    EventLine(o, o.startLocal(zone).toLocalDate(), zone, onOpen)
                    Hairline()
                }
            }
            if (q.isNotBlank() && results.isEmpty()) item {
                Text("Nothing found.", style = Calm.type.small, modifier = Modifier.padding(20.dp))
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

private val GLYPHS = listOf("●", "■", "▲", "◆", "○", "□")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(repo: Repository, snap: Snapshot, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(snap.serverUrl) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var newCal by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    fun outcomeText(r: SyncOutcome) = when (r) {
        is SyncOutcome.Ok -> "Done."
        SyncOutcome.NotPaired -> "Pair this phone first."
        is SyncOutcome.Offline -> "The server is not reachable right now. Changes stay on this phone and sync later."
        is SyncOutcome.Unauthorized -> "The server no longer knows this phone. Pair again."
        is SyncOutcome.Failed -> r.message
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(CalmIcon.BACK, "Back", onClick = onBack)
            Text("Settings", style = Calm.type.section)
        }
        Hairline()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            VSpace(16.dp)
            Text("Sync", style = Calm.type.section)
            Text("Your calendar syncs only with your own server.", style = Calm.type.small)
            Field(url, { url = it }, "Server URL", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
            if (url.trim().trimEnd('/') != snap.serverUrl) TextAction("Use this server") {
                scope.launch {
                    val dropped = repo.setServerUrl(url)
                    message = if (dropped) "Server saved. This phone was paired with the old server, so enter this server's pairing code below."
                              else "Server saved. Enter its pairing code below."
                }
            }
            // Always offered: a phone paired with a server that has gone away must be able to pair again.
            Text(
                if (snap.paired) "Paired with ${snap.serverUrl}. To pair again, enter a new code." else "Enter the pairing code from your server.",
                style = Calm.type.small,
            )
            Field(code, { code = it }, "Pairing code", keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
            TextAction(if (snap.paired) "Pair again" else "Pair this phone", strong = true, enabled = code.isNotBlank()) {
                scope.launch {
                    if (url.trim().trimEnd('/') != snap.serverUrl) repo.setServerUrl(url)
                    message = "Pairing…"
                    val r = repo.pair(code)
                    message = if (r is SyncOutcome.Ok) "Paired." else outcomeText(r)
                    if (r is SyncOutcome.Ok) code = ""
                }
            }
            FormRow("Status") { Text(if (snap.syncing) "Syncing…" else (snap.status ?: if (snap.paired) "Paired" else "Not paired"), style = Calm.type.line) }
            FormRow("Last sync") { Text(snap.lastSync?.let { formatMeta(it) } ?: "Never", style = Calm.type.line) }
            FormRow("Waiting to send") { Text("${snap.outboxCount} change${if (snap.outboxCount == 1) "" else "s"}", style = Calm.type.line) }
            Row {
                TextAction("Sync now", strong = true, enabled = !snap.syncing) {
                    scope.launch { message = outcomeText(repo.sync()) }
                }
                if (snap.paired) TextAction("Unpair") {
                    scope.launch {
                        message = "Unpairing…"
                        message = when (repo.unpair()) {
                            SyncEngine.Unpaired.NOT_REVOKED -> null // the status line says the server couldn't be told
                            else -> "Unpaired. This phone no longer syncs."
                        }
                    }
                }
            }
            message?.let { Text(it, style = Calm.type.small) }

            VSpace(24.dp)
            Text("Calendars", style = Calm.type.section)
            Text("Hiding a calendar only affects this phone.", style = Calm.type.small)
            for (c in snap.liveCalendars) CalendarRow(
                c, renaming == c.id, renameText,
                onRenameStart = { renaming = c.id; renameText = c.name },
                onRenameText = { renameText = it },
                onRenameDone = { scope.launch { if (renameText.isNotBlank()) repo.putCalendar(c.copy(name = renameText.trim())); renaming = null } },
                onGlyph = { scope.launch { repo.putCalendar(c.copy(glyph = GLYPHS[(GLYPHS.indexOf(c.glyph) + 1) % GLYPHS.size])) } },
                onHidden = { scope.launch { repo.setHidden(c.id, !c.hidden) } },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(newCal, { newCal = it }, "New calendar", Modifier.weight(1f))
                TextAction("Add", enabled = newCal.isNotBlank()) {
                    val used = snap.liveCalendars.map { it.glyph }.toSet()
                    val glyph = GLYPHS.firstOrNull { it !in used } ?: "●"
                    scope.launch {
                        repo.putCalendar(Calendar(UUID.randomUUID().toString(), newCal.trim(), "#5E584D", glyph, (snap.liveCalendars.maxOfOrNull { it.sortOrder } ?: 0) + 1))
                        newCal = ""
                    }
                }
            }

            VSpace(24.dp)
            LabelsSection(repo, snap)

            VSpace(24.dp)
            Text("Week", style = Calm.type.section)
            FormRow("Starts on") {
                FlowRow(horizontalArrangement = Arrangement.Start) {
                    Choice("Monday", snap.weekStartMonday) { scope.launch { repo.setWeekStart(true) } }
                    Choice("Sunday", !snap.weekStartMonday) { scope.launch { repo.setWeekStart(false) } }
                }
            }
            VSpace(24.dp)
            Text("Appearance", style = Calm.type.section)
            ThemeRow()
            Text("Dark mode follows your phone.", style = Calm.type.small, modifier = Modifier.padding(top = 6.dp))
            VSpace(24.dp)
            Text("Calm Calendar · fonts: Manrope, Literata and Atkinson Hyperlegible (SIL OFL)", style = Calm.type.caption)
            VSpace(80.dp)
        }
    }
}

/** Settings → Theme: a dropdown of [ThemeChoice]s, saved on this phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThemeRow() {
    val setting = LocalThemeSetting.current ?: return
    val c = Calm.colors
    var open by remember { mutableStateOf(false) }
    FormRow("Theme") {
        ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
            Row(
                Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    .heightIn(min = 48.dp).semantics { contentDescription = "Theme: ${setting.choice.label}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(setting.choice.label, style = Calm.type.line, modifier = Modifier.weight(1f))
                Text(if (open) "▴" else "▾", style = Calm.type.line.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 8.dp))
            }
            ExposedDropdownMenu(
                expanded = open, onDismissRequest = { open = false },
                containerColor = c.surface, shape = c.shape,
            ) {
                for (t in ThemeChoice.entries) DropdownMenuItem(
                    text = { Text(t.label, style = Calm.type.line.copy(fontWeight = if (t == setting.choice) FontWeight.Bold else null)) },
                    onClick = { setting.set(t); open = false },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
private fun CalendarRow(
    c: Calendar, renaming: Boolean, renameText: String,
    onRenameStart: () -> Unit, onRenameText: (String) -> Unit, onRenameDone: () -> Unit,
    onGlyph: () -> Unit, onHidden: () -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.glyph, style = Calm.type.section.copy(color = Calm.colors.glyphColour(c)), modifier = Modifier.clickable(onClickLabel = "Change symbol", onClick = onGlyph).padding(8.dp))
            if (renaming) {
                Field(renameText, onRenameText, "Name", Modifier.weight(1f))
                TextAction("Done", onClick = onRenameDone)
            } else {
                Text(c.name, style = Calm.type.body.copy(color = if (c.hidden) Calm.colors.ink2 else Calm.colors.ink),
                    modifier = Modifier.weight(1f).clickable(onClickLabel = "Rename", onClick = onRenameStart).padding(vertical = 8.dp))
                Choice(if (c.hidden) "Hidden" else "Shown", !c.hidden, onClick = onHidden)
            }
        }
        Hairline()
    }
}

fun formatMeta(s: String): String = runCatching {
    val i = Instant.parse(s.replace(Regex("\\.(\\d{3})\\d*Z$"), ".$1Z"))
    i.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))
}.getOrDefault(s)
