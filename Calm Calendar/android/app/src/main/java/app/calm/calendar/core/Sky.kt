package app.calm.calendar.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Sunrise and sunset for one date and place, or a polar day / polar night. */
sealed interface SunTimes {
    data class Normal(val sunrise: Instant, val sunset: Instant) : SunTimes
    /** The sun never sets on this date (midnight sun). */
    data object AlwaysDay : SunTimes
    /** The sun never rises on this date (polar night). */
    data object AlwaysNight : SunTimes
}

/**
 * NOAA solar equations (the "General Solar Position Calculations" spreadsheet), accurate to
 * about a minute between ±72° latitude. Sunrise/sunset is when the sun's upper limb, with
 * standard refraction, touches the horizon (zenith 90.833°).
 */
object Sun {
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    /**
     * Sunrise and sunset for [date] at [latitude]/[longitude] (degrees, east positive), or
     * null for either when the sun doesn't cross the horizon that day. [date] is the local
     * calendar date; the result is the sunrise/sunset around that place's solar noon.
     */
    fun riseSet(date: LocalDate, latitude: Double, longitude: Double): Pair<Instant, Instant>? =
        (times(date, latitude, longitude) as? SunTimes.Normal)?.let { it.sunrise to it.sunset }

    fun times(date: LocalDate, latitude: Double, longitude: Double): SunTimes {
        val midnightUtc = date.atStartOfDay(ZoneOffset.UTC).toInstant()
        // First pass at the place's approximate solar noon, then refine each event at its own time.
        val noon = event(date, latitude, longitude, 720.0 - 4 * longitude, 0) ?: return polar(date, latitude, longitude)
        val rise = event(date, latitude, longitude, noon.first, -1)
        val set = event(date, latitude, longitude, noon.first, +1)
        if (rise == null || set == null) return polar(date, latitude, longitude)
        val riseMin = event(date, latitude, longitude, rise.first, -1)?.first ?: rise.first
        val setMin = event(date, latitude, longitude, set.first, +1)?.first ?: set.first
        return SunTimes.Normal(
            midnightUtc.plusMillis((riseMin * 60_000).toLong()),
            midnightUtc.plusMillis((setMin * 60_000).toLong()),
        )
    }

    private fun polar(date: LocalDate, latitude: Double, longitude: Double): SunTimes {
        val cosHa = solar(date, 720.0 - 4 * longitude).let { (_, decl) -> cosHourAngle(latitude, decl) }
        return if (cosHa < -1) SunTimes.AlwaysDay else SunTimes.AlwaysNight
    }

    /**
     * Minutes after 00:00 UTC of [date] for solar noon (side 0), sunrise (-1) or sunset (+1),
     * computed with the sun's position at [atMinutes]. Null when the sun stays above or below.
     */
    private fun event(date: LocalDate, latitude: Double, longitude: Double, atMinutes: Double, side: Int): Pair<Double, Double>? {
        val (eqTime, decl) = solar(date, atMinutes)
        val noon = 720.0 - 4 * longitude - eqTime
        if (side == 0) return noon to 0.0
        val cosHa = cosHourAngle(latitude, decl)
        if (cosHa > 1 || cosHa < -1) return null
        val ha = deg(acos(cosHa))
        return (noon + side * 4 * ha) to ha
    }

    private fun cosHourAngle(latitude: Double, decl: Double) =
        cos(rad(90.833)) / (cos(rad(latitude)) * cos(rad(decl))) - tan(rad(latitude)) * tan(rad(decl))

    /** Equation of time (minutes) and solar declination (degrees) at [minutes] after 00:00 UTC of [date]. */
    private fun solar(date: LocalDate, minutes: Double): Pair<Double, Double> {
        val jd = date.toEpochDay() + 2440587.5 + minutes / 1440.0
        val t = (jd - 2451545.0) / 36525.0
        val l0 = ((280.46646 + t * (36000.76983 + t * 0.0003032)) % 360 + 360) % 360
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val c = sin(rad(m)) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(rad(2 * m)) * (0.019993 - 0.000101 * t) + sin(rad(3 * m)) * 0.000289
        val trueLong = l0 + c
        val omega = 125.04 - 1934.136 * t
        val appLong = trueLong - 0.00569 - 0.00478 * sin(rad(omega))
        val meanObliq = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60
        val obliq = meanObliq + 0.00256 * cos(rad(omega))
        val decl = deg(asin(sin(rad(obliq)) * sin(rad(appLong))))
        val y = tan(rad(obliq / 2)).let { it * it }
        val eqTime = 4 * deg(
            y * sin(2 * rad(l0)) - 2 * e * sin(rad(m)) + 4 * e * y * sin(rad(m)) * cos(2 * rad(l0)) -
                0.5 * y * y * sin(4 * rad(l0)) - 1.25 * e * e * sin(2 * rad(m)),
        )
        return eqTime to decl
    }
}

