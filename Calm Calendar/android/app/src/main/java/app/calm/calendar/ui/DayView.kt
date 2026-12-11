package app.calm.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Occurrences
import app.calm.calendar.data.Snapshot
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** One day as an hour timeline, with the current-time line on today. */
@Composable
fun DayScreen(
    snap: Snapshot,
    date: LocalDate,
    today: LocalDate,
    onBack: () -> Unit,
    onOpen: (Occurrence) -> Unit,
    onNewAt: (LocalDate, LocalTime) -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val c = Calm.colors
    val occ = remember(snap, date) {
        groupByDay(Occurrences.inRange(snap.events, snap.overrides, date, date.plusDays(1), zone, snap.hiddenIds), zone)[date].orEmpty()
    }
    val hour = 64.dp
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(date) {
        val h = if (date == today) (LocalTime.now().hour - 1).coerceAtLeast(0) else 7
        scroll.scrollTo(with(density) { (hour * h).roundToPx() })
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(CalmIcon.BACK, "Back", onClick = onBack)
            Column {
                Text(date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + date.dayOfMonth, style = Calm.type.title)
                Text(monthTitle(date), style = Calm.type.small)
            }
        }
        val allDay = occ.filter { it.allDay }
        for (o in allDay) {
            Row(Modifier.fillMaxWidth().clickable { onOpen(o) }.background(c.band).padding(horizontal = 20.dp, vertical = 6.dp)) {
                GlyphText(snap.calendar(o.calendarId), Modifier.width(24.dp))
                OneLine(o.title, Calm.type.line)
            }
        }
        Hairline()
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Column {
                for (h in 0..23) {
                    Row(Modifier.fillMaxWidth().height(hour).clickable { onNewAt(date, LocalTime.of(h, 0)) }) {
                        Text("%02d:00".format(h), style = Calm.type.caption, modifier = Modifier.width(60.dp).padding(start = 12.dp, top = 2.dp))
                        Hairline(Modifier.weight(1f))
                    }
                }
            }
            val dayStart = date.atStartOfDay()
            for (o in occ.filter { !it.allDay }) {
                val s = maxOf(o.startLocal(zone), dayStart)
                val e = minOf(o.endLocal(zone), dayStart.plusDays(1)).let { if (it <= s) s.plusMinutes(20) else it }
                val top = hour * (Duration.between(dayStart, s).toMinutes() / 60f)
                val height = (hour * (Duration.between(s, e).toMinutes() / 60f)).coerceAtLeast(28.dp)
                Row(
                    Modifier.padding(start = 64.dp, end = 12.dp).offset(y = top).fillMaxWidth().height(height)
                        .clickable { onOpen(o) },
                ) {
                    Box(Modifier.width(2.dp).fillMaxSize().background(c.ink))
                    Column(Modifier.background(c.band).fillMaxSize().padding(horizontal = 8.dp, vertical = 2.dp)) {
                        OneLine((snap.calendar(o.calendarId)?.glyph ?: "●") + " " + o.title, Calm.type.line)
                        if (height > 44.dp) OneLine(hhmm(o.startLocal(zone)) + "–" + hhmm(o.endLocal(zone)) +
                            (if (o.location.isNotBlank()) " · " + o.location else ""), Calm.type.caption)
                    }
                }
            }
            if (date == today) {
                val now = LocalDateTime.now(zone)
                val top = hour * (Duration.between(date.atStartOfDay(), now).toMinutes() / 60f)
                Row(Modifier.offset(y = top - 4.dp).fillMaxWidth().padding(start = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(c.accent, CircleShape))
                    Box(Modifier.weight(1f).height(1.5.dp).background(c.accent))
                }
            }
        }
    }
}
