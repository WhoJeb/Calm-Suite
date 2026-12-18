package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.calendar.core.RepeatSpec
import app.calm.calendar.core.Time
import app.calm.calendar.data.Snapshot
import java.time.LocalDate
import java.time.ZoneId

/**
 * An event's details (Meridian's detail page): colour square and title, when, then Edit,
 * Duplicate, Share and Delete, then calendar, place, repeat in words, reminders, guests, notes.
 */
@Composable
fun DetailPage(
    snap: Snapshot,
    page: Page.Detail,
    today: LocalDate,
    zone: ZoneId,
    actions: Actions,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = M.colors
    val ctx = LocalContext.current
    val t = snap.target(page.eventId, page.recurrenceId)
    LaunchedEffect(t == null) { if (t == null) onBack() } // deleted (here or on another device)
    if (t == null) return
    val d = t.detail
    val cal = snap.calendar(d.calendarId)
    val colour = calendarColour(cal?.colour)
    val s = Time.parseLocal(d.start)
    val e = Time.parseLocal(d.end)
    // Shown in this phone's zone; the event's own zone is listed when it differs.
    val (ls, le) = if (d.allDay || d.timezone == null) s to e else {
        val tz = runCatching { ZoneId.of(d.timezone) }.getOrDefault(zone)
        Time.resolve(tz, s).withZoneSameInstant(zone).toLocalDateTime() to Time.resolve(tz, e).withZoneSameInstant(zone).toLocalDateTime()
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.BACK, "Back", onClick = onBack)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 8.dp).size(16.dp).clip(RoundedCornerShape(4.dp)).background(colour))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.title.ifBlank { "Untitled" }, style = M.type.headline)
                    Text(Fmt.span(d.allDay, ls, le, today), style = M.type.small.copy(fontSize = 15.sp), modifier = Modifier.padding(top = 6.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)) {
                ActionButton(Ic.EDIT, "Edit", Modifier.weight(1f), onEdit)
                ActionButton(Ic.COPY, "Duplicate", Modifier.weight(1f)) { actions.duplicate(t) { onBack() } }
                ActionButton(Ic.SHARE, "Share", Modifier.weight(1f)) {
                    if (!shareOccurrence(ctx, d, cal?.name)) actions.say("Couldn't share this event")
                }
                ActionButton(Ic.TRASH, "Delete", Modifier.weight(1f)) { actions.delete(t) { onBack() } }
            }
            Hairline()
            Column(Modifier.padding(vertical = 10.dp)) {
                InfoRow(Ic.CALENDAR) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(cal?.name ?: "No calendar", style = M.type.body)
                        if (cal?.hidden == true) Text("  · hidden", style = M.type.small)
                    }
                }
                if (!d.allDay && d.timezone != null && d.timezone != zone.id) InfoRow(Ic.GLOBE) {
                    Column {
                        Text(d.timezone.replace('_', ' '), style = M.type.body)
                        Text("${Fmt.hm(s)} – ${Fmt.hm(e)} there", style = M.type.small)
                    }
                }
                if (d.location.isNotBlank()) InfoRow(Ic.PIN) { Text(d.location, style = M.type.body) }
                if (d.rrule != null) InfoRow(Ic.REPEAT) {
                    Text(RepeatSpec.describeRule(d.rrule, Time.parseLocal(t.series.start).toLocalDate()), style = M.type.body)
                }
                for (r in d.reminders) InfoRow(Ic.BELL) { Text(Fmt.reminder(r), style = M.type.body) }
                if (d.attendees.isNotEmpty()) InfoRow(Ic.PEOPLE) {
                    Column {
                        for (a in d.attendees) {
                            Text(a.name.ifBlank { a.email }, style = M.type.body)
                            if (a.name.isNotBlank() && a.email.isNotBlank()) Text(a.email, style = M.type.small, modifier = Modifier.padding(bottom = 6.dp))
                        }
                    }
                }
                if (d.description.isNotBlank()) InfoRow(Ic.NOTES) { Text(d.description, style = M.type.body) }
            }
            Spacer(Modifier.heightIn(min = 80.dp))
        }
    }
}

@Composable
private fun ActionButton(icon: Ic, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = M.colors
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, c.accent)
        Text(label, style = M.type.caption.copy(fontSize = 13.sp, color = c.ink, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun InfoRow(icon: Ic, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, M.colors.ink2, Modifier.padding(top = 0.dp))
        Spacer(Modifier.width(18.dp))
        Box(Modifier.weight(1f).padding(top = 1.dp)) { content() }
    }
}
