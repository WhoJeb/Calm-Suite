package app.calm.calendar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.Event
import app.calm.calendar.core.QuickAdd
import app.calm.calendar.core.Reminder
import app.calm.calendar.core.RepeatSpec
import app.calm.calendar.core.Time
import app.calm.calendar.data.Snapshot
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

private val ALL_DAY = Regex("\\ball[- ]day\\b", RegexOption.IGNORE_CASE)

/**
 * What quick create will add for [text] (pure apart from the clock): Calm's on-device parser
 * reads dates, times, "for 2h", repeats, "#calendar" and "@ place"; "all day" makes it all-day.
 * With no time in the text, a tapped slot's time (or the next full hour today, 09:00 on other
 * days) is used, for the default length.
 */
fun quickDraft(
    text: String, seed: CreateSeed, today: LocalDate, now: LocalTime, snap: Snapshot, defaultLength: Int,
): Draft {
    val wantsAllDay = ALL_DAY.containsMatchIn(text) || (seed.allDay && seed.time == null)
    val clean = text.replace(ALL_DAY, " ")
    val p = QuickAdd.parse(clean, today, snap.liveCalendars.map { QuickAdd.Tag(it.id, it.name) }, defaultDate = seed.date, defaultMinutes = defaultLength.toLong())
    val title = if (clean.isBlank()) "" else p.title
    return when {
        p.start != null -> Draft(title, false, p.date.atTime(p.start), p.endDate.atTime(p.end ?: p.start.plusMinutes(defaultLength.toLong())),
            p.calendarId, p.location, p.rrule)
        wantsAllDay -> Draft(title, true, p.date.atStartOfDay(), p.date.plusDays(1).atStartOfDay(), p.calendarId, p.location, p.rrule)
        else -> {
            val t = seed.time ?: if (p.date == today) now.plusHours(1).withMinute(0).withSecond(0).withNano(0) else LocalTime.of(9, 0)
            val s = if (seed.time == null && p.date == today && now.hour == 23) p.date.plusDays(1).atStartOfDay() else p.date.atTime(t)
            Draft(title, false, s, s.plusMinutes(defaultLength.toLong()), p.calendarId, p.location, p.rrule)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickCreateSheet(
    snap: Snapshot,
    seed: CreateSeed,
    today: LocalDate,
    zone: ZoneId,
    prefs: UiPrefs,
    actions: Actions,
    onDismiss: () -> Unit,
    onMore: (Draft) -> Unit,
) {
    val c = M.colors
    var text by remember { mutableStateOf("") }
    var chosenCal by remember { mutableStateOf<String?>(null) }
    var calMenu by remember { mutableStateOf(false) }
    val now = remember { LocalTime.now() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { focus.requestFocus() } }
    val draft0 = remember(text, snap, seed) { quickDraft(text, seed, today, now, snap, prefs.defaultLength) }
    val cal = snap.liveCalendars.firstOrNull { it.id == chosenCal } ?: snap.liveCalendars.firstOrNull { it.id == draft0.calendarId }
        ?: snap.defaultCalendar(prefs)
    val draft = draft0.copy(calendarId = cal?.id)

    fun save() {
        if (draft.title.isBlank()) return
        if (cal == null) { actions.say("Add a calendar first (Calendars → +)"); return }
        actions.create(
            Event(
                id = UUID.randomUUID().toString(), calendarId = cal.id, title = draft.title, location = draft.location,
                allDay = draft.allDay,
                start = Time.formatNaive(draft.start, draft.allDay), end = Time.formatNaive(draft.end, draft.allDay),
                timezone = if (draft.allDay) null else zone.id, rrule = draft.rrule,
                reminders = cal.defaultReminders.ifEmpty { if (draft.allDay) emptyList() else listOf(Reminder(minutesBefore = 10)) },
            ),
        ) { onDismiss() }
    }

    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.surface, dragHandle = { SheetHandle() }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Eyebrow("New event")
            PlainField(
                text, { text = it }, "Add title",
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).focusRequester(focus),
                style = M.type.headline.copy(fontSize = 24.sp),
                keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                actions = KeyboardActions(onDone = { save() }),
            )
            Text(
                if (text.isBlank()) "Try “Lunch with Sam fri 1pm #${snap.liveCalendars.firstOrNull()?.name?.lowercase() ?: "work"} @ Cafe Rosa”"
                else "Adds “${draft.title}”",
                style = M.type.small, maxLines = 2,
            )
            Spacer(Modifier.padding(top = 14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(onClick = { onMore(draft) }) {
                    Icon(Ic.CLOCK, c.accent, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(whenText(draft, today), style = M.type.small.copy(color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                }
                Box {
                    Chip(onClick = { calMenu = true }) {
                        Dot(calendarColour(cal?.colour), 11.dp)
                        Spacer(Modifier.width(9.dp))
                        Text(cal?.name ?: "No calendar", style = M.type.small.copy(color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium))
                    }
                    DropdownMenu(calMenu, { calMenu = false }, containerColor = c.surface) {
                        for (k in snap.liveCalendars) DropdownMenuItem(
                            text = { Row(verticalAlignment = Alignment.CenterVertically) { Dot(calendarColour(k.colour), 11.dp); Spacer(Modifier.width(12.dp)); Text(k.name, style = M.type.body) } },
                            onClick = { chosenCal = k.id; calMenu = false },
                        )
                    }
                }
                if (draft.rrule != null) Chip {
                    Icon(Ic.REPEAT, c.ink2, size = 18.dp); Spacer(Modifier.width(8.dp))
                    Text(RepeatSpec.describeRule(draft.rrule, draft.start.toLocalDate()), style = M.type.small.copy(color = c.ink, fontSize = 15.sp))
                }
                if (draft.location.isNotBlank()) Chip {
                    Icon(Ic.PIN, c.ink2, size = 18.dp); Spacer(Modifier.width(8.dp))
                    Text(draft.location, style = M.type.small.copy(color = c.ink, fontSize = 15.sp), maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlineButton("More options") { onMore(draft) }
                Spacer(Modifier.weight(1f))
                PeachButton("Save", enabled = draft.title.isNotBlank()) { save() }
            }
        }
    }
}

/** "Sat 19 Dec · 03:00 – 04:00", "Sat 19 Dec · All day". */
fun whenText(d: Draft, today: LocalDate): String {
    val day = Fmt.short(d.start.toLocalDate(), today)
    if (d.allDay) {
        val last = d.end.toLocalDate().minusDays(1)
        return if (last.isAfter(d.start.toLocalDate())) "$day – ${Fmt.short(last, today)} · All day" else "$day · All day"
    }
    val endDay = if (d.end.toLocalDate() != d.start.toLocalDate() && !(d.end.toLocalTime() == LocalTime.MIDNIGHT && d.end.toLocalDate() == d.start.toLocalDate().plusDays(1)))
        Fmt.short(d.end.toLocalDate(), today) + " " else ""
    return "$day · ${Fmt.hm(d.start)} – $endDay${Fmt.hm(d.end)}"
}
