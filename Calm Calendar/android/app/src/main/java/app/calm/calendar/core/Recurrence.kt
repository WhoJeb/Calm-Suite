package app.calm.calendar.core

import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.RecurrenceRule
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Recurrence: turns one series (plus exdates and overrides) into concrete
 * occurrences in a range, and offers the rule-text tools series edits need.
 *
 * Expansion happens in WALL-CLOCK time: lib-recur gets the nominal start as a
 * floating DateTime, so each generated value is a nominal local time, which is
 * exactly a recurrence id. Only then is each occurrence resolved in the zone.
 */
object Recurrence {
    const val MAX_ITERATIONS = 20_000

    class BadRule(msg: String) : IllegalArgumentException(msg)

    data class SeriesInput(
        val start: String,
        val end: String,
        val timezone: String?,
        val allDay: Boolean,
        val rrule: String?,
        val exdates: List<String> = emptyList(),
    )

    data class OverrideInput(
        val recurrenceId: String,
        val start: String? = null,
        val end: String? = null,
        val allDay: Boolean? = null,
        val timezone: String? = null,
        val cancelled: Boolean = false,
        val detached: Boolean = false,
    )

    data class Instance(
        /** Nominal original start; null for a one-off. */
        val recurrenceId: String?,
        val start: When,
        val end: When,
        val overridden: Boolean,
    )

    /** `[from, to)` as wall-clock in [zone]. */
    data class Range(val from: LocalDateTime, val to: LocalDateTime, val zone: ZoneId)

    // -----------------------------------------------------------------------
    // Rule text
    // -----------------------------------------------------------------------

    class Rule(text: String) {
        private val parts: MutableList<Pair<String, String>> = text.trim().removePrefix("RRULE:")
            .split(';').mapNotNull { p ->
                val i = p.indexOf('=')
                if (i <= 0) null else p.substring(0, i).trim().uppercase() to p.substring(i + 1).trim()
            }.toMutableList()

        fun get(key: String): String? = parts.firstOrNull { it.first == key }?.second
        fun set(key: String, value: String) {
            val i = parts.indexOfFirst { it.first == key }
            if (i >= 0) parts[i] = key to value else parts.add(key to value)
        }
        fun remove(key: String) { parts.removeAll { it.first == key } }
        fun text(): String = parts.joinToString(";") { "${it.first}=${it.second}" }
    }

    private val UNTIL_DT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val UNTIL_D = DateTimeFormatter.ofPattern("yyyyMMdd")

    /** UNTIL as a wall-clock value in the event's zone (bare date = through that day). */
    fun untilWall(u: String, zone: ZoneId): LocalDateTime = try {
        when {
            u.endsWith("Z") -> LocalDateTime.parse(u.dropLast(1), UNTIL_DT).atZone(ZoneOffset.UTC)
                .withZoneSameInstant(zone).toLocalDateTime()
            u.length == 8 -> LocalDate.parse(u, UNTIL_D).atTime(23, 59, 59)
            else -> LocalDateTime.parse(u, UNTIL_DT)
        }
    } catch (e: Exception) {
        throw BadRule("bad UNTIL '$u'")
    }

    fun validate(rule: String, start: String, timezone: String?, allDay: Boolean) {
        Generator(rule, start, timezone, allDay)
    }

    /** Generates nominal wall-clock starts of a rule. */
    class Generator(rule: String, start: String, timezone: String?, val allDay: Boolean) {
        private val zone: ZoneId = Time.eventZone(timezone, allDay)
        val start: LocalDateTime = Time.parseLocal(start).let { if (allDay) it.toLocalDate().atStartOfDay() else it }
        private val until: LocalDateTime?
        private val hasCount: Boolean
        private val ruleText: String

        init {
            val r = Rule(rule)
            until = r.get("UNTIL")?.let { untilWall(it, zone) }
            r.remove("UNTIL")
            hasCount = r.get("COUNT") != null
            ruleText = r.text()
            try {
                RecurrenceRule(ruleText, RecurrenceRule.RfcMode.RFC5545_LAX)
            } catch (e: Exception) {
                throw BadRule("invalid repeat rule '$rule'")
            }
            if (Rule(rule).get("FREQ") == null) throw BadRule("repeat rule needs FREQ")
        }

