package app.calm.maps.core.trip

import app.calm.maps.core.driving.SCHOOL_ZONE_CALENDARS
import app.calm.maps.core.geo.AuState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** Road types the peak profile tells apart. From OSM `highway`: motorway; trunk, primary and secondary; the rest. */
enum class RoadClass { MOTORWAY, ARTERIAL, LOCAL }

/** Whether a road lies in a central business district (Melbourne CBD), the inner suburbs around it, or elsewhere. */
enum class AreaKind { CBD, INNER, OTHER }

/**
 * Built-in time-of-week slowdowns, standing in for traffic data nobody gives away
 * (ADR 0007 decision 4a). Written into Valhalla's predicted-speed slots when the phone builds a
 * city's route files.
 *
 * ROUGH DEFAULTS, TO TUNE ON REAL DRIVES. Victorian weekday peaks are assumed (Melbourne). Victorian public
 * holidays count as days with no peak ([VIC_PUBLIC_HOLIDAYS], the list the school-zone calendar keeps). School
 * holidays are not told apart: they are lighter, but still have peaks.
 */
object PeakHourProfile {
    val MORNING_PEAK_START: LocalTime = LocalTime.of(7, 0)
    val MORNING_PEAK_END: LocalTime = LocalTime.of(9, 30)
    val EVENING_PEAK_START: LocalTime = LocalTime.of(16, 0)
    val EVENING_PEAK_END: LocalTime = LocalTime.of(18, 30)

    /** Share of free-flow speed at peak. Main roads (and motorways) in the CBD. */
    const val CBD_PEAK = 0.6

    /** Local streets and lanes in the CBD at peak: queues back up into them, but less than on the main roads. */
    const val CBD_LOCAL_PEAK = 0.75

    /** Local streets in the inner suburbs at peak: rat-runs and school traffic. */
    const val INNER_LOCAL_PEAK = 0.85

    /** Arterials outside the CBD at peak. */
    const val ARTERIAL_PEAK = 0.7

    /** Motorways outside the CBD at peak: slower, but less than arterials. */
    const val MOTORWAY_PEAK = 0.85

    /** Local streets in the outer suburbs and country at peak: unchanged. */
    const val LOCAL_PEAK = 1.0

    /** Victorian public holidays on weekdays, by date: no peak on these. */
    val VIC_PUBLIC_HOLIDAYS: Set<LocalDate> =
        SCHOOL_ZONE_CALENDARS[AuState.VIC]?.publicHolidays?.values?.flatten()?.toSet().orEmpty()

    /**
     * Multiply a road's typical speed by this for the given local day and time (1.0 = no slowdown).
     * Peaks are weekdays only, start inclusive, end exclusive. Outside them the factor is 1.0.
     */
    fun speedFactor(road: RoadClass, area: AreaKind, day: DayOfWeek, time: LocalTime): Double {
        if (!isPeak(day, time)) return 1.0
        return when (road) {
            RoadClass.LOCAL -> when (area) {
                AreaKind.CBD -> CBD_LOCAL_PEAK
                AreaKind.INNER -> INNER_LOCAL_PEAK
                AreaKind.OTHER -> LOCAL_PEAK
            }
            RoadClass.MOTORWAY -> if (area == AreaKind.CBD) CBD_PEAK else MOTORWAY_PEAK
            RoadClass.ARTERIAL -> if (area == AreaKind.CBD) CBD_PEAK else ARTERIAL_PEAK
        }
    }

    /** As above for a local [date]: a public holiday in [holidays] has no peak. */
    fun speedFactor(
        road: RoadClass,
        area: AreaKind,
        date: LocalDate,
        time: LocalTime,
        holidays: Set<LocalDate> = VIC_PUBLIC_HOLIDAYS,
    ): Double = if (date in holidays) 1.0 else speedFactor(road, area, date.dayOfWeek, time)

    private fun isPeak(day: DayOfWeek, time: LocalTime): Boolean {
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false
        return time.isIn(MORNING_PEAK_START, MORNING_PEAK_END) || time.isIn(EVENING_PEAK_START, EVENING_PEAK_END)
    }

    private fun LocalTime.isIn(start: LocalTime, end: LocalTime) = !isBefore(start) && isBefore(end)
}