/** Where the sky is computed for: a representative city for the device's time zone. No GPS. */
data class SkyPlace(val latitude: Double, val longitude: Double, val city: String?)

object SkyPlaces {
    private val table: Map<String, SkyPlace> = listOf(
        // Australia & Pacific
        "Australia/Sydney" to Triple(-33.87, 151.21, "Sydney"),
        "Australia/Melbourne" to Triple(-37.81, 144.96, "Melbourne"),
        "Australia/Brisbane" to Triple(-27.47, 153.03, "Brisbane"),
        "Australia/Perth" to Triple(-31.95, 115.86, "Perth"),
        "Australia/Adelaide" to Triple(-34.93, 138.60, "Adelaide"),
        "Australia/Hobart" to Triple(-42.88, 147.33, "Hobart"),
        "Australia/Darwin" to Triple(-12.46, 130.84, "Darwin"),
        "Australia/Canberra" to Triple(-35.28, 149.13, "Canberra"),
        "Australia/ACT" to Triple(-35.28, 149.13, "Canberra"),
        "Australia/NSW" to Triple(-33.87, 151.21, "Sydney"),
        "Australia/Victoria" to Triple(-37.81, 144.96, "Melbourne"),
        "Australia/Queensland" to Triple(-27.47, 153.03, "Brisbane"),
        "Australia/West" to Triple(-31.95, 115.86, "Perth"),
        "Australia/South" to Triple(-34.93, 138.60, "Adelaide"),
        "Australia/Tasmania" to Triple(-42.88, 147.33, "Hobart"),
        "Australia/North" to Triple(-12.46, 130.84, "Darwin"),
        "Australia/Lord_Howe" to Triple(-31.55, 159.08, "Lord Howe Island"),
        "Australia/Broken_Hill" to Triple(-31.95, 141.45, "Broken Hill"),
        "Australia/Lindeman" to Triple(-20.27, 149.00, "Whitsundays"),
        "Australia/Eucla" to Triple(-31.68, 128.88, "Eucla"),
        "Pacific/Auckland" to Triple(-36.85, 174.76, "Auckland"),
        "NZ" to Triple(-36.85, 174.76, "Auckland"),
        "Pacific/Chatham" to Triple(-43.95, -176.55, "Chatham Islands"),
        "Pacific/Fiji" to Triple(-18.14, 178.44, "Suva"),
        "Pacific/Honolulu" to Triple(21.31, -157.86, "Honolulu"),
        // Asia
        "Asia/Tokyo" to Triple(35.68, 139.69, "Tokyo"),
        "Asia/Seoul" to Triple(37.57, 126.98, "Seoul"),
        "Asia/Shanghai" to Triple(31.23, 121.47, "Shanghai"),
        "Asia/Hong_Kong" to Triple(22.32, 114.17, "Hong Kong"),
        "Asia/Taipei" to Triple(25.03, 121.57, "Taipei"),
        "Asia/Singapore" to Triple(1.35, 103.82, "Singapore"),
        "Asia/Kuala_Lumpur" to Triple(3.14, 101.69, "Kuala Lumpur"),
        "Asia/Bangkok" to Triple(13.76, 100.50, "Bangkok"),
        "Asia/Jakarta" to Triple(-6.21, 106.85, "Jakarta"),
        "Asia/Makassar" to Triple(-8.65, 115.22, "Bali"),
        "Asia/Manila" to Triple(14.60, 120.98, "Manila"),
        "Asia/Ho_Chi_Minh" to Triple(10.82, 106.63, "Ho Chi Minh City"),
        "Asia/Kolkata" to Triple(19.08, 72.88, "Mumbai"),
        "Asia/Calcutta" to Triple(19.08, 72.88, "Mumbai"),
        "Asia/Dubai" to Triple(25.20, 55.27, "Dubai"),
        "Asia/Karachi" to Triple(24.86, 67.01, "Karachi"),
        "Asia/Dhaka" to Triple(23.81, 90.41, "Dhaka"),
        "Asia/Kathmandu" to Triple(27.72, 85.32, "Kathmandu"),
        "Asia/Colombo" to Triple(6.93, 79.86, "Colombo"),
        "Asia/Jerusalem" to Triple(31.77, 35.21, "Jerusalem"),
        "Asia/Tehran" to Triple(35.69, 51.39, "Tehran"),
        "Asia/Riyadh" to Triple(24.71, 46.68, "Riyadh"),
        // Europe
        "Europe/London" to Triple(51.51, -0.13, "London"),
        "Europe/Dublin" to Triple(53.35, -6.26, "Dublin"),
        "Europe/Lisbon" to Triple(38.72, -9.14, "Lisbon"),
        "Europe/Paris" to Triple(48.86, 2.35, "Paris"),
        "Europe/Berlin" to Triple(52.52, 13.40, "Berlin"),
        "Europe/Madrid" to Triple(40.42, -3.70, "Madrid"),
        "Europe/Rome" to Triple(41.90, 12.50, "Rome"),
        "Europe/Amsterdam" to Triple(52.37, 4.90, "Amsterdam"),
        "Europe/Brussels" to Triple(50.85, 4.35, "Brussels"),
        "Europe/Zurich" to Triple(47.38, 8.54, "Zurich"),
        "Europe/Vienna" to Triple(48.21, 16.37, "Vienna"),
        "Europe/Stockholm" to Triple(59.33, 18.07, "Stockholm"),
        "Europe/Oslo" to Triple(59.91, 10.75, "Oslo"),
        "Europe/Copenhagen" to Triple(55.68, 12.57, "Copenhagen"),
        "Europe/Helsinki" to Triple(60.17, 24.94, "Helsinki"),
        "Europe/Warsaw" to Triple(52.23, 21.01, "Warsaw"),
        "Europe/Prague" to Triple(50.08, 14.44, "Prague"),
        "Europe/Budapest" to Triple(47.50, 19.04, "Budapest"),
        "Europe/Athens" to Triple(37.98, 23.73, "Athens"),
        "Europe/Istanbul" to Triple(41.01, 28.98, "Istanbul"),
        "Europe/Kyiv" to Triple(50.45, 30.52, "Kyiv"),
        "Europe/Kiev" to Triple(50.45, 30.52, "Kyiv"),
        "Europe/Moscow" to Triple(55.76, 37.62, "Moscow"),
        "Atlantic/Reykjavik" to Triple(64.15, -21.94, "Reykjavík"),
        // Americas
        "America/New_York" to Triple(40.71, -74.01, "New York"),
        "America/Toronto" to Triple(43.65, -79.38, "Toronto"),
        "America/Chicago" to Triple(41.88, -87.63, "Chicago"),
        "America/Denver" to Triple(39.74, -104.99, "Denver"),
        "America/Phoenix" to Triple(33.45, -112.07, "Phoenix"),
        "America/Los_Angeles" to Triple(34.05, -118.24, "Los Angeles"),
        "America/Vancouver" to Triple(49.28, -123.12, "Vancouver"),
        "America/Anchorage" to Triple(61.22, -149.90, "Anchorage"),
        "America/Halifax" to Triple(44.65, -63.57, "Halifax"),
        "America/St_Johns" to Triple(47.56, -52.71, "St. John's"),
        "America/Mexico_City" to Triple(19.43, -99.13, "Mexico City"),
        "America/Bogota" to Triple(4.71, -74.07, "Bogotá"),
        "America/Lima" to Triple(-12.05, -77.04, "Lima"),
        "America/Santiago" to Triple(-33.45, -70.67, "Santiago"),
        "America/Argentina/Buenos_Aires" to Triple(-34.60, -58.38, "Buenos Aires"),
        "America/Buenos_Aires" to Triple(-34.60, -58.38, "Buenos Aires"),
        "America/Sao_Paulo" to Triple(-23.55, -46.63, "São Paulo"),
        // Africa
        "Africa/Johannesburg" to Triple(-26.20, 28.05, "Johannesburg"),
        "Africa/Cairo" to Triple(30.04, 31.24, "Cairo"),
        "Africa/Lagos" to Triple(6.52, 3.38, "Lagos"),
        "Africa/Nairobi" to Triple(-1.29, 36.82, "Nairobi"),
        "Africa/Casablanca" to Triple(33.57, -7.59, "Casablanca"),
    ).associate { (id, p) -> id to SkyPlace(p.first, p.second, p.third) }

