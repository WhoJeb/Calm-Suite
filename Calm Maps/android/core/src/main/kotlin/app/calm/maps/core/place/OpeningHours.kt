package app.calm.maps.core.place

import java.time.LocalDateTime

/**
 * The common subset of OSM `opening_hours`: `24/7`; rules separated by `;`, each with optional weekdays
 * (`Mo-Fr`, `Sa,Su`, `Fr-Mo`) and comma-separated times (`07:00-15:00`, past midnight `18:00-02:00`) or `off`.
 * A later rule replaces earlier ones for the days it names. Public-holiday (`PH`) rules are left out, since
 * holidays aren't known here. Anything else is unknown: open-now is never guessed (ADR 0006 decision 6).
 */
object OpeningHours {
    private val dayCodes = listOf("mo", "tu", "we", "th", "fr", "sa", "su")
    private val timeRange = Regex("^(\\d{1,2}):(\\d{2})-(\\d{1,2}):(\\d{2})$")
    private val daysPart = Regex("^(mo|tu|we|th|fr|sa|su)(-(mo|tu|we|th|fr|sa|su))?(,(mo|tu|we|th|fr|sa|su)(-(mo|tu|we|th|fr|sa|su))?)*$")

    /** Minutes from the start of a day; `end` may pass 1440 for hours past midnight. */
    private data class Span(val start: Int, val end: Int)

    /** True if open at [localTime] (the place's own wall-clock time), false if closed, null if unknown. */
    fun isOpen(hours: String, localTime: LocalDateTime): Boolean? {
        val week = parse(hours) ?: return null
        val minute = localTime.hour * 60 + localTime.minute
        val today = localTime.dayOfWeek.ordinal
        val yesterday = (today + 6) % 7
        val openToday = week[today].any { minute >= it.start && minute < it.end }
        val spillFromYesterday = week[yesterday].any { it.end > 1440 && minute + 1440 < it.end }
        return openToday || spillFromYesterday
    }

    /** The spans for each weekday, Monday first, or null if the text isn't in the supported subset. */
    private fun parse(hours: String): List<List<Span>>? {
        val text = hours.trim().lowercase()
        if (text.isEmpty()) return null
        if (text == "24/7") return List(7) { listOf(Span(0, 1440)) }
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
        return week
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
        if (start >= 1440 || end > 1440 || m1.toInt() > 59 || m2.toInt() > 59) return null
        if (end <= start) end += 1440
        return Span(start, end)
    }
}
