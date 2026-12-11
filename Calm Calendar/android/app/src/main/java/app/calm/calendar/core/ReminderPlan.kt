package app.calm.calendar.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Which reminder alarms to set for the next days (pure; scheduled by ReminderScheduler). */
object ReminderPlan {
    data class Alarm(
        val key: String,
        val at: Instant,
        val title: String,
        val text: String,
        /** Which occurrence the notification opens. */
        val eventId: String = "",
        val recurrenceId: String? = null,
        val date: LocalDate? = null,
    )

    fun compute(
        events: List<Event>,
        overrides: List<Override>,
        now: Instant,
        zone: ZoneId,
        days: Long = 14,
        hiddenCalendars: Set<String> = emptySet(),
    ): List<Alarm> {
        val today = now.atZone(zone).toLocalDate()
        // Look a little past the window so "1 day before" reminders for day 15 are not lost.
        val occ = Occurrences.inRange(events, overrides, today, today.plusDays(days + 8), zone, hiddenCalendars)
        val horizon = now.plusSeconds(days * 86_400)
        val out = ArrayList<Alarm>()
        for (o in occ) {
            for (r in o.reminders) {
                val at: Instant = when {
                    r.minutesBefore != null && !o.allDay -> (o.start as When.At).at.toInstant().minusSeconds(r.minutesBefore * 60L)
                    r.minutesBefore != null -> o.startLocal(zone).atZone(zone).toInstant().minusSeconds(r.minutesBefore * 60L)
                    else -> {
                        val t = runCatching { LocalTime.parse(r.at ?: "09:00") }.getOrDefault(LocalTime.of(9, 0))
                        o.startLocal(zone).toLocalDate().minusDays((r.daysBefore ?: 0).toLong()).atTime(t).atZone(zone).toInstant()
                    }
                }
                if (at.isBefore(now) || at.isAfter(horizon)) continue
                val whenText = if (o.allDay) "All day" else {
                    val s = o.startLocal(zone).toLocalTime()
                    "%02d:%02d".format(s.hour, s.minute) + if (o.location.isNotBlank()) " · ${o.location}" else ""
                }
                out += Alarm(
                    "${o.key}|${r.minutesBefore}|${r.daysBefore}|${r.at}", at, o.title, whenText,
                    o.event.id, o.recurrenceId, o.startLocal(zone).toLocalDate(),
                )
            }
        }
        return out.sortedBy { it.at }
    }
}
