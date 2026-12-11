package app.calm.calendar.core

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Time rules (shared with the Mac app and the vectors):
 * - Timed values are wall-clock `YYYY-MM-DDTHH:MM:SS` plus an IANA zone.
 * - All-day values are `YYYY-MM-DD`; the end is exclusive.
 * - Durations are wall-clock.
 * - A wall-clock time inside a spring-forward gap resolves with the offset in
 *   force before the gap (01:30 → 02:30); in a fall-back overlap the earlier
 *   instant wins. `ZonedDateTime.ofLocal(..., null)` does exactly that.
 */
object Time {
    private val WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    private val VECTOR = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")
    private val META = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'")

    class TimeError(msg: String) : IllegalArgumentException(msg)

    /** Accepts `YYYY-MM-DD`, `YYYY-MM-DDTHH:MM` and `YYYY-MM-DDTHH:MM:SS`. */
    fun parseLocal(s: String): LocalDateTime {
        val t = s.trim()
        return try {
            when {
                t.length == 10 -> LocalDate.parse(t).atStartOfDay()
                t.length == 16 -> LocalDateTime.parse("$t:00")
                else -> LocalDateTime.parse(t.take(19))
            }
        } catch (e: Exception) {
            throw TimeError("'$s' is not a date or time")
        }
    }

    fun parseDate(s: String): LocalDate = parseLocal(s).toLocalDate()

    fun formatNaive(n: LocalDateTime, allDay: Boolean): String =
        if (allDay) n.toLocalDate().toString() else n.format(WALL)

    fun formatDate(d: LocalDate): String = d.toString()

    fun canonical(s: String, allDay: Boolean): String = formatNaive(parseLocal(s), allDay)

    fun parseZone(z: String): ZoneId = try {
        ZoneId.of(z)
    } catch (e: Exception) {
        throw TimeError("unknown time zone '$z'")
    }

    /** The zone a series is read in: UTC for all-day (dates are floating). */
    fun eventZone(tz: String?, allDay: Boolean): ZoneId =
        if (allDay) ZoneOffset.UTC else parseZone(tz ?: "UTC")

    fun resolve(zone: ZoneId, wall: LocalDateTime): ZonedDateTime = ZonedDateTime.ofLocal(wall, zone, null)

    fun wallDuration(start: LocalDateTime, end: LocalDateTime): Duration =
        Duration.between(start, end).let { if (it.isNegative) Duration.ZERO else it }

    fun exclusiveAllDayEnd(start: LocalDate, end: LocalDate): LocalDate =
        if (end.isAfter(start)) end else start.plusDays(1)

    fun vector(z: ZonedDateTime): String = z.format(VECTOR)

    fun nowMeta(now: java.time.Instant = java.time.Instant.now()): String =
        now.atZone(ZoneOffset.UTC).format(META)

    val MIDNIGHT: LocalTime = LocalTime.MIDNIGHT
}

/** One end of an occurrence: a date (all-day) or a resolved moment. */
sealed interface When : Comparable<When> {
    data class Day(val date: LocalDate) : When
    /** `wall` is the nominal wall-clock value; `at` the instant it resolved to. */
    data class At(val wall: LocalDateTime, val at: ZonedDateTime) : When

    val isDate get() = this is Day

    /** Sort key: all-day sorts as midnight UTC of its date. */
    fun epochSeconds(): Long = when (this) {
        is Day -> date.atStartOfDay().toEpochSecond(ZoneOffset.UTC)
        is At -> at.toEpochSecond()
    }

    override fun compareTo(other: When): Int = epochSeconds().compareTo(other.epochSeconds())

    /** `YYYY-MM-DD` or the event's own wall-clock value. */
    fun localString(): String = when (this) {
        is Day -> date.toString()
        is At -> Time.formatNaive(at.toLocalDateTime(), false)
    }

    fun vectorString(): String = when (this) {
        is Day -> date.toString()
        is At -> Time.vector(at)
    }

    /** Wall-clock in the viewer's zone (dates unchanged). */
    fun inZone(zone: ZoneId): LocalDateTime = when (this) {
        is Day -> date.atStartOfDay()
        is At -> at.withZoneSameInstant(zone).toLocalDateTime()
    }
}