        private fun toDmfs(n: LocalDateTime): DateTime =
            if (allDay) DateTime(n.year, n.monthValue - 1, n.dayOfMonth)
            else DateTime(n.year, n.monthValue - 1, n.dayOfMonth, n.hour, n.minute, n.second)

        private fun fromDmfs(d: DateTime): LocalDateTime =
            if (d.isAllDay) LocalDate.of(d.year, d.month + 1, d.dayOfMonth).atStartOfDay()
            else LocalDateTime.of(d.year, d.month + 1, d.dayOfMonth, d.hours, d.minutes, d.seconds)

        /** Nominal starts on or after [from] (null = from the start), in order. */
        fun sequence(from: LocalDateTime? = null): Sequence<LocalDateTime> = sequence {
            val it = RecurrenceRule(ruleText, RecurrenceRule.RfcMode.RFC5545_LAX).iterator(toDmfs(start))
            if (from != null && !hasCount && from.isAfter(start)) {
                it.fastForward(toDmfs(from.minusDays(1)))
            }
            var guard = 0
            while (it.hasNext() && guard++ < MAX_ITERATIONS) {
                val n = fromDmfs(it.nextDateTime())
                if (until != null && n.isAfter(until)) break
                if (from != null && n.isBefore(from)) continue
                yield(n)
            }
        }

        /** Nominal starts in `[from, to]` (both inclusive). */
        fun between(from: LocalDateTime, to: LocalDateTime): List<LocalDateTime> =
            sequence(from).takeWhile { !it.isAfter(to) }.toList()

        fun generates(x: LocalDateTime): Boolean = between(x, x).firstOrNull() == x

        fun firstOnOrAfter(from: LocalDateTime): LocalDateTime? = sequence(from).firstOrNull()

        /** Occurrences strictly before [x] (exdates count, as in RFC 5545's COUNT). */
        fun countBefore(x: LocalDateTime): Int = sequence().takeWhile { it.isBefore(x) }.count()
    }

    // -----------------------------------------------------------------------
    // Rule rewriting for series edits
    // -----------------------------------------------------------------------

    private val DAY_CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    fun dayCode(d: DayOfWeek) = DAY_CODES[d.value - 1]

    private fun splitByday(e: String): Pair<Int?, String> {
        val i = e.indexOfFirst { it.isLetter() }.let { if (it < 0) e.length else it }
        return e.substring(0, i).toIntOrNull() to e.substring(i).uppercase()
    }

    /** "2TU" style ordinal for a date; -1 (last) if [preferLast] and in the last week, or the 5th. */
    fun ordinalFor(d: LocalDate, preferLast: Boolean): String {
        val nth = (d.dayOfMonth - 1) / 7 + 1
        val last = d.dayOfMonth + 7 > d.lengthOfMonth()
        val n = if ((preferLast && last) || nth == 5) -1 else nth
        return "$n${dayCode(d.dayOfWeek)}"
    }

