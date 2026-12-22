package app.calm.maps.core.guidance

import kotlin.test.Test
import kotlin.test.assertEquals

/** When the voice speaks a manoeuvre: at set distances before it, fewer and closer in town. */
class VoiceCuesTest {

    /** Drives toward manoeuvre [index] through [distances] and returns the distances the voice spoke at. */
    private fun spokenAt(
        distances: List<Double>,
        speedMps: Double = 0.0,
        limitKmh: Int? = 50,
        index: Int = 1,
        start: VoiceCues = VoiceCues.START,
    ): List<Double> {
        var cues = start
        return distances.filter { d ->
            val step = cues.update(index, d, speedMps, limitKmh)
            cues = step.cues
            step.speak
        }
    }

    @Test
    fun `in town it speaks at 200 m and 50 m, once each`() {
        assertEquals(listOf(195.0, 48.0), spokenAt(listOf(400.0, 300.0, 210.0, 195.0, 150.0, 120.0, 60.0, 48.0, 30.0, 5.0)))
    }

    @Test
    fun `on a fast road it speaks at 1 km, 500 m and 200 m`() {
        val distances = listOf(1500.0, 990.0, 900.0, 495.0, 300.0, 199.0, 100.0, 40.0)
        assertEquals(listOf(990.0, 495.0, 199.0), spokenAt(distances, limitKmh = 100))
        assertEquals(listOf(990.0, 495.0, 199.0), spokenAt(distances, speedMps = 25.0, limitKmh = null), "fast by speed alone")
    }

    @Test
    fun `a turn that comes up already close is spoken once, not once per distance passed`() {
        assertEquals(listOf(120.0, 45.0), spokenAt(listOf(120.0, 100.0, 45.0)))
        assertEquals(listOf(30.0), spokenAt(listOf(30.0, 20.0)))
    }

    @Test
    fun `the next manoeuvre starts afresh`() {
        var cues = VoiceCues.START
        cues = cues.update(1, 40.0, 0.0, 50).cues
        val next = cues.update(2, 180.0, 0.0, 50)
        assertEquals(true, next.speak)
    }

    @Test
    fun `at speed a cue comes a little early so it is said by the time the distance is reached`() {
        // 1.5 s of speech at 14 m/s is 21 m: 215 m counts as 200 m.
        assertEquals(listOf(215.0), spokenAt(listOf(260.0, 215.0, 150.0), speedMps = 14.0, limitKmh = 60))
    }
}
