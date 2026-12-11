package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.calm.calendar.core.Attendee
import app.calm.calendar.core.EditError
import app.calm.calendar.core.Event
import app.calm.calendar.core.EventChanges
import app.calm.calendar.core.Override
import app.calm.calendar.core.Reminder
import app.calm.calendar.core.RepeatSpec
import app.calm.calendar.core.RuleChange
import app.calm.calendar.core.Scope
import app.calm.calendar.core.SeriesEdit
import app.calm.calendar.core.Time
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

private data class Form(
    val title: String,
    val allDay: Boolean,
    val startDate: LocalDate,
    val startTime: LocalTime,
    val endDate: LocalDate,
    val endTime: LocalTime,
    val timezone: String,
    val calendarId: String,
    val labelIds: List<String>,
    val location: String,
    val description: String,
    val attendees: String,
    val reminders: List<Reminder>,
    val repeat: RepeatSpec,
)

private fun attendeesText(a: List<Attendee>) = a.joinToString(", ") { if (it.email.isNotBlank()) "${it.name} <${it.email}>".trim() else it.name }

private fun parseAttendees(s: String): List<Attendee> = s.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.map { p ->
    val m = Regex("^(.*?)\\s*<([^>]+)>$").find(p)
    when {
        m != null -> Attendee(m.groupValues[1].trim(), m.groupValues[2].trim())
        p.contains('@') -> Attendee("", p)
        else -> Attendee(p, "")
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(repo: Repository, snap: Snapshot, args: Screen.Editor, onDone: () -> Unit) {
    val c = Calm.colors
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val series: Event? = remember(args.eventId) { snap.events.firstOrNull { it.id == args.eventId } }
    val ov: Override? = remember(args.eventId, args.recurrenceId) {
        snap.overrides.firstOrNull { it.isLive() && it.eventId == args.eventId && it.recurrenceId == args.recurrenceId }
    }
    val initial = remember(args.eventId, args.recurrenceId) {
        if (series != null) {
            val d = SeriesEdit.detail(series, ov, args.recurrenceId.takeIf { series.rrule != null })
            val s = Time.parseLocal(d.start)
            var e = Time.parseLocal(d.end)
            if (d.allDay) e = e.minusDays(1)
            Form(
                d.title, d.allDay, s.toLocalDate(), if (d.allDay) LocalTime.of(9, 0) else s.toLocalTime(), e.toLocalDate(),
                if (d.allDay) LocalTime.of(10, 0) else e.toLocalTime(), d.timezone ?: zone.id, d.calendarId, d.labelIds,
                d.location, d.description, attendeesText(d.attendees), d.reminders,
                RepeatSpec.fromRrule(series.rrule, Time.parseLocal(series.start).toLocalDate()),
            )
        } else {
            val date = args.date ?: LocalDate.now()
            val t = args.time ?: LocalTime.now().plusHours(1).withMinute(0).withSecond(0).withNano(0)
            val endT = t.plusHours(1)
            val cal = snap.liveCalendars.firstOrNull { !it.hidden } ?: snap.liveCalendars.firstOrNull()
            Form(
                "", false, date, t, if (endT.isBefore(t)) date.plusDays(1) else date, endT, zone.id, cal?.id ?: "",
                emptyList(), "", "", "", cal?.defaultReminders ?: listOf(Reminder(minutesBefore = 10)), RepeatSpec(),
            )
        }
    }
    var f by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf<String?>(null) } // "startDate", "startTime", "endDate", "endTime", "until", "zone"
    var askScope by remember { mutableStateOf<String?>(null) } // "save" | "delete"
    val recurring = series?.rrule != null && args.recurrenceId != null

    fun toEvent(id: String): Event {
        val start = if (f.allDay) f.startDate.toString() else Time.formatNaive(f.startDate.atTime(f.startTime), false)
        val end = if (f.allDay) f.endDate.plusDays(1).toString() else Time.formatNaive(f.endDate.atTime(f.endTime), false)
        return Event(
            id = id, calendarId = f.calendarId, title = f.title, description = f.description, location = f.location,
            allDay = f.allDay, start = start, end = end, timezone = if (f.allDay) null else f.timezone,
            rrule = f.repeat.toRrule(f.startDate), labelIds = f.labelIds, attendees = parseAttendees(f.attendees),
            reminders = f.reminders,
        )
    }

    fun changes(): EventChanges {
        val e = toEvent("x")
        return EventChanges(
            title = e.title, description = e.description, location = e.location, calendarId = e.calendarId,
            allDay = e.allDay, start = e.start, end = e.end, timezone = e.timezone,
            rrule = if (f.repeat == initial.repeat) null else RuleChange(e.rrule),
            labelIds = e.labelIds, attendees = e.attendees, reminders = e.reminders,
        )
    }

    fun message(t: Throwable?) = when (t) {
        is EditError -> t.message
        null -> null
        else -> t.message ?: "Could not save"
    }

    fun save(scopeChoice: Scope) = scope.launch {
        val r = if (series == null) repo.createEvent(toEvent(UUID.randomUUID().toString())).map { }
        else repo.editEvent(series, args.recurrenceId.takeIf { series.rrule != null }, scopeChoice, changes())
        if (r.isSuccess) onDone() else error = message(r.exceptionOrNull())
    }

    fun delete(scopeChoice: Scope) = scope.launch {
        val s = series ?: return@launch
        val r = repo.deleteEvent(s, args.recurrenceId.takeIf { s.rrule != null && scopeChoice != Scope.ALL }, scopeChoice)
        if (r.isSuccess) onDone() else error = message(r.exceptionOrNull())
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(CalmIcon.CLOSE, "Close", onClick = onDone)
            Text(if (series == null) "New event" else "Edit event", style = Calm.type.section, modifier = Modifier.weight(1f))
            TextAction("Save", strong = true) {
                if (f.calendarId.isBlank()) { error = "Pick a calendar"; return@TextAction }
                if (recurring) askScope = "save" else save(Scope.ALL)
            }
        }
        Hairline()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            error?.let { Text(it, style = Calm.type.line, modifier = Modifier.padding(top = 12.dp)) }
            Field(f.title, { f = f.copy(title = it) }, "Title", style = Calm.type.section)

            FormRow("All day") {
                Row { Choice("Timed", !f.allDay) { f = f.copy(allDay = false) }; Choice("All day", f.allDay) { f = f.copy(allDay = true) } }
            }
            FormRow("Starts") {
                Row {
                    TextAction(dateText(f.startDate)) { picker = "startDate" }
                    if (!f.allDay) TextAction(f.startTime.toString()) { picker = "startTime" }
                }
            }
            FormRow("Ends") {
                Row {
                    TextAction(dateText(f.endDate)) { picker = "endDate" }
                    if (!f.allDay) TextAction(f.endTime.toString()) { picker = "endTime" }
                }
            }
            if (!f.allDay) FormRow("Time zone", onClick = { picker = "zone" }) { Text(f.timezone, style = Calm.type.line) }
            FormRow("Calendar") {
                FlowRow {
                    for (cal in snap.liveCalendars) Choice("${cal.glyph} ${cal.name}", f.calendarId == cal.id) { f = f.copy(calendarId = cal.id) }
                }
            }
            val labels = snap.labels
            if (labels.isNotEmpty()) FormRow("Labels") {
                FlowRow {
                    for (l in labels) Choice(l.name, l.id in f.labelIds) {
                        f = f.copy(labelIds = if (l.id in f.labelIds) f.labelIds - l.id else f.labelIds + l.id)
                    }
                }
            }
            Field(f.location, { f = f.copy(location = it) }, "Location")
            Field(f.description, { f = f.copy(description = it) }, "Notes", singleLine = false)
            Field(f.attendees, { f = f.copy(attendees = it) }, "Attendees (Name <email>, …)", singleLine = false,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Email))

            FormRow("Remind") {
                val options = if (f.allDay) listOf(Reminder(daysBefore = 0, at = "09:00"), Reminder(daysBefore = 1, at = "09:00"))
                else listOf(0, 5, 10, 15, 30, 60, 1440).map { Reminder(minutesBefore = it) }
                FlowRow {
                    for (r in options) Choice(r.label(), r in f.reminders) {
                        f = f.copy(reminders = if (r in f.reminders) f.reminders - r else (f.reminders + r).sorted())
                    }
                }
            }
            RepeatRows(f.repeat, f.startDate, { f = f.copy(repeat = it) }, onPickUntil = { picker = "until" })

            if (series != null) {
                VSpace(24.dp)
                TextAction("Delete event") { if (recurring) askScope = "delete" else delete(Scope.ALL) }
            }
            VSpace(80.dp)
        }
    }

    // ---- pickers ----
    when (picker) {
        "startDate", "endDate", "until" -> {
            val init = when (picker) { "startDate" -> f.startDate; "endDate" -> f.endDate; else -> f.repeat.until ?: f.startDate.plusMonths(3) }
            val st = rememberDatePickerState(initialSelectedDateMillis = init.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picker = null },
                confirmButton = {
                    TextAction("OK") {
                        val d = st.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: init
                        f = when (picker) {
                            "startDate" -> {
                                val shift = java.time.temporal.ChronoUnit.DAYS.between(f.startDate, d)
                                f.copy(startDate = d, endDate = f.endDate.plusDays(shift))
                            }
                            "endDate" -> f.copy(endDate = if (d.isBefore(f.startDate)) f.startDate else d)
                            else -> f.copy(repeat = f.repeat.copy(until = d, ends = RepeatSpec.Ends.ON))
                        }
                        picker = null
                    }
                },
                dismissButton = { TextAction("Cancel") { picker = null } },
            ) { DatePicker(state = st) }
        }
        "startTime", "endTime" -> {
            val init = if (picker == "startTime") f.startTime else f.endTime
            val st = rememberTimePickerState(init.hour, init.minute, is24Hour = true)
            Dialog(onDismissRequest = { picker = null }) {
                Column(Modifier.clip(c.shapeLarge).background(c.surface).padding(20.dp)) {
                    TimePicker(state = st)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextAction("Cancel") { picker = null }
                        TextAction("OK", strong = true) {
                            val t = LocalTime.of(st.hour, st.minute)
                            f = if (picker == "startTime") {
                                val len = java.time.Duration.between(f.startDate.atTime(f.startTime), f.endDate.atTime(f.endTime))
                                val newEnd = f.startDate.atTime(t).plus(len)
                                f.copy(startTime = t, endDate = newEnd.toLocalDate(), endTime = newEnd.toLocalTime())
                            } else f.copy(endTime = t, endDate = if (f.endDate == f.startDate && t.isBefore(f.startTime)) f.startDate.plusDays(1) else f.endDate)
                            picker = null
                        }
                    }
                }
            }
        }
        "zone" -> ZonePicker(onPick = { f = f.copy(timezone = it); picker = null }, onClose = { picker = null })
    }

    askScope?.let { what ->
        val ruleChanged = f.repeat != initial.repeat
        Dialog(onDismissRequest = { askScope = null }) {
            Column(Modifier.clip(c.shapeLarge).background(c.surface).padding(20.dp).width(300.dp)) {
                Text(if (what == "save") "Save changes to" else "Delete", style = Calm.type.section)
                VSpace(8.dp)
                if (!(what == "save" && ruleChanged)) TextAction("This event") { askScope = null; if (what == "save") save(Scope.THIS) else delete(Scope.THIS) }
                TextAction("This and following events") { askScope = null; if (what == "save") save(Scope.FOLLOWING) else delete(Scope.FOLLOWING) }
                TextAction("All events") { askScope = null; if (what == "save") save(Scope.ALL) else delete(Scope.ALL) }
                Hairline()
                TextAction("Cancel") { askScope = null }
            }
        }
    }
}

