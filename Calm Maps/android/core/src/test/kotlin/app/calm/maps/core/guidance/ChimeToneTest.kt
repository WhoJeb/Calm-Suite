package app.calm.maps.core.guidance

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The camera chime's sound, made in code (ADR 0008 amendment 2026-12-20 (3)). */
class ChimeToneTest {
    private val rate = 44_100
    private val samples = ChimeTone.samples(rate)

    @Test
    fun itIsShort() {
        val seconds = samples.size.toDouble() / rate
        assertTrue(seconds in 0.4..0.8, "$seconds s")
        assertEquals(samples.size, (ChimeTone.DURATION_MILLIS * rate / 1000).toInt())
    }

    @Test
    fun itIsSoftAndNeverClips() {
        val peak = samples.maxOf { abs(it.toInt()) }
        assertTrue(peak in 3_000..(Short.MAX_VALUE * 0.6).toInt(), "peak $peak")
    }

    @Test
    fun itStartsAndEndsQuietlySoThereIsNoClick() {
        assertTrue(abs(samples.first().toInt()) < 200, "first ${samples.first()}")
        val tail = samples.takeLast(rate / 100) // the last 10 ms
        assertTrue(tail.all { abs(it.toInt()) < 200 }, "tail peak ${tail.maxOf { abs(it.toInt()) }}")
    }

    @Test
    fun theSecondNoteComesInAfterTheFirst() {
        fun loudness(fromMs: Int, toMs: Int) =
            samples.slice(fromMs * rate / 1000 until toMs * rate / 1000).maxOf { abs(it.toInt()) }
        // The first note has faded a good deal before the second strikes.
        assertTrue(loudness(150, 170) > loudness(120, 140) * 1.3, "second note strikes")
    }
}
