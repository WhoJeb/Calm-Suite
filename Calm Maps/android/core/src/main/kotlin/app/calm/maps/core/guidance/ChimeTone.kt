package app.calm.maps.core.guidance

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The camera chime's sound (ADR 0008 amendment 2026-12-20 (3)), made in code so the app ships no sound files: a soft
 * two-note bell, A5 then E6 a little later, each struck gently and fading fast, with a quiet octave above for a bell's
 * ring. 16-bit mono PCM, for Android's `AudioTrack`.
 */
object ChimeTone {
    /** How long the whole chime lasts. */
    const val DURATION_MILLIS: Long = 600

    private const val FIRST_HZ = 880.0 // A5
    private const val SECOND_HZ = 1318.51 // E6
    private const val SECOND_AT_SECONDS = 0.16
    private const val ATTACK_SECONDS = 0.006
    private const val DECAY_SECONDS = 0.11
    private const val RELEASE_SECONDS = 0.04

    /** How loud each note is at its strike, as a share of full scale: soft, never near clipping. */
    private const val NOTE_GAIN = 0.28
    private const val OCTAVE_SHARE = 0.25

    /** The chime as samples at [sampleRate] per second. */
    fun samples(sampleRate: Int): ShortArray {
        val count = (DURATION_MILLIS * sampleRate / 1000).toInt()
        val total = count.toDouble() / sampleRate
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val value = note(t, FIRST_HZ) + note(t - SECOND_AT_SECONDS, SECOND_HZ)
            // A short fade at the very end, so the speaker doesn't click when the sound stops.
            val tail = total - t
            val release = if (tail >= RELEASE_SECONDS) 1.0 else 0.5 * (1 - cos(PI * tail / RELEASE_SECONDS))
            (value * release * Short.MAX_VALUE).roundToInt().coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /** One bell note struck at t = 0: a quick rise, then an exponential fade; silent before it's struck. */
    private fun note(t: Double, hz: Double): Double {
        if (t < 0) return 0.0
        val attack = if (t < ATTACK_SECONDS) t / ATTACK_SECONDS else 1.0
        val body = exp(-t / DECAY_SECONDS) * sin(2 * PI * hz * t)
        val ring = OCTAVE_SHARE * exp(-2 * t / DECAY_SECONDS) * sin(2 * PI * 2 * hz * t)
        return NOTE_GAIN * attack * (body + ring)
    }
}
