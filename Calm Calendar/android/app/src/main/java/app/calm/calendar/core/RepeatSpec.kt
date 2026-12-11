package app.calm.calendar.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The editor's repeat picker ↔ RRULE text. */
data class RepeatSpec(
    val freq: Freq = Freq.NONE,
    val interval: Int = 1,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val monthly: Monthly = Monthly.BY_DATE,
    val ends: Ends = Ends.NEVER,
    val count: Int = 10,
    val until: LocalDate? = null,
) {
    enum class Freq { NONE, DAILY, WEEKLY, MONTHLY, YEARLY }
    enum class Monthly { BY_DATE, NTH_WEEKDAY, LAST_WEEKDAY }
    enum class Ends { NEVER, AFTER, ON }

    fun toRrule(start: LocalDate): String? {
        if (freq == Freq.NONE) return null
        val parts = mutableListOf("FREQ=${freq.name}")
        if (interval > 1) parts += "INTERVAL=$interval"
        when (freq) {
            Freq.WEEKLY -> {
                val days = weekdays.ifEmpty { setOf(start.dayOfWeek) }
                if (days != setOf(start.dayOfWeek)) parts += "BYDAY=" + days.sorted().joinToString(",") { Recurrence.dayCode(it) }
            }
            Freq.MONTHLY -> when (monthly) {
                Monthly.BY_DATE -> {}
                Monthly.NTH_WEEKDAY -> parts += "BYDAY=${(start.dayOfMonth - 1) / 7 + 1}${Recurrence.dayCode(start.dayOfWeek)}"
                Monthly.LAST_WEEKDAY -> parts += "BYDAY=-1${Recurrence.dayCode(start.dayOfWeek)}"
            }
            else -> {}
        }
        when (ends) {
            Ends.NEVER -> {}
            Ends.AFTER -> parts += "COUNT=${count.coerceAtLeast(1)}"
            Ends.ON -> until?.let { parts += "UNTIL=" + it.format(DateTimeFormatter.BASIC_ISO_DATE) }
        }
        return parts.joinToString(";")
    }

    fun describe(start: LocalDate): String {
        val every = if (interval > 1) "Every $interval " else "Every "
        val base = when (freq) {
            Freq.NONE -> return "Does not repeat"
            Freq.DAILY -> if (interval > 1) "${every}days" else "Every day"
            Freq.WEEKLY -> {
                val days = weekdays.ifEmpty { setOf(start.dayOfWeek) }.sorted()
                (if (interval > 1) "${every}weeks on " else "Weekly on ") + days.joinToString(", ") { it.name.take(3).lowercase().replaceFirstChar { c -> c.uppercase() } }
            }
            Freq.MONTHLY -> (if (interval > 1) "${every}months" else "Monthly") + when (monthly) {
                Monthly.BY_DATE -> " on day ${start.dayOfMonth}"
                Monthly.NTH_WEEKDAY -> " on the ${ordinal((start.dayOfMonth - 1) / 7 + 1)} ${dayName(start.dayOfWeek)}"
                Monthly.LAST_WEEKDAY -> " on the last ${dayName(start.dayOfWeek)}"
            }
            Freq.YEARLY -> if (interval > 1) "${every}years" else "Every year"
        }
        return base + when (ends) {
            Ends.NEVER -> ""
            Ends.AFTER -> ", $count times"
            Ends.ON -> until?.let { ", until $it" } ?: ""
        }
    }

    companion object {
        fun dayName(d: DayOfWeek) = d.name.lowercase().replaceFirstChar { it.uppercase() }
        fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }

        fun fromRrule(rule: String?, start: LocalDate): RepeatSpec {
            if (rule.isNullOrBlank()) return RepeatSpec()
            val r = Recurrence.Rule(rule)
            val freq = runCatching { Freq.valueOf(r.get("FREQ") ?: "") }.getOrDefault(Freq.NONE)
            val codes = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
            val byday = r.get("BYDAY")?.split(',')?.map { it.trim() }.orEmpty()
            val weekdays = byday.mapNotNull { e -> codes.indexOf(e.takeLast(2)).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) } }.toSet()
            val monthly = when {
                byday.size == 1 && byday[0].startsWith("-1") -> Monthly.LAST_WEEKDAY
                byday.size == 1 && byday[0].length > 2 -> Monthly.NTH_WEEKDAY
                else -> Monthly.BY_DATE
            }
            val until = r.get("UNTIL")?.let { u -> runCatching { LocalDate.parse(u.take(8), DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() }
            val count = r.get("COUNT")?.toIntOrNull()
            return RepeatSpec(
                freq = freq, interval = r.get("INTERVAL")?.toIntOrNull() ?: 1,
                weekdays = if (freq == Freq.WEEKLY) weekdays.ifEmpty { setOf(start.dayOfWeek) } else emptySet(),
                monthly = monthly,
                ends = when { count != null -> Ends.AFTER; until != null -> Ends.ON; else -> Ends.NEVER },
                count = count ?: 10, until = until,
            )
        }
    }
}