    /** Rewrite a rule after its series start moved from [old] to [new]. */
    fun shiftRule(rule: String, old: LocalDateTime, new: LocalDateTime, timezone: String?, allDay: Boolean): String {
        val r = Rule(rule)
        val delta = Duration.between(old, new)
        val days = java.time.temporal.ChronoUnit.DAYS.between(old.toLocalDate(), new.toLocalDate())
        if (days != 0L) {
            r.get("BYDAY")?.let { byday ->
                val entries = byday.split(',').map { splitByday(it) }
                val shifted = if (entries.size == 1 && entries[0].first != null) {
                    listOf(ordinalFor(new.toLocalDate(), (entries[0].first ?: 0) < 0))
                } else entries.map { (n, code) ->
                    val i = DAY_CODES.indexOf(code).coerceAtLeast(0)
                    val c = DAY_CODES[Math.floorMod(i + days, 7L).toInt()]
                    if (n != null) "$n$c" else c
                }
                r.set("BYDAY", shifted.joinToString(","))
            }
            r.get("BYMONTHDAY")?.let { bmd ->
                val values = bmd.split(',').mapNotNull { it.trim().toLongOrNull() }
                val shifted = if (values.size == 1) {
                    val isLast = new.dayOfMonth == new.toLocalDate().lengthOfMonth()
                    listOf(if (values[0] < 0 && isLast) values[0].toString() else new.dayOfMonth.toString())
                } else values.map { if (it > 0) (it + days).coerceIn(1, 31).toString() else it.toString() }
                r.set("BYMONTHDAY", shifted.joinToString(","))
            }
            r.get("BYMONTH")?.let { if (!it.contains(',')) r.set("BYMONTH", new.monthValue.toString()) }
        }
        r.get("UNTIL")?.let { u ->
            val zone = Time.eventZone(timezone, allDay)
            val shifted = when {
                u.length == 8 -> LocalDate.parse(u, UNTIL_D).plusDays(days).format(UNTIL_D)
                u.endsWith("Z") -> Time.resolve(zone, untilWall(u, zone).plus(delta))
                    .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().format(UNTIL_DT) + "Z"
                else -> untilWall(u, zone).plus(delta).format(UNTIL_DT)
            }
            r.set("UNTIL", shifted)
        }
        return r.text()
    }

