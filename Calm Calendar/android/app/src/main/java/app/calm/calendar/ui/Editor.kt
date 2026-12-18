package app.calm.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Attendee
import app.calm.calendar.core.Event
import app.calm.calendar.core.EventChanges
import app.calm.calendar.core.Reminder
import app.calm.calendar.core.RepeatSpec
import app.calm.calendar.core.RuleChange
import app.calm.calendar.core.Scope
import app.calm.calendar.core.Time
import app.calm.calendar.data.Snapshot
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

private data class Form(
    val title: String,
    val allDay: Boolean,
    val startDate: LocalDate,
    val startTime: LocalTime,
    val endDate: LocalDate,
    val endTime: LocalTime,
    val timezone: String,
    val rrule: String?,
    val calendarId: String,
    val location: String,
    val reminders: List<Reminder>,
    val attendees: List<Attendee>,
    val notes: String,
)

/** Default calendar for new events: the one chosen in Settings, else the first shown one. */
fun Snapshot.defaultCalendar(prefs: UiPrefs?) =
    liveCalendars.firstOrNull { it.id == prefs?.defaultCalendarId } ?: liveCalendars.firstOrNull { !it.hidden } ?: liveCalendars.firstOrNull()

/** Meridian's full-screen editor, for a new event or an existing occurrence. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorPage(
    snap: Snapshot,
    page: Page.Editor,
    zone: ZoneId,
    actions: Actions,
    onClose: () -> Unit,
    onSaved: () -> Unit,
) {
    val c = M.colors
    val prefs = LocalPrefsOrNull()
    val target = remember(page) { page.eventId?.let { snap.target(it, page.recurrenceId) } }
    val initial = remember(page) {
        if (target != null) {
            val d = target.detail
            val s = Time.parseLocal(d.start)
            var e = Time.parseLocal(d.end)
            if (d.allDay) e = e.minusDays(1)
            Form(
                d.title, d.allDay, s.toLocalDate(), if (d.allDay) LocalTime.of(9, 0) else s.toLocalTime(), e.toLocalDate(),
                if (d.allDay) LocalTime.of(10, 0) else e.toLocalTime(), d.timezone ?: zone.id, target.series.rrule,
                d.calendarId, d.location, d.reminders, d.attendees, d.description,
            )
        } else {
            val dr = page.draft ?: run {
                val start = LocalTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0)
                val s = LocalDate.now().atTime(start)
                Draft(start = s, end = s.plusMinutes((prefs?.defaultLength ?: 60).toLong()))
            }
            val cal = snap.liveCalendars.firstOrNull { it.id == dr.calendarId } ?: snap.defaultCalendar(prefs)
            val endDate = if (dr.allDay) dr.end.toLocalDate().minusDays(1).let { if (it.isBefore(dr.start.toLocalDate())) dr.start.toLocalDate() else it } else dr.end.toLocalDate()
            Form(
                dr.title, dr.allDay, dr.start.toLocalDate(), if (dr.allDay) LocalTime.of(9, 0) else dr.start.toLocalTime(),
                endDate, if (dr.allDay) LocalTime.of(10, 0) else dr.end.toLocalTime(), zone.id, dr.rrule,
                cal?.id ?: "", dr.location,
                cal?.defaultReminders?.takeIf { it.isNotEmpty() } ?: if (dr.allDay) emptyList() else listOf(Reminder(minutesBefore = 10)),
                emptyList(), "",
            )
        }
    }
    var f by remember(page) { mutableStateOf(initial) }
    var picker by remember { mutableStateOf<String?>(null) }
    var customOpen by remember { mutableStateOf(false) }
    val existing = target != null

    fun startText() = if (f.allDay) f.startDate.toString() else Time.formatNaive(f.startDate.atTime(f.startTime), false)
    fun endText() = if (f.allDay) f.endDate.plusDays(1).toString() else Time.formatNaive(f.endDate.atTime(f.endTime), false)

    fun save() {
        if (f.calendarId.isBlank()) { actions.say("Add a calendar first (Calendars → +)"); return }
        if (target == null) {
            actions.create(
                Event(
                    id = UUID.randomUUID().toString(), calendarId = f.calendarId, title = f.title, description = f.notes,
                    location = f.location, allDay = f.allDay, start = startText(), end = endText(),
                    timezone = if (f.allDay) null else f.timezone, rrule = f.rrule, attendees = f.attendees, reminders = f.reminders,
                ),
            ) { onSaved() }
            return
        }
        val ruleChanged = f.rrule != initial.rrule
        val ch = EventChanges(
            title = f.title, description = f.notes, location = f.location, calendarId = f.calendarId, allDay = f.allDay,
            start = startText(), end = endText(), timezone = if (f.allDay) null else f.timezone,
            rrule = if (ruleChanged) RuleChange(f.rrule) else null, attendees = f.attendees, reminders = f.reminders,
        )
        if (target.recurring) actions.askScope(false, !ruleChanged) { s -> actions.edit(target, s, ch) { onSaved() } }
        else actions.edit(target, Scope.ALL, ch) { onSaved() }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar(if (existing) "Edit event" else "New event", onBack = onClose, close = true) {
            PeachButton("Save", onClick = ::save)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PlainField(
                f.title, { f = f.copy(title = it) }, "Add title",
                Modifier.fillMaxWidth().padding(start = 36.dp, end = 20.dp, top = 8.dp, bottom = 18.dp),
                style = M.type.headline.copy(fontSize = 24.sp),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Hairline()
            // When.
            EditorRow(Ic.CLOCK, onClick = { f = f.copy(allDay = !f.allDay) }) {
                Text("All day", style = M.type.body, modifier = Modifier.weight(1f))
                MSwitch(f.allDay, { f = f.copy(allDay = it) })
            }
            WhenRow("Starts", f.startDate, if (f.allDay) null else f.startTime, { picker = "startDate" }, { picker = "startTime" })
            WhenRow("Ends", f.endDate, if (f.allDay) null else f.endTime, { picker = "endDate" }, { picker = "endTime" })
            if (!f.allDay) EditorRow(Ic.GLOBE, onClick = { picker = "zone" }) { Text(f.timezone.replace('_', ' '), style = M.type.body) }
            EditorRow(Ic.REPEAT, onClick = { picker = "repeat" }) {
                Text(RepeatSpec.describeRule(f.rrule, f.startDate), style = M.type.body)
            }
            Hairline()
            // Calendar.
            val cal = snap.calendar(f.calendarId)
            EditorRow(Ic.CALENDAR, onClick = { picker = "calendar" }) {
                Dot(calendarColour(cal?.colour), 11.dp)
                Spacer(Modifier.width(12.dp))
                Text(cal?.name ?: "Choose a calendar", style = M.type.body)
            }
            Hairline()
            BoxField(f.location, { f = f.copy(location = it) }, "Add location", Ic.PIN, Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
            // Reminders.
            for (r in f.reminders) EditorRow(Ic.BELL) {
                Text(Fmt.reminder(r), style = M.type.body, modifier = Modifier.weight(1f))
                IconBtn(Ic.CLOSE, "Remove reminder", tint = M.colors.ink2, size = 20.dp) { f = f.copy(reminders = f.reminders - r) }
            }
            EditorRow(Ic.PLUS, tint = c.accentText, onClick = { picker = "reminder" }) {
                Text("Add reminder", style = M.type.body.copy(color = c.accentText))
            }
            Hairline()
            // Guests.
            for (a in f.attendees) EditorRow(Ic.PEOPLE) {
                Column(Modifier.weight(1f)) {
                    Text(a.name.ifBlank { a.email }, style = M.type.body)
                    if (a.name.isNotBlank() && a.email.isNotBlank()) Text(a.email, style = M.type.small)
                }
                IconBtn(Ic.CLOSE, "Remove guest", tint = M.colors.ink2, size = 20.dp) { f = f.copy(attendees = f.attendees - a) }
            }
            EditorRow(if (f.attendees.isEmpty()) Ic.PEOPLE else Ic.PLUS, tint = c.accentText, onClick = { picker = "guest" }) {
                Text("Add guest", style = M.type.body.copy(color = c.accentText))
            }
            Hairline()
            BoxField(
                f.notes, { f = f.copy(notes = it) }, "Add notes", Ic.NOTES, Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                singleLine = false, minLines = 3, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Spacer(Modifier.height(60.dp))
        }
    }

    // ---- pickers ----
    when (picker) {
        "startDate", "endDate" -> DateDialog(if (picker == "startDate") f.startDate else f.endDate, { picker = null }) { d ->
            f = if (picker == "startDate") {
                val shift = ChronoUnit.DAYS.between(f.startDate, d)
                f.copy(startDate = d, endDate = f.endDate.plusDays(shift), rrule = if (existing) f.rrule else RepeatSpec.followStart(f.rrule, f.startDate, d))
            } else {
                var n = f.copy(endDate = if (d.isBefore(f.startDate)) f.startDate else d)
                if (!n.allDay && n.endDate == n.startDate && n.endTime.isBefore(n.startTime)) n = n.copy(endTime = n.startTime)
                n
            }
            picker = null
        }
        "startTime", "endTime" -> TimeDialog(if (picker == "startTime") f.startTime else f.endTime, { picker = null }) { t ->
            f = if (picker == "startTime") {
                val len = Duration.between(f.startDate.atTime(f.startTime), f.endDate.atTime(f.endTime))
                val newEnd = f.startDate.atTime(t).plus(len)
                f.copy(startTime = t, endDate = newEnd.toLocalDate(), endTime = newEnd.toLocalTime())
            } else f.copy(endTime = t, endDate = if (f.endDate == f.startDate && t.isBefore(f.startTime)) f.startDate.plusDays(1) else f.endDate)
            picker = null
        }
        "zone" -> ZonePickerDialog("Time zone", allowOff = false, current = f.timezone, onDismiss = { picker = null }) { z ->
            if (z != null) f = f.copy(timezone = z); picker = null
        }
        "calendar" -> ChoiceDialog(
            "Calendar", snap.liveCalendars, snap.calendar(f.calendarId), { it.name }, { picker = null },
        ) { cal ->
            // A new event takes the new calendar's default reminders, unless reminders were changed by hand.
            val defaults = snap.calendar(f.calendarId)?.defaultReminders
            f = f.copy(
                calendarId = cal.id,
                reminders = if (!existing && (f.reminders == defaults || f.reminders == initial.reminders) && cal.defaultReminders.isNotEmpty()) cal.defaultReminders else f.reminders,
            )
            picker = null
        }
        "reminder" -> ChoiceDialog(
            "Add reminder", Fmt.reminderChoices(f.allDay).filter { it !in f.reminders }, null, { Fmt.reminder(it) }, { picker = null },
        ) { r -> f = f.copy(reminders = (f.reminders + r).distinct().sorted()); picker = null }
        "guest" -> GuestDialog({ picker = null }) { a -> f = f.copy(attendees = f.attendees + a); picker = null }
        "repeat" -> RepeatSheet(f.rrule, f.startDate, { picker = null }, onCustom = { picker = null; customOpen = true }) { rule ->
            f = f.copy(rrule = rule); picker = null
        }
    }
    if (customOpen) {
        Box(Modifier.fillMaxSize().background(c.background).systemBarsPadding()) {
            CustomRepeatPage(f.rrule, f.startDate, onBack = { customOpen = false }) { rule -> f = f.copy(rrule = rule); customOpen = false }
        }
    }
}

@Composable
private fun LocalPrefsOrNull(): UiPrefs? = LocalPrefs.current

@Composable
private fun EditorRow(icon: Ic, tint: androidx.compose.ui.graphics.Color = M.colors.ink2, onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .heightIn(min = 56.dp).padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, tint)
        Spacer(Modifier.width(18.dp))
        content()
    }
}

@Composable
private fun WhenRow(label: String, date: LocalDate, time: LocalTime?, onDate: () -> Unit, onTime: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 62.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = M.type.small.copy(fontSize = 15.sp), modifier = Modifier.width(62.dp))
        Text(
            Fmt.long(date), style = M.type.body.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Change date", onClick = onDate).padding(vertical = 14.dp, horizontal = 4.dp),
        )
        if (time != null) Text(
            Fmt.hm(time), style = M.type.body.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Change time", onClick = onTime).padding(vertical = 14.dp, horizontal = 12.dp),
        )
    }
}

// ---------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val st = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextLink("OK") { onPick(st.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: initial) }
        },
        dismissButton = { TextLink("Cancel", color = M.colors.ink, onClick = onDismiss) },
    ) { DatePicker(state = st) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initial: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val c = M.colors
    val st = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    MDialog(onDismiss, "Set time", scroll = false, buttons = {
        TextLink("Cancel", color = c.ink, onClick = onDismiss)
        TextLink("OK") { onPick(LocalTime.of(st.hour, st.minute)) }
    }) {
        Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
            TimePicker(
                state = st,
                colors = TimePickerDefaults.colors(
                    clockDialColor = c.background, selectorColor = c.accent, containerColor = c.surface,
                    clockDialSelectedContentColor = c.accentInk, clockDialUnselectedContentColor = c.ink,
                    timeSelectorSelectedContainerColor = c.segmentActive, timeSelectorUnselectedContainerColor = c.background,
                    timeSelectorSelectedContentColor = c.ink, timeSelectorUnselectedContentColor = c.ink,
                ),
            )
        }
    }
}

/** Searchable list of time zones; [allowOff] adds "Off" (Settings → Second time zone). */
@Composable
fun ZonePickerDialog(title: String, allowOff: Boolean, current: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val c = M.colors
    val all = remember {
        ZoneId.getAvailableZoneIds().filter { it.contains('/') && !it.startsWith("Etc") && !it.startsWith("SystemV") }.sorted()
    }
    var q by remember { mutableStateOf("") }
    MDialog(onDismiss, title, scroll = false, buttons = { TextLink("Cancel", color = c.ink, onClick = onDismiss) }) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(c.background).border(1.dp, c.hairline, RoundedCornerShape(14.dp)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Ic.SEARCH, c.ink2, size = 20.dp)
            Spacer(Modifier.width(10.dp))
            PlainField(q, { q = it }, "Search time zones", Modifier.weight(1f))
        }
        val shown = remember(q) { all.filter { q.isBlank() || it.replace('_', ' ').contains(q.trim(), ignoreCase = true) } }
        LazyColumn(Modifier.fillMaxWidth().height(380.dp)) {
            if (allowOff && q.isBlank()) item {
                ZoneLine("Off", current == null) { onPick(null) }
            }
            items(shown, key = { it }) { z -> ZoneLine(z.replace('_', ' '), z == current) { onPick(z) } }
        }
    }
}

