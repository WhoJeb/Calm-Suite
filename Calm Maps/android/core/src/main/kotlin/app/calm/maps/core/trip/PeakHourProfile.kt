package app.calm.maps.core.trip

import java.time.DayOfWeek
import java.time.LocalTime

/** Road types the peak profile tells apart. From OSM `highway`: motorway; trunk, primary and secondary; the rest. */
enum class RoadClass { MOTORWAY, ARTERIAL, LOCAL }

/** Whether a road lies in a central business district (Melbourne CBD) or anywhere else. */
enum class AreaKind { CBD, OTHER }

/**
 * Built-in time-of-week slowdowns, standing in for traffic data nobody gives away
 * (ADR 0007 decision 4a). Written into Valhalla's predicted-speed slots when the phone builds a
 * city's route files.
 *
 * ROUGH DEFAULTS, TO TUNE ON REAL DRIVES. Victorian weekday peaks are assumed (Melbourne). Public
 * holidays and school holidays are not known here: a holiday Monday is treated as a weekday.
 */
object PeakHourProfile {
    val MORNING_PEAK_START: LocalTime = LocalTime.of(7, 0)
    val MORNING_PEAK_END: LocalTime = LocalTime.of(9, 30)
    val EVENING_PEAK_START: LocalTime = LocalTime.of(16, 0)
    val EVENING_PEAK_END: LocalTime = LocalTime.of(18, 30)

    /** Share of free-flow speed at peak. Any road in the CBD. */
    const val CBD_PEAK = 0.6

    /** Arterials outside the CBD at peak. */
    const val ARTERIAL_PEAK = 0.7

    /** Motorways outside the CBD at peak: slower, but less than arterials. */
    const val MOTORWAY_PEAK = 0.85

    /** Local streets outside the CBD at peak (unchanged for now). */
    const val LOCAL_PEAK = 1.0

    /**
     * Multiply a road's typical speed by this for the given local day and time (1.0 = no slowdown).
     * Peaks are weekdays only, start inclusive, end exclusive. Outside them the factor is 1.0.
     */
    fun speedFactor(road: RoadClass, area: AreaKind, day: DayOfWeek, time: LocalTime): Double {
        if (!isPeak(day, time)) return 1.0
        if (area == AreaKind.CBD) return CBD_PEAK
        return when (road) {
            RoadClass.MOTORWAY -> MOTORWAY_PEAK
            RoadClass.ARTERIAL -> ARTERIAL_PEAK
            RoadClass.LOCAL -> LOCAL_PEAK
        }
    }

    private fun isPeak(day: DayOfWeek, time: LocalTime): Boolean {
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false
        return time.isIn(MORNING_PEAK_START, MORNING_PEAK_END) || time.isIn(EVENING_PEAK_START, EVENING_PEAK_END)
    }

    private fun LocalTime.isIn(start: LocalTime, end: LocalTime) = !isBefore(start) && isBefore(end)
}