    val size: Int get() = table.size

    /**
     * The representative place for [zone]; unknown zones fall back to the equator at the
     * longitude implied by the UTC offset at [at] (15° per hour), with no city name.
     */
    fun forZone(zone: ZoneId, at: Instant = Instant.now()): SkyPlace =
        table[zone.id] ?: SkyPlace(0.0, zone.rules.getOffset(at).totalSeconds / 3600.0 * 15.0, null)
}

/** The sky's phases, from which each theme picks its colours. */
enum class SkyPhase { NIGHT, DAWN, DAY, GOLDEN, DUSK }

/** A gradient stop: at [minute] minutes after local midnight (may lie outside 0..1440) the sky is [phase]. */
data class SkyStop(val minute: Double, val phase: SkyPhase)

/** One local day's sky: gradient stops over 00:00..24:00 plus the times shown to the user. */
data class DaySky(val stops: List<SkyStop>, val sunrise: LocalTime?, val sunset: LocalTime?, val sun: SunTimes, val place: SkyPlace)

object Sky {
    const val DAY_MINUTES = 1440.0

    /**
     * Gradient stops for a day with sunrise at [rise] and sunset at [set] (minutes after local
     * midnight): night until 45 min before sunrise, dawn at sunrise, day from an hour after
     * sunrise, golden from 1.5 h before sunset, dusk at sunset, night again 45 min after.
     * Very short days are squeezed so the stops stay in order. Always starts at ≤ 0 and ends
     * at ≥ 1440 so the whole day is covered.
     */
    fun stops(rise: Double, set: Double): List<SkyStop> {
        val mid = (rise + set) / 2
        val morning = listOf(
            SkyStop(rise - 45, SkyPhase.NIGHT),
            SkyStop(rise, SkyPhase.DAWN),
            SkyStop(minOf(rise + 60, mid), SkyPhase.DAY),
        )
        val evening = listOf(
            SkyStop(maxOf(set - 150, mid), SkyPhase.DAY),
            SkyStop(maxOf(set - 90, mid), SkyPhase.GOLDEN),
            SkyStop(set, SkyPhase.DUSK),
            SkyStop(set + 45, SkyPhase.NIGHT),
        )
        val all = morning + evening
        val first = SkyStop(minOf(0.0, all.first().minute), SkyPhase.NIGHT)
        val last = SkyStop(maxOf(DAY_MINUTES, all.last().minute), SkyPhase.NIGHT)
        return listOf(first) + all + last
    }

