package app.calm.calendar.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.Reminder
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Meridian's Calendars sheet: each calendar with a show/hide switch; tap one to rename it,
 * change its colour and default reminders, or delete it; + adds one. Settings at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarsSheet(repo: Repository, snap: Snapshot, actions: Actions, onDismiss: () -> Unit, onSettings: () -> Unit) {
    val c = M.colors
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Calendar?>(null) }
    var adding by remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.surface, dragHandle = { SheetHandle() }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Calendars", style = M.type.sheet, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Calm", Modifier.weight(1f))
                IconBtn(Ic.PLUS, "New calendar", tint = c.accent) { adding = true }
            }
            if (snap.liveCalendars.isEmpty()) Text(
                "No calendars yet. Tap + to make one.", style = M.type.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            for (cal in snap.liveCalendars) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Edit calendar") { editing = cal }
                        .heightIn(min = 58.dp).padding(start = 20.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(calendarColour(cal.colour), 16.dp)
                    Spacer(Modifier.width(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cal.name.ifBlank { "Untitled" }, style = M.type.body.copy(fontSize = 17.sp, color = if (cal.hidden) c.ink2 else c.ink))
                        if (cal.defaultReminders.isNotEmpty()) Text(
                            "Reminds " + cal.defaultReminders.joinToString(", ") { Fmt.reminder(it).lowercase() },
                            style = M.type.small.copy(fontSize = 13.sp), maxLines = 1,
                        )
                    }
                    MSwitch(!cal.hidden, { show -> scope.launch { repo.setHidden(cal.id, !show) } },
                        Modifier.semantics { contentDescription = "Show ${cal.name}" })
                }
            }
            Text(
                "The switch shows or hides a calendar on this phone only. Hidden calendars don't remind you.",
                style = M.type.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                OutlineButton("Settings", icon = Ic.GEAR, onClick = onSettings)
            }
        }
    }
    if (adding) CalendarDialog(null, snap, onDismiss = { adding = false }, onDelete = {}) { cal ->
        adding = false; actions.saveCalendar(cal, isNew = true)
    }
    editing?.let { cal ->
        CalendarDialog(cal, snap, onDismiss = { editing = null }, onDelete = { editing = null; actions.deleteCalendar(cal) }) { n ->
            editing = null; actions.saveCalendar(n, isNew = false)
        }
    }
}

/** New or existing calendar: name, colour (Meridian's twelve swatches), default reminders, delete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarDialog(cal: Calendar?, snap: Snapshot, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Calendar) -> Unit) {
    val c = M.colors
    val used = snap.liveCalendars.map { it.colour.uppercase() }.toSet()
    var name by remember { mutableStateOf(cal?.name ?: "") }
    var colour by remember { mutableStateOf(cal?.colour ?: (SWATCHES.firstOrNull { it.second !in used } ?: SWATCHES[0]).second) }
    var reminders by remember { mutableStateOf(cal?.defaultReminders ?: listOf(Reminder(minutesBefore = 10))) }
    var addReminder by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val count = if (cal == null) 0 else snap.events.count { it.isLive() && it.calendarId == cal.id }

    MDialog(onDismiss, if (cal == null) "New calendar" else "Edit calendar", buttons = {
        if (cal != null) TextLink("Delete", color = c.danger) { confirmDelete = true }
        Spacer(Modifier.weight(1f))
        TextLink("Cancel", color = c.ink, onClick = onDismiss)
        TextLink("Save", color = if (name.isNotBlank()) c.accentText else c.ink2) {
            if (name.isBlank()) return@TextLink
            onSave(
                (cal ?: Calendar(UUID.randomUUID().toString(), sortOrder = (snap.liveCalendars.maxOfOrNull { it.sortOrder } ?: 0) + 1))
                    .copy(name = name.trim(), colour = colour, defaultReminders = reminders.distinct().sorted()),
            )
        }
    }) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            BoxField(name, { name = it }, "Name, e.g. Work", Ic.CALENDAR, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
            Eyebrow("Colour", Modifier.padding(top = 20.dp, bottom = 10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((label, hex) in SWATCHES) {
                    val on = hex.equals(colour, ignoreCase = true)
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(calendarColour(hex))
                            .let { if (on) it.border(3.dp, c.ink, CircleShape) else it }
                            .clickable(onClickLabel = label) { colour = hex }
                            .semantics { contentDescription = label + if (on) ", chosen" else "" },
                        contentAlignment = Alignment.Center,
                    ) { if (on) Icon(Ic.CHECK, inkOn(calendarColour(hex)), size = 20.dp) }
                }
            }
            if (SWATCHES.none { it.second.equals(colour, ignoreCase = true) }) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(calendarColour(colour), 14.dp); Spacer(Modifier.width(8.dp))
                Text("Current colour $colour", style = M.type.small)
            }
            Eyebrow("Remind me by default", Modifier.padding(top = 22.dp, bottom = 2.dp))
            for (r in reminders) Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ic.BELL, c.ink2, size = 20.dp); Spacer(Modifier.width(14.dp))
                Text(Fmt.reminder(r), style = M.type.body, modifier = Modifier.weight(1f))
                IconBtn(Ic.CLOSE, "Remove reminder", tint = c.ink2, size = 18.dp) { reminders = reminders - r }
            }
            TextLink("Add default reminder", Modifier.padding(top = 2.dp).offset(x = (-12).dp)) { addReminder = true }
            Text("New events in this calendar start with these reminders.", style = M.type.small.copy(fontSize = 13.sp))
        }
    }
    if (addReminder) ChoiceDialog(
        "Add default reminder", Fmt.reminderChoices(false).filter { it !in reminders }, null, { Fmt.reminder(it) }, { addReminder = false },
    ) { r -> reminders = (reminders + r).sorted(); addReminder = false }
    if (confirmDelete && cal != null) MDialog({ confirmDelete = false }, "Delete calendar", buttons = {
        TextLink("Cancel", color = c.ink) { confirmDelete = false }
        TextLink("Delete", color = c.danger) { confirmDelete = false; onDelete() }
    }) {
        Text(
            "“${cal.name}”" + (if (count == 0) "" else if (count == 1) " and its event" else " and its $count events") +
                " will be deleted on every device. You can undo straight after.",
            style = M.type.body, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
    }
}