@Composable
private fun ZoneLine(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = M.type.body.copy(color = if (selected) M.colors.accentText else M.colors.ink), modifier = Modifier.weight(1f))
        if (selected) Icon(Ic.CHECK, M.colors.accentText, size = 20.dp)
    }
}

@Composable
private fun GuestDialog(onDismiss: () -> Unit, onAdd: (Attendee) -> Unit) {
    val c = M.colors
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    val ok = email.isBlank() || Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email.trim())
    MDialog(onDismiss, "Add guest", buttons = {
        TextLink("Cancel", color = c.ink, onClick = onDismiss)
        TextLink("Add", color = if ((name.isNotBlank() || email.isNotBlank()) && ok) c.accentText else c.ink2) {
            if ((name.isNotBlank() || email.isNotBlank()) && ok) onAdd(Attendee(name.trim(), email.trim()))
        }
    }) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            BoxField(name, { name = it }, "Name (optional)", Ic.PEOPLE, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
            Spacer(Modifier.height(10.dp))
            BoxField(email, { email = it }, "Email", Ic.NOTES, keyboard = KeyboardOptions(keyboardType = KeyboardType.Email))
            if (!ok) Text("Enter a valid email address", style = M.type.small.copy(color = c.danger), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** The Repeat menu: Meridian's presets for this start date, the current custom rule, and Custom…. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepeatSheet(rule: String?, start: LocalDate, onDismiss: () -> Unit, onCustom: () -> Unit, onPick: (String?) -> Unit) {
    val c = M.colors
    val presets = remember(start) { RepeatSpec.presets(start) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.surface, dragHandle = { SheetHandle() }) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            val known = presets.any { it.rule == rule }
            if (!known && rule != null) SheetLine(RepeatSpec.describeRule(rule, start), true) { onPick(rule) }
            for (p in presets) SheetLine(p.label, p.rule == rule) { onPick(p.rule) }
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onCustom).heightIn(min = 56.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ic.TUNE, c.ink)
                Spacer(Modifier.width(18.dp))
                Text("Custom…", style = M.type.body.copy(fontSize = 17.sp))
            }
        }
    }
}

