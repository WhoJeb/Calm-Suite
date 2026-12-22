package app.calm.maps.core.driving

import kotlin.math.roundToInt

/**
 * How far over the limit the speed may go before the Speed ring turns red.
 * Zero by default: any speed above the limit is over.
 */
const val SPEED_RING_OVER_TOLERANCE_KMH: Double = 0.0

/** Which limit the Speed ring is showing, and why. */
enum class SpeedRingState {
    /** A known limit, at or under it. */
    NORMAL,

    /** A known road limit and over it (outside an active school zone). */
    OVER,

    /** The road has no limit in OpenStreetMap: the ring shows "?", never a guess. */
    UNKNOWN,

    /** A school zone that is active now: the lower limit shows. [SpeedRing.over] says whether it is red. */
    SCHOOL_ZONE_ACTIVE,

    /** A school-zone road where the calendar can't say whether the zone is active: "School zone, check signs". */
    SCHOOL_ZONE_CHECK_SIGNS,
}

/** A school zone on the current road: its lower limit and whether the school-zone calendar says it applies now. */
data class SchoolZone(val limitKmh: Int, val status: SchoolZoneStatus)

/**
 * Everything the Speed ring composable draws, decided here and not in the screen (ADR 0004 point 4).
 *
 * @property fill how full the ring is, 0.0 to 1.0; full at the limit, capped there when over.
 * @property over the ring is red.
 * @property display the number in the middle: the limit in force, or "?".
 * @property speedKmh current speed, shown small underneath.
 */
data class SpeedRing(
    val fill: Double,
    val over: Boolean,
    val display: String,
    val state: SpeedRingState,
    val speedKmh: Int,
)

/**
 * The Speed ring for a speed and the road's limit (ADR 0008 point 5).
 *
 * @param limitKmh the road's limit from OpenStreetMap `maxspeed`, or null when unknown.
 * @param schoolZone set when the road is a school zone.
 *   [SchoolZoneStatus.ACTIVE] uses the zone's lower limit; [SchoolZoneStatus.INACTIVE] the road limit;
 *   [SchoolZoneStatus.UNSURE] shows "check signs" and only goes red above the road limit, which applies either way.
 */
fun speedRing(
    speedKmh: Double,
    limitKmh: Int?,
    schoolZone: SchoolZone? = null,
    toleranceKmh: Double = SPEED_RING_OVER_TOLERANCE_KMH,
): SpeedRing {
    val shownSpeed = speedKmh.roundToInt()
    fun isOver(limit: Int) = speedKmh > limit + toleranceKmh
    fun fillFor(limit: Int) = if (limit <= 0) 0.0 else (speedKmh / limit).coerceIn(0.0, 1.0)

    return when (schoolZone?.status) {
        SchoolZoneStatus.ACTIVE -> SpeedRing(
            fill = fillFor(schoolZone.limitKmh),
            over = isOver(schoolZone.limitKmh),
            display = schoolZone.limitKmh.toString(),
            state = SpeedRingState.SCHOOL_ZONE_ACTIVE,
            speedKmh = shownSpeed,
        )
        SchoolZoneStatus.UNSURE -> SpeedRing(
            fill = limitKmh?.let(::fillFor) ?: 0.0,
            over = limitKmh?.let(::isOver) ?: false,
            display = "?",
            state = SpeedRingState.SCHOOL_ZONE_CHECK_SIGNS,
            speedKmh = shownSpeed,
        )
        SchoolZoneStatus.INACTIVE, null -> if (limitKmh == null) {
            SpeedRing(fill = 0.0, over = false, display = "?", state = SpeedRingState.UNKNOWN, speedKmh = shownSpeed)
        } else {
            val over = isOver(limitKmh)
            SpeedRing(
                fill = fillFor(limitKmh),
                over = over,
                display = limitKmh.toString(),
                state = if (over) SpeedRingState.OVER else SpeedRingState.NORMAL,
                speedKmh = shownSpeed,
            )
        }
    }
}