fun dateText(d: LocalDate) = d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) +
    " " + d.dayOfMonth + " " + d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) +
    (if (d.year != LocalDate.now().year) " " + d.year else "")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatRows(r: RepeatSpec, start: LocalDate, onChange: (RepeatSpec) -> Unit, onPickUntil: () -> Unit) {
    FormRow("Repeat") {
        Column {
            FlowRow {
                for ((label, fq) in listOf("None" to RepeatSpec.Freq.NONE, "Daily" to RepeatSpec.Freq.DAILY, "Weekly" to RepeatSpec.Freq.WEEKLY,
                    "Monthly" to RepeatSpec.Freq.MONTHLY, "Yearly" to RepeatSpec.Freq.YEARLY)) {
                    Choice(label, r.freq == fq) {
                        onChange(r.copy(freq = fq, weekdays = if (fq == RepeatSpec.Freq.WEEKLY && r.weekdays.isEmpty()) setOf(start.dayOfWeek) else r.weekdays))
                    }
                }
            }
            if (r.freq != RepeatSpec.Freq.NONE) Text(r.describe(start), style = Calm.type.small, modifier = Modifier.padding(top = 6.dp))
        }
    }
    if (r.freq == RepeatSpec.Freq.WEEKLY) FormRow("On") {
        FlowRow {
            for (d in DayOfWeek.entries) Choice(d.name.take(2).lowercase().replaceFirstChar { it.uppercase() }, d in r.weekdays) {
                val n = if (d in r.weekdays) r.weekdays - d else r.weekdays + d
                onChange(r.copy(weekdays = n.ifEmpty { setOf(start.dayOfWeek) }))
            }
        }
    }
    if (r.freq == RepeatSpec.Freq.MONTHLY) FormRow("Monthly") {
        FlowRow {
            Choice("Day ${start.dayOfMonth}", r.monthly == RepeatSpec.Monthly.BY_DATE) { onChange(r.copy(monthly = RepeatSpec.Monthly.BY_DATE)) }
            Choice("${RepeatSpec.ordinal((start.dayOfMonth - 1) / 7 + 1)} ${RepeatSpec.dayName(start.dayOfWeek)}", r.monthly == RepeatSpec.Monthly.NTH_WEEKDAY) {
                onChange(r.copy(monthly = RepeatSpec.Monthly.NTH_WEEKDAY))
            }
            if (start.dayOfMonth + 7 > start.lengthOfMonth()) Choice("Last ${RepeatSpec.dayName(start.dayOfWeek)}", r.monthly == RepeatSpec.Monthly.LAST_WEEKDAY) {
                onChange(r.copy(monthly = RepeatSpec.Monthly.LAST_WEEKDAY))
            }
        }
    }
    if (r.freq != RepeatSpec.Freq.NONE) FormRow("Ends") {
        FlowRow(verticalArrangement = Arrangement.Center) {
            Choice("Never", r.ends == RepeatSpec.Ends.NEVER) { onChange(r.copy(ends = RepeatSpec.Ends.NEVER)) }
            Choice("After ${r.count}", r.ends == RepeatSpec.Ends.AFTER) { onChange(r.copy(ends = RepeatSpec.Ends.AFTER)) }
            if (r.ends == RepeatSpec.Ends.AFTER) {
                TextAction("−") { onChange(r.copy(count = (r.count - 1).coerceAtLeast(1))) }
                TextAction("+") { onChange(r.copy(count = r.count + 1)) }
            }
            Choice(r.until?.let { "On ${dateText(it)}" } ?: "On date", r.ends == RepeatSpec.Ends.ON) { onPickUntil() }
        }
    }
}

@Composable
private fun ZonePicker(onPick: (String) -> Unit, onClose: () -> Unit) {
    val all = remember { ZoneId.getAvailableZoneIds().filter { it.contains('/') && !it.startsWith("Etc") && !it.startsWith("SystemV") }.sorted() }
    var q by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.clip(Calm.colors.shapeLarge).background(Calm.colors.surface).padding(16.dp).fillMaxWidth()) {
            Field(q, { q = it }, "Search time zones")
            val shown = all.filter { q.isBlank() || it.replace('_', ' ').contains(q.trim(), ignoreCase = true) }
            LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp).let { it }) {
                items(shown.take(300)) { z ->
                    Box(Modifier.fillMaxWidth().clickable { onPick(z) }.padding(vertical = 10.dp)) {
                        Text(z.replace('_', ' '), style = Calm.type.line)
                    }
                }
            }
        }
    }
}