    fun allDay(): List<SkyStop> = listOf(SkyStop(0.0, SkyPhase.DAY), SkyStop(DAY_MINUTES, SkyPhase.DAY))
    fun allNight(): List<SkyStop> = listOf(SkyStop(0.0, SkyPhase.NIGHT), SkyStop(DAY_MINUTES, SkyPhase.NIGHT))

    /** Wall-clock minutes of [instant] counted from local midnight starting [date] in [zone]. */
    fun wallMinutes(instant: Instant, date: LocalDate, zone: ZoneId): Double {
        val local = instant.atZone(zone).toLocalDateTime()
        return ChronoUnit.DAYS.between(date, local.toLocalDate()) * DAY_MINUTES +
            local.toLocalTime().toSecondOfDay() / 60.0
    }

    /** The sky over [date] for someone whose device is set to [zone]. */
    fun forDay(date: LocalDate, zone: ZoneId): DaySky {
        val place = SkyPlaces.forZone(zone, date.atTime(12, 0).atZone(zone).toInstant())
        return when (val sun = Sun.times(date, place.latitude, place.longitude)) {
            is SunTimes.Normal -> DaySky(
                stops(wallMinutes(sun.sunrise, date, zone), wallMinutes(sun.sunset, date, zone)),
                sun.sunrise.atZone(zone).toLocalTime(), sun.sunset.atZone(zone).toLocalTime(), sun, place,
            )
            SunTimes.AlwaysDay -> DaySky(allDay(), null, null, sun, place)
            SunTimes.AlwaysNight -> DaySky(allNight(), null, null, sun, place)
        }
    }

    /** The phase "colour position" at [minute], as (from, to, fraction) for blending. */
    fun at(stops: List<SkyStop>, minute: Double): Triple<SkyPhase, SkyPhase, Double> {
        if (minute <= stops.first().minute) return Triple(stops.first().phase, stops.first().phase, 0.0)
        for (i in 1 until stops.size) {
            val a = stops[i - 1]; val b = stops[i]
            if (minute <= b.minute) {
                val span = b.minute - a.minute
                return Triple(a.phase, b.phase, if (span <= 0) 1.0 else (minute - a.minute) / span)
            }
        }
        return Triple(stops.last().phase, stops.last().phase, 0.0)
    }
}
