package app.calm.maps.core.driving

import java.time.Duration
import java.time.Instant

/**
 * The average speed through a point-to-point zone, shown while in it (spec "On the navigation screen").
 * Immutable: each [sample] returns the next state.
 *
 * Entering the zone (progress reaches [zoneStartMetres]) starts it; each later sample adds its interval,
 * weighted by time, using the mean of the two speeds. The first sample past [zoneEndMetres] freezes it.
 *
 * Use [zoneSpanOnRoute] to turn a point-to-point Alert's road section into the start and end.
 */
class AverageSpeedTracker private constructor(
    val zoneStartMetres: Double,
    val zoneEndMetres: Double,
    val phase: Phase,
    private val last: Sample?,
    private val weightedSum: Double,
    private val seconds: Double,
) {
    constructor(zoneStartMetres: Double, zoneEndMetres: Double) :
        this(zoneStartMetres, zoneEndMetres, Phase.BEFORE_ZONE, null, 0.0, 0.0)

    enum class Phase { BEFORE_ZONE, IN_ZONE, AFTER_ZONE }

    private data class Sample(val at: Instant, val speedKmh: Double)

    /** Average speed since entering the zone, km/h; null before entering. */
    val averageKmh: Double?
        get() = when {
            last == null -> null
            seconds == 0.0 -> last.speedKmh
            else -> weightedSum / seconds
        }

    fun sample(at: Instant, progressMetres: Double, speedKmh: Double): AverageSpeedTracker = when (phase) {
        Phase.AFTER_ZONE -> this
        Phase.BEFORE_ZONE ->
            if (progressMetres < zoneStartMetres) {
                this
            } else {
                AverageSpeedTracker(zoneStartMetres, zoneEndMetres, Phase.IN_ZONE, Sample(at, speedKmh), 0.0, 0.0)
            }
        Phase.IN_ZONE ->
            if (progressMetres > zoneEndMetres) {
                AverageSpeedTracker(zoneStartMetres, zoneEndMetres, Phase.AFTER_ZONE, last, weightedSum, seconds)
            } else {
                val previous = last!!
                val dt = Duration.between(previous.at, at).toMillis() / 1_000.0
                if (dt <= 0.0) {
                    this
                } else {
                    AverageSpeedTracker(
                        zoneStartMetres,
                        zoneEndMetres,
                        Phase.IN_ZONE,
                        Sample(at, speedKmh),
                        weightedSum + dt * (previous.speedKmh + speedKmh) / 2.0,
                        seconds + dt,
                    )
                }
            }
    }
}