    /** Make parts that normally come from the series start explicit, using [pattern]. */
    fun explicitRule(rule: String, pattern: LocalDate): String {
        val r = Rule(rule)
        fun has(k: String) = r.get(k) != null
        when (r.get("FREQ")) {
            "WEEKLY" -> if (!has("BYDAY")) r.set("BYDAY", dayCode(pattern.dayOfWeek))
            "MONTHLY" -> if (!has("BYDAY") && !has("BYMONTHDAY")) r.set("BYMONTHDAY", pattern.dayOfMonth.toString())
            "YEARLY" -> if (listOf("BYMONTH", "BYDAY", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO").none { has(it) }) {
                r.set("BYMONTH", pattern.monthValue.toString())
                r.set("BYMONTHDAY", pattern.dayOfMonth.toString())
            }
        }
        return r.text()
    }

    /** Replace COUNT/UNTIL so the series stops just before [x] (nominal). */
    fun endBefore(rule: String, x: LocalDateTime, countBefore: Int, allDay: Boolean): String {
        val r = Rule(rule)
        when {
            r.get("COUNT") != null -> r.set("COUNT", countBefore.toString())
            allDay -> r.set("UNTIL", x.toLocalDate().minusDays(1).format(UNTIL_D))
            else -> r.set("UNTIL", x.minusSeconds(1).format(UNTIL_DT))
        }
        return r.text()
    }

    /** The rule for the part of a series from the split point on. */
    fun restFrom(rule: String, countBefore: Int): String {
        val r = Rule(rule)
        r.get("COUNT")?.toIntOrNull()?.let { r.set("COUNT", (it - countBefore).coerceAtLeast(1).toString()) }
        return r.text()
    }

    // -----------------------------------------------------------------------
    // Expansion
    // -----------------------------------------------------------------------

    fun seriesDuration(start: String, end: String, allDay: Boolean): Duration {
        val d = Time.wallDuration(Time.parseLocal(start), Time.parseLocal(end))
        return if (allDay && d < Duration.ofDays(1)) Duration.ofDays(1) else d
    }

    fun span(start: LocalDateTime, end: LocalDateTime, allDay: Boolean, zone: ZoneId): Pair<When, When> {
        if (allDay) {
            return When.Day(start.toLocalDate()) to When.Day(Time.exclusiveAllDayEnd(start.toLocalDate(), end.toLocalDate()))
        }
        val s = Time.resolve(zone, start)
        val e = if (s.toLocalDateTime() != start) {
            s.plus(Time.wallDuration(start, end)) // started in a gap: keep the length
        } else {
            Time.resolve(zone, end).let { if (it.isBefore(s)) s else it }
        }
        val endWall = if (end.isBefore(start)) start else end
        return When.At(start, s) to When.At(endWall, e)
    }

    fun expand(series: SeriesInput, overrides: List<OverrideInput>, range: Range): List<Instance> {
        val allDay = series.allDay
        val zone = Time.eventZone(series.timezone, allDay)
        val startN = Time.parseLocal(series.start)
        val duration = seriesDuration(series.start, series.end, allDay)
        fun spanAt(s: LocalDateTime) = span(s, s.plus(duration), allDay, zone)

        val rule = series.rrule?.takeIf { it.isNotBlank() }
        if (rule == null) {
            val endN = Time.parseLocal(series.end)
            val (s, e) = if (allDay) spanAt(startN) else span(startN, endN, false, zone)
            return if (overlaps(s, e, range)) listOf(Instance(null, s, e, false)) else emptyList()
        }

        val exdates = series.exdates.mapNotNull { runCatching { Time.canonical(it, allDay) }.getOrNull() }.toSet()
        val byId = LinkedHashMap<String, OverrideInput>()
        for (o in overrides) byId[Time.canonical(o.recurrenceId, allDay)] = o

        val (winFrom, winTo) = if (allDay) {
            range.from.minus(duration).minusDays(1) to range.to.plusDays(1)
        } else {
            fun wall(n: LocalDateTime) = Time.resolve(range.zone, n).withZoneSameInstant(zone).toLocalDateTime()
            wall(range.from).minus(duration).minusDays(1) to wall(range.to).plusDays(1)
        }

        val gen = Generator(rule, series.start, series.timezone, allDay)
        val starts = gen.between(winFrom, winTo)
        val generated = starts.map { Time.formatNaive(it, allDay) }.toSet()

        val out = ArrayList<Instance>()
        for (local in starts) {
            val id = Time.formatNaive(local, allDay)
            if (id in exdates || byId.containsKey(id)) continue
            val (s, e) = spanAt(local)
            if (overlaps(s, e, range)) out.add(Instance(id, s, e, false))
        }
        for ((id, o) in byId) {
            if (o.cancelled || id in exdates) continue
            val idN = Time.parseLocal(id)
            val inWindow = !idN.isBefore(winFrom) && !idN.isAfter(winTo)
            val belongs = if (inWindow) id in generated else gen.generates(idN)
            if (!belongs && !o.detached) continue
            val oAllDay = o.allDay ?: allDay
            val oZone = when {
                oAllDay -> ZoneOffset.UTC
                o.timezone != null -> Time.parseZone(o.timezone)
                else -> zone
            }
            val sN = o.start?.let { Time.parseLocal(it) } ?: idN
            val eN = o.end?.let { Time.parseLocal(it) } ?: sN.plus(duration)
            val (s, e) = span(sN, eN, oAllDay, oZone)
            if (overlaps(s, e, range)) out.add(Instance(id, s, e, true))
        }
        out.sortBy { it.start.epochSeconds() }
        return out
    }

    fun overlaps(s: When, e: When, range: Range): Boolean = when {
        s is When.Day && e is When.Day -> {
            val from = range.from.toLocalDate()
            val to = if (range.to.toLocalTime() == Time.MIDNIGHT) range.to.toLocalDate() else range.to.toLocalDate().plusDays(1)
            val ed = if (e.date.isAfter(s.date)) e.date else s.date.plusDays(1)
            s.date.isBefore(to) && ed.isAfter(from)
        }
        s is When.At && e is When.At -> {
            val from = Time.resolve(range.zone, range.from).toInstant()
            val to = Time.resolve(range.zone, range.to).toInstant()
            val sm = s.at.toInstant()
            val em = e.at.toInstant()
            sm.isBefore(to) && (em.isAfter(from) || (!sm.isBefore(from) && sm == em))
        }
        else -> false
    }
}
