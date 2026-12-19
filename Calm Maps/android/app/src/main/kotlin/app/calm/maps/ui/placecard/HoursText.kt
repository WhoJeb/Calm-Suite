package app.calm.maps.ui.placecard

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The place card's hours, in words: "7 am – 3 pm today", "Weekends 8 am – 2 pm", "closes 3 pm".
 *
 * Reads the same subset of OSM `opening_hours` as `:core`'s `OpeningHours` (which only answers open or closed),
 * and returns null for anything else, so hours are never guessed (ADR 0006 decision 6).
 *
 * TODO(core): these are on-screen words decided by rules, so they belong in `:core` next to `OpeningHours.isOpen`
 * (ADR 0004 decision 4). They live here only because this agent may not change `:core`; tests are in
 * `app/src/test/.../placecard/HoursTextTest.kt`.
 */
internal class HoursText private constructor(private val week: List<List<Span>>) {
    /** Minutes from the start of a day; [end] may pass 1440 for hours past midnight. */
    data class Span(val start: Int, val end: Int)

    /** `7 am – 3 pm today`, `Closed today`, `Open 24 hours today`. */
    fun today(date: LocalDate): String {
        val spans = week[date.dayOfWeek.ordinal]
        return if (spans.isEmpty()) "Closed today" else "${spansText(spans)} today"
    }

    /**
     * The other days whose hours differ from today's, grouped: `Weekends 8 am – 2 pm`, `Sat 8 am – 2 pm · Sun closed`.
     * Null when every day is the same.
     */
    fun otherDays(date: LocalDate): String? {
        val today = date.dayOfWeek.ordinal
        val groups = (0..6).filter { week[it] != week[today] }.groupBy { week[it] }
        if (groups.isEmpty()) return null
        return groups.entries.joinToString(" · ") { (spans, days) ->
            "${dayNames(days)} ${if (spans.isEmpty()) "closed" else spansText(spans)}"
        }
    }

    /** The whole week, runs of days with the same hours together: `Mon–Fri 7 am – 3 pm`, `Sat–Sun 8 am – 2 pm`. */
    fun week(): List<String> {
        val out = mutableListOf<String>()
        var from = 0
        while (from <= 6) {
            var to = from
            while (to < 6 && week[to + 1] == week[from]) to++
            val days = if (from == to) DAYS[from] else "${DAYS[from]}\u2013${DAYS[to]}"
            out += "$days ${if (week[from].isEmpty()) "Closed" else spansText(week[from])}"
            from = to + 1
        }
        return out
    }

    /** `closes 3 pm` while open; `opens 8 am`, `opens 7 am tomorrow` or `opens Mon 7 am` while closed. */
    fun status(now: LocalDateTime): String? {
        val minute = now.hour * 60 + now.minute
        val today = now.dayOfWeek.ordinal
        val yesterday = (today + 6) % 7
        if (week.all { it == listOf(Span(0, DAY)) }) return "open 24 hours"
        week[today].firstOrNull { minute >= it.start && minute < it.end }?.let { return "closes ${time(it.end)}" }
        week[yesterday].firstOrNull { it.end > DAY && minute + DAY < it.end }?.let { return "closes ${time(it.end)}" }
        week[today].filter { it.start > minute }.minByOrNull { it.start }?.let { return "opens ${time(it.start)}" }
        for (ahead in 1..7) {
            val spans = week[(today + ahead) % 7]
            val first = spans.minByOrNull { it.start } ?: continue
            return if (ahead == 1) "opens ${time(first.start)} tomorrow" else "opens ${DAYS[(today + ahead) % 7]} ${time(first.start)}"
        }
        return null
    }

    companion object {
        private const val DAY = 1440
        private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val dayCodes = listOf("mo", "tu", "we", "th", "fr", "sa", "su")
        private val timeRange = Regex("^(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})$")
        private val daysPart = Regex("^(mo|tu|we|th|fr|sa|su)(-(mo|tu|we|th|fr|sa|su))?(,(mo|tu|we|th|fr|sa|su)(-(mo|tu|we|th|fr|sa|su))?)*$")

        fun parse(hours: String?): HoursText? {
            val text = hours?.trim()?.lowercase() ?: return null
            if (text.isEmpty()) return null
            if (text == "24/7") return HoursText(List(7) { listOf(Span(0, DAY)) })
            val week = MutableList(7) { emptyList<Span>() }
            for (rawRule in text.split(';')) {
                val rule = rawRule.trim()
                if (rule.isEmpty()) continue
                val parts = rule.split(Regex("\\s+"))
                val first = parts.first()
                if (first == "ph" || first.startsWith("ph,") || first.endsWith(",ph")) continue
                val (days, rest) = if (daysPart.matches(first)) parseDays(first) to parts.drop(1) else (0..6).toList() to parts
                if (rest.size != 1) return null
                val spans = when (val times = rest.single()) {
                    "off", "closed" -> emptyList()
                    else -> times.split(',').map { parseRange(it) ?: return null }
                }
                days.forEach { week[it] = spans }
            }
            return HoursText(week)
        }

        /** `7 am`, `3 pm`, `7:30 am`, `12 pm` (noon), `12 am` (midnight); past midnight wraps. */
        fun time(minutes: Int): String {
            val m = minutes % DAY
            val h = m / 60
            val h12 = if (h % 12 == 0) 12 else h % 12
            val suffix = if (h < 12) "am" else "pm"
            return if (m % 60 == 0) "$h12 $suffix" else "$h12:${(m % 60).toString().padStart(2, '0')} $suffix"
        }

        private fun spansText(spans: List<Span>): String =
            if (spans == listOf(Span(0, DAY))) "Open 24 hours"
            else spans.joinToString(", ") { "${time(it.start)} \u2013 ${time(it.end)}" }

        /** `Weekends`, `Weekdays`, `Sat`, `Mon–Thu`, `Mon, Wed`. */
        private fun dayNames(days: List<Int>): String = when (days) {
            listOf(5, 6) -> "Weekends"
            listOf(0, 1, 2, 3, 4) -> "Weekdays"
            else -> runs(days).joinToString(", ") { (a, b) -> if (a == b) DAYS[a] else "${DAYS[a]}\u2013${DAYS[b]}" }
        }

        private fun runs(days: List<Int>): List<Pair<Int, Int>> {
            val out = mutableListOf<Pair<Int, Int>>()
            for (d in days.sorted()) {
                val last = out.lastOrNull()
                if (last != null && last.second == d - 1) out[out.lastIndex] = last.first to d else out += d to d
            }
            return out
        }

        private fun parseDays(text: String): List<Int> = text.split(',').flatMap { part ->
            val ends = part.split('-').map { dayCodes.indexOf(it) }
            if (ends.size == 1) ends else {
                val (from, to) = ends
                val count = (to - from + 7) % 7
                (0..count).map { (from + it) % 7 }
            }
        }

        private fun parseRange(text: String): Span? {
            val m = timeRange.find(text) ?: return null
            val (h1, m1, h2, m2) = m.destructured
            val start = h1.toInt() * 60 + m1.toInt()
            var end = h2.toInt() * 60 + m2.toInt()
            if (start >= DAY || end > DAY || m1.toInt() > 59 || m2.toInt() > 59) return null
            if (end <= start) end += DAY
            return Span(start, end)
        }
    }
}
