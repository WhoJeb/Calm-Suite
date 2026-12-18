package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Whether a school zone's lower limit applies right now. */
enum class SchoolZoneStatus { ACTIVE, INACTIVE, UNSURE }

/** A daily window when time-based school zones apply; [start] inclusive, [end] exclusive. */
data class SchoolZoneWindow(val start: LocalTime, val end: LocalTime) {
    operator fun contains(time: LocalTime): Boolean = !time.isBefore(start) && time.isBefore(end)
}

/** A school term, both days inclusive. */
data class SchoolTerm(val first: LocalDate, val last: LocalDate) {
    operator fun contains(date: LocalDate): Boolean = !date.isBefore(first) && !date.isAfter(last)
}

/**
 * One state's entry in the bundled school-zone calendar (ADR 0008 point 5).
 *
 * @property terms term dates by year. A year missing here is unknown: zone hours on a weekday are then "unsure".
 * @property publicHolidays public holidays by year that can fall in term; zones don't apply on them.
 */
data class SchoolZoneCalendar(
    val windows: List<SchoolZoneWindow>,
    val terms: Map<Int, List<SchoolTerm>> = emptyMap(),
    val publicHolidays: Map<Int, Set<LocalDate>> = emptyMap(),
)

private fun window(start: String, end: String) = SchoolZoneWindow(LocalTime.parse(start), LocalTime.parse(end))
private fun term(first: String, last: String) = SchoolTerm(LocalDate.parse(first), LocalDate.parse(last))
private fun days(vararg dates: String) = dates.map(LocalDate::parse).toSet()

/**
 * The bundled per-state calendar. Needs a yearly data update (term dates and holidays for the next year).
 *
 * States missing here (SA, TAS, ACT, NT) always give "unsure":
 * - SA's school zones apply "when children are present", not by the clock.
 * - TAS, ACT and NT have no entry yet.
 */
val SCHOOL_ZONE_CALENDARS: Map<AuState, SchoolZoneCalendar> = mapOf(
    // Victoria (home state). Time-based zones: 8:00–9:30 and 14:30–16:00 on weekdays in Victorian
    // school terms, not on public holidays. Source: Department of Transport and Planning,
    // https://transport.vic.gov.au/road-rules-and-safety/school-zones (checked 2026-12-19).
    AuState.VIC to SchoolZoneCalendar(
        windows = listOf(window("08:00", "09:30"), window("14:30", "16:00")),
        // Term dates as published (Term 1 starts the teachers' day; students start a day later).
        // Source: https://www.vic.gov.au/school-term-dates-and-holidays-victoria (checked 2026-12-19).
        // TODO yearly: add 2028 when published. Until then 2028 zone hours read as "check signs".
        terms = mapOf(
            2026 to listOf(
                term("2026-01-27", "2026-04-02"),
                term("2026-04-20", "2026-06-26"),
                term("2026-07-13", "2026-09-18"),
                term("2026-10-05", "2026-12-18"),
            ),
            2027 to listOf(
                term("2027-01-27", "2027-03-25"),
                term("2027-04-12", "2027-06-25"),
                term("2027-07-12", "2027-09-17"),
                term("2027-10-04", "2027-12-17"),
            ),
        ),
        // Victorian public holidays (Business Victoria, Public Holidays Act 1993). Only weekdays that can
        // fall in term matter. Melbourne Cup is listed as statewide; some country councils swap it for a
        // local day, which this calendar doesn't know about.
        publicHolidays = mapOf(
            2026 to days(
                "2026-01-01", "2026-01-26", "2026-03-09", "2026-04-03", "2026-04-06",
                "2026-06-08", "2026-09-25", "2026-11-03", "2026-12-25", "2026-12-28",
            ),
            2027 to days(
                "2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29",
                "2027-06-14", "2027-11-02", "2027-12-27", "2027-12-28",
                // AFL Grand Final eve is listed as Friday 24 September 2027 (TBC); school holidays anyway.
            ),
        ),
    ),
    // NSW: 8:00–9:30 and 14:30–16:00 on school days (a few non-standard zones show their own times).
    // Source: https://www.transport.nsw.gov.au/roadsafety/community/schools/school-zones (checked 2026-12-19).
    // TODO: NSW term dates. Without them, zone hours read as "check signs".
    AuState.NSW to SchoolZoneCalendar(windows = listOf(window("08:00", "09:30"), window("14:30", "16:00"))),
    // QLD: standard 7:00–9:00 and 14:00–16:00; some councils outside South East Queensland use other
    // times (e.g. 7:30–9:30). Source: https://www.qld.gov.au/transport/safety/rules/school-zone-speed-limits-and-signs
    // (checked 2026-12-19). TODO: QLD term dates.
    AuState.QLD to SchoolZoneCalendar(windows = listOf(window("07:00", "09:00"), window("14:00", "16:00"))),
    // WA: 7:30–9:00 and 14:30–16:00 on school days. Source: CarExpert / Drive summaries of WA rules, 2024
    // (https://www.carexpert.com.au/car-news/school-zone-speed-limits-and-fines-in-australia-everything-you-need-to-know);
    // TODO: confirm against Main Roads WA, and add WA term dates.
    AuState.WA to SchoolZoneCalendar(windows = listOf(window("07:30", "09:00"), window("14:30", "16:00"))),
)

/**
 * Whether a school zone applies now (ADR 0008 point 5). Pure: the local time is passed in.
 *
 * @param at local date and time in the state the road is in.
 * @param zoneLimitKmh the zone's lower limit; null when it couldn't be read, which makes the answer unsure.
 */
fun schoolZoneStatus(
    state: AuState,
    at: LocalDateTime,
    zoneLimitKmh: Int?,
    calendars: Map<AuState, SchoolZoneCalendar> = SCHOOL_ZONE_CALENDARS,
): SchoolZoneStatus {
    val calendar = calendars[state] ?: return SchoolZoneStatus.UNSURE
    if (zoneLimitKmh == null) return SchoolZoneStatus.UNSURE

    val date = at.toLocalDate()
    if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) return SchoolZoneStatus.INACTIVE
    if (calendar.windows.none { at.toLocalTime() in it }) return SchoolZoneStatus.INACTIVE

    val terms = calendar.terms[date.year] ?: return SchoolZoneStatus.UNSURE
    val holidays = calendar.publicHolidays[date.year].orEmpty()
    val schoolDay = terms.any { date in it } && date !in holidays
    return if (schoolDay) SchoolZoneStatus.ACTIVE else SchoolZoneStatus.INACTIVE
}