@Composable
fun SheetHandle() {
    Box(Modifier.padding(top = 12.dp, bottom = 14.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(M.colors.ink2.copy(alpha = 0.6f)))
}

@Composable
private fun SheetLine(text: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = M.type.body.copy(fontSize = 17.sp), modifier = Modifier.weight(1f))
        if (checked) Icon(Ic.CHECK, M.colors.accent)
    }
}

/** Meridian's "Custom repeat": every N units, weekdays or monthly mode, and how it ends. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomRepeatPage(rule: String?, start: LocalDate, onBack: () -> Unit, onDone: (String?) -> Unit) {
    val c = M.colors
    BackHandler(onBack = onBack)
    var spec by remember {
        mutableStateOf(
            RepeatSpec.parse(rule, start)?.takeIf { it.freq != RepeatSpec.Freq.NONE }
                ?: RepeatSpec(RepeatSpec.Freq.WEEKLY, weekdays = setOf(start.dayOfWeek)),
        )
    }
    var countText by remember { mutableStateOf(spec.count.toString()) }
    var unitMenu by remember { mutableStateOf(false) }
    var untilPicker by remember { mutableStateOf(false) }
    fun unitWord(f: RepeatSpec.Freq, n: Int) = when (f) {
        RepeatSpec.Freq.DAILY -> "day"; RepeatSpec.Freq.WEEKLY -> "week"; RepeatSpec.Freq.MONTHLY -> "month"; else -> "year"
    } + if (n == 1) "" else "s"

    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar("Custom repeat", onBack = onBack) { PeachButton("Done") { onDone(spec.toRrule(start)) } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Eyebrow("Repeats every", Modifier.padding(top = 8.dp, bottom = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundStep(Ic.MINUS, "Fewer", enabled = spec.interval > 1) { spec = spec.copy(interval = (spec.interval - 1).coerceAtLeast(1)) }
                Text(spec.interval.toString(), style = M.type.sheet, textAlign = TextAlign.Center, modifier = Modifier.width(48.dp))
                RoundStep(Ic.PLUS, "More", enabled = spec.interval < 99) { spec = spec.copy(interval = spec.interval + 1) }
                Spacer(Modifier.width(16.dp))
                Box(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.hairline, RoundedCornerShape(14.dp))
                            .clickable { unitMenu = true }.padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(unitWord(spec.freq, spec.interval), style = M.type.body.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp), modifier = Modifier.weight(1f))
                        Icon(Ic.DROPDOWN, c.ink2, size = 20.dp)
                    }
                    DropdownMenu(unitMenu, { unitMenu = false }, containerColor = c.surface) {
                        for (fq in listOf(RepeatSpec.Freq.DAILY, RepeatSpec.Freq.WEEKLY, RepeatSpec.Freq.MONTHLY, RepeatSpec.Freq.YEARLY)) {
                            DropdownMenuItem(
                                text = { Text(unitWord(fq, spec.interval), style = M.type.body) },
                                onClick = {
                                    spec = spec.copy(freq = fq, weekdays = if (fq == RepeatSpec.Freq.WEEKLY) spec.weekdays.ifEmpty { setOf(start.dayOfWeek) } else spec.weekdays)
                                    unitMenu = false
                                },
                            )
                        }
                    }
                }
            }
            if (spec.freq == RepeatSpec.Freq.WEEKLY) {
                Eyebrow("On", Modifier.padding(top = 26.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in DayOfWeek.entries) {
                        val on = d in spec.weekdays
                        Chip(selected = on, onClick = {
                            val n = if (on) spec.weekdays - d else spec.weekdays + d
                            spec = spec.copy(weekdays = n.ifEmpty { setOf(start.dayOfWeek) })
                        }) { Text(Fmt.dow(d), style = M.type.small.copy(color = if (on) c.accentInk else c.ink, fontWeight = FontWeight.SemiBold)) }
                    }
                }
            }
            if (spec.freq == RepeatSpec.Freq.MONTHLY) {
                Eyebrow("On", Modifier.padding(top = 26.dp, bottom = 4.dp))
                RadioLine("Day ${start.dayOfMonth}", spec.monthly == RepeatSpec.Monthly.BY_DATE) { spec = spec.copy(monthly = RepeatSpec.Monthly.BY_DATE) }
                if (RepeatSpec.nthOf(start) <= 4) RadioLine(
                    "The ${RepeatSpec.ordinal(RepeatSpec.nthOf(start))} ${RepeatSpec.dayName(start.dayOfWeek)}",
                    spec.monthly == RepeatSpec.Monthly.NTH_WEEKDAY,
                ) { spec = spec.copy(monthly = RepeatSpec.Monthly.NTH_WEEKDAY) }
                if (RepeatSpec.isLastWeek(start)) RadioLine("The last ${RepeatSpec.dayName(start.dayOfWeek)}", spec.monthly == RepeatSpec.Monthly.LAST_WEEKDAY) {
                    spec = spec.copy(monthly = RepeatSpec.Monthly.LAST_WEEKDAY)
                }
            }
            Eyebrow("Ends", Modifier.padding(top = 26.dp, bottom = 4.dp))
            RadioLine("Never", spec.ends == RepeatSpec.Ends.NEVER) { spec = spec.copy(ends = RepeatSpec.Ends.NEVER) }
            RadioLine("On a date", spec.ends == RepeatSpec.Ends.ON, trailing = {
                Text(spec.until?.let { Fmt.date(it) } ?: "", style = M.type.body.copy(color = c.ink2))
                Spacer(Modifier.width(8.dp))
                Icon(Ic.CALENDAR, c.ink2)
            }) { untilPicker = true }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { spec = spec.copy(ends = RepeatSpec.Ends.AFTER) }
                    .heightIn(min = 64.dp).padding(start = 18.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioDot(spec.ends == RepeatSpec.Ends.AFTER)
                Spacer(Modifier.width(22.dp))
                Text("After", style = M.type.body.copy(fontSize = 17.sp))
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).background(c.surface).border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    PlainField(
                        countText,
                        { t ->
                            countText = t.filter(Char::isDigit).take(3)
                            countText.toIntOrNull()?.let { spec = spec.copy(count = it.coerceAtLeast(1), ends = RepeatSpec.Ends.AFTER) }
                        },
                        "10", Modifier.width(44.dp), style = M.type.body.copy(textAlign = TextAlign.Center, fontSize = 17.sp),
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("times", style = M.type.body.copy(fontSize = 17.sp))
            }
            Text(
                spec.describe(start), style = M.type.body.copy(color = c.accentText),
                modifier = Modifier.padding(top = 22.dp, bottom = 40.dp),
            )
        }
    }
    if (untilPicker) DateDialog(spec.until ?: start.plusMonths(3), { untilPicker = false }) { d ->
        spec = spec.copy(ends = RepeatSpec.Ends.ON, until = if (d.isBefore(start)) start else d); untilPicker = false
    }
}

@Composable
private fun RoundStep(icon: Ic, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = M.colors
    Box(
        Modifier.size(44.dp).clip(CircleShape).border(1.dp, c.hairline, CircleShape).clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, if (enabled) c.ink else c.faint, size = 22.dp) }
}

@Composable
private fun RadioLine(
    text: String,
    selected: Boolean,
    trailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).heightIn(min = 56.dp).padding(start = 18.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioDot(selected)
        Spacer(Modifier.width(22.dp))
        Text(text, style = M.type.body.copy(fontSize = 17.sp), modifier = Modifier.weight(1f))
        trailing()
    }
}
