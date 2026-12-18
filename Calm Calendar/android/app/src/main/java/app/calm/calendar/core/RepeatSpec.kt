package app.calm.calendar.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The editor's repeat choices ↔ RRULE text: the presets menu and the "Custom repeat"
 * screen (every N days / weeks / months / years, weekdays, monthly by day / nth weekday /
 * last weekday, ends never / on a date / after N times). Recurrence owns the maths; this
 * only builds the small family of rules the editor offers and reads them back. A rule with
 * anything else in it is not understood ([parse] gives null) and is kept as it is.
 * Wording follows Meridian ("Weekly on Sat", "Monthly on the 3rd Saturday").
 */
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
                Monthly.NTH_WEEKDAY -> parts += "BYDAY=${nthOf(start)}${Recurrence.dayCode(start.dayOfWeek)}"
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

    /** "Weekly on Sat", "Every 2 weeks on Mon, Thu, 10 times", "Monthly on the last Friday". */
    fun describe(start: LocalDate): String {
        val n = interval.coerceAtLeast(1)
        val base = when (freq) {
            Freq.NONE -> return "Does not repeat"
            Freq.DAILY -> if (n == 1) "Daily" else "Every $n days"
            Freq.WEEKLY -> {
                val days = weekdays.ifEmpty { setOf(start.dayOfWeek) }.sorted()
                when {
                    n == 1 && days == WORKDAYS -> "Every weekday (Mon–Fri)"
                    n == 1 && days.size == 7 -> "Daily"
                    else -> (if (n == 1) "Weekly" else "Every $n weeks") + " on " + days.joinToString(", ") { shortDay(it) }
                }
            }
            Freq.MONTHLY -> (if (n == 1) "Monthly" else "Every $n months") + when (monthly) {
                Monthly.BY_DATE -> " on day ${start.dayOfMonth}"
                Monthly.NTH_WEEKDAY -> " on the ${ordinal(nthOf(start))} ${dayName(start.dayOfWeek)}"
                Monthly.LAST_WEEKDAY -> " on the last ${dayName(start.dayOfWeek)}"
            }
            Freq.YEARLY -> (if (n == 1) "Yearly" else "Every $n years") + " on ${start.dayOfMonth} ${monthName(start)}"
        }
        return base + when (ends) {
            Ends.NEVER -> ""
            Ends.AFTER -> if (count <= 1) ", once" else ", $count times"
            Ends.ON -> until?.let { ", until ${it.dayOfMonth} ${monthName(it).take(3)} ${it.year}" } ?: ""
        }
    }

    /** One entry of the editor's Repeat menu. */
    data class Preset(val label: String, val rule: String?)

    companion object {
        private val WORKDAYS = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        private val CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

        fun dayName(d: DayOfWeek) = d.name.lowercase().replaceFirstChar { it.uppercase() }
        fun shortDay(d: DayOfWeek) = dayName(d).take(3)
        fun monthName(d: LocalDate) = d.month.name.lowercase().replaceFirstChar { it.uppercase() }
        fun ordinal(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }
        /** Which week of its month a date falls in (1..5). */
        fun nthOf(d: LocalDate) = (d.dayOfMonth - 1) / 7 + 1
        /** True when no later week of the month has this weekday (so "last Friday" means this one). */
        fun isLastWeek(d: LocalDate) = d.dayOfMonth + 7 > d.lengthOfMonth()

        /** Meridian's Repeat menu for an event starting on [start] (Custom… is added by the UI). */
        fun presets(start: LocalDate): List<Preset> {
            fun p(s: RepeatSpec) = Preset(s.describe(start), s.toRrule(start))
            val out = mutableListOf(
                Preset("Does not repeat", null),
                p(RepeatSpec(Freq.DAILY)),
                p(RepeatSpec(Freq.WEEKLY, weekdays = WORKDAYS.toSet())),
                p(RepeatSpec(Freq.WEEKLY, weekdays = setOf(start.dayOfWeek))),
                p(RepeatSpec(Freq.MONTHLY)),
            )
            if (nthOf(start) <= 4) out += p(RepeatSpec(Freq.MONTHLY, monthly = Monthly.NTH_WEEKDAY))
            if (isLastWeek(start)) out += p(RepeatSpec(Freq.MONTHLY, monthly = Monthly.LAST_WEEKDAY))
            out += p(RepeatSpec(Freq.YEARLY))
            return out
        }

        /**
         * Lenient read (kept for callers that always want a spec): unknown parts are dropped.
         * The editor uses [parse], which refuses rules it can't show.
         */
        fun fromRrule(rule: String?, start: LocalDate): RepeatSpec {
            if (rule.isNullOrBlank()) return RepeatSpec()
            val r = Recurrence.Rule(rule)
            val freq = runCatching { Freq.valueOf(r.get("FREQ") ?: "") }.getOrDefault(Freq.NONE)
            val byday = r.get("BYDAY")?.split(',')?.map { it.trim() }.orEmpty()
            val weekdays = byday.mapNotNull { e -> CODES.indexOf(e.takeLast(2)).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) } }.toSet()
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

        /**
         * Strict read: the spec for a rule the custom-repeat screen can show exactly, a NONE
         * spec for no rule, null for anything else (BYSETPOS, BYHOUR, a monthly weekday that
         * isn't the start's own…), so such rules are described as "Custom rule" and kept.
         */
        fun parse(rule: String?, start: LocalDate): RepeatSpec? {
            if (rule.isNullOrBlank()) return RepeatSpec()
            val map = LinkedHashMap<String, String>()
            for (part in rule.trim().removePrefix("RRULE:").split(';')) {
                if (part.isBlank()) continue
                val i = part.indexOf('=')
                if (i <= 0) return null
                map[part.substring(0, i).trim().uppercase()] = part.substring(i + 1).trim().uppercase()
            }
            val freq = when (map["FREQ"]) {
                "DAILY" -> Freq.DAILY; "WEEKLY" -> Freq.WEEKLY; "MONTHLY" -> Freq.MONTHLY; "YEARLY" -> Freq.YEARLY
                else -> return null
            }
            var spec = RepeatSpec(freq, weekdays = if (freq == Freq.WEEKLY) setOf(start.dayOfWeek) else emptySet())
            for ((k, v) in map) {
                when (k) {
                    "FREQ", "WKST" -> {}
                    "INTERVAL" -> spec = spec.copy(interval = v.toIntOrNull()?.takeIf { it >= 1 } ?: return null)
                    "COUNT" -> spec = spec.copy(ends = Ends.AFTER, count = v.toIntOrNull()?.takeIf { it >= 1 } ?: return null)
                    "UNTIL" -> {
                        if (!Regex("^\\d{8}(T\\d{6}Z?)?$").matches(v)) return null
                        spec = spec.copy(ends = Ends.ON, until = runCatching { LocalDate.parse(v.take(8), DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() ?: return null)
                    }
                    "BYDAY" -> when (freq) {
                        Freq.WEEKLY -> {
                            val days = v.split(',').map { d -> CODES.indexOf(d.trim()).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) } ?: return null }
                            spec = spec.copy(weekdays = days.toSet())
                        }
                        Freq.MONTHLY -> {
                            val m = Regex("^(-1|[1-5])(MO|TU|WE|TH|FR|SA|SU)$").find(v) ?: return null
                            if (m.groupValues[2] != Recurrence.dayCode(start.dayOfWeek)) return null
                            spec = if (m.groupValues[1] == "-1") {
                                if (!isLastWeek(start)) return null
                                spec.copy(monthly = Monthly.LAST_WEEKDAY)
                            } else {
                                if (m.groupValues[1].toInt() != nthOf(start)) return null
                                spec.copy(monthly = Monthly.NTH_WEEKDAY)
                            }
                        }
                        else -> return null
                    }
                    "BYMONTHDAY" -> if (freq != Freq.MONTHLY || v.toIntOrNull() != start.dayOfMonth) return null
                    "BYMONTH" -> if (freq != Freq.YEARLY || v.toIntOrNull() != start.monthValue) return null
                    else -> return null
                }
            }
            return spec
        }

        /** Words for any rule: understood ones described, others "Custom rule". */
        fun describeRule(rule: String?, start: LocalDate): String =
            if (rule.isNullOrBlank()) "Does not repeat" else parse(rule, start)?.describe(start) ?: "Custom rule"

        /**
         * The rule after a new event's start date moved from [from] to [to] in the editor:
         * weekly follows the new weekday, monthly the new day. Rules [parse] can't read are
         * returned unchanged.
         */
        fun followStart(rule: String?, from: LocalDate, to: LocalDate): String? {
            if (rule == null || from == to) return rule
            var spec = parse(rule, from) ?: return rule
            if (spec.freq == Freq.WEEKLY) {
                spec = if (spec.weekdays.size <= 1) spec.copy(weekdays = setOf(to.dayOfWeek))
                else if (to.dayOfWeek !in spec.weekdays) spec.copy(weekdays = spec.weekdays - from.dayOfWeek + to.dayOfWeek)
                else spec
            }
            if (spec.freq == Freq.MONTHLY) {
                if (spec.monthly == Monthly.LAST_WEEKDAY && !isLastWeek(to)) spec = spec.copy(monthly = Monthly.NTH_WEEKDAY)
                if (spec.monthly == Monthly.NTH_WEEKDAY && nthOf(to) > 4) spec = spec.copy(monthly = Monthly.LAST_WEEKDAY)
            }
            return spec.toRrule(to)
        }
    }
}
