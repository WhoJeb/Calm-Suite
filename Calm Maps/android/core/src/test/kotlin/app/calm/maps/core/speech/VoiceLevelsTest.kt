package app.calm.maps.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What each voice level says (ADR 0010 decision 10). */
class VoiceLevelsTest {

    @Test
    fun `All says everything`() {
        SpokenKind.entries.forEach { assertTrue(VoiceLevels.speaks(VoiceLevel.ALL, it), it.name) }
        assertTrue(VoiceLevels.chimes(VoiceLevel.ALL))
    }

    @Test
    fun `Off says nothing and doesn't chime`() {
        SpokenKind.entries.forEach { assertFalse(VoiceLevels.speaks(VoiceLevel.OFF, it), it.name) }
        assertFalse(VoiceLevels.chimes(VoiceLevel.OFF))
    }

    @Test
    fun `Important drops only the early heads-ups`() {
        val kept = SpokenKind.entries.filter { VoiceLevels.speaks(VoiceLevel.IMPORTANT, it) }
        assertEquals(SpokenKind.entries - SpokenKind.TURN_HEADS_UP, kept)
        assertTrue(VoiceLevels.chimes(VoiceLevel.IMPORTANT), "camera chimes are important")
    }

    @Test
    fun `the button cycles All, Important, Off and round again`() {
        assertEquals(VoiceLevel.IMPORTANT, VoiceLevel.ALL.next())
        assertEquals(VoiceLevel.OFF, VoiceLevel.IMPORTANT.next())
        assertEquals(VoiceLevel.ALL, VoiceLevel.OFF.next())
    }

    @Test
    fun `levels are stored by name and unknown names fall back to All`() {
        assertEquals(VoiceLevel.IMPORTANT, VoiceLevel.fromStored("IMPORTANT"))
        assertEquals(VoiceLevel.ALL, VoiceLevel.fromStored(null))
        assertEquals(VoiceLevel.ALL, VoiceLevel.fromStored("LOUD"))
    }

    @Test
    fun `a turn prompt within 200 m of the turn is close, further is a heads-up`() {
        assertEquals(SpokenKind.TURN_CLOSE, VoiceLevels.turnKind(distanceMetres = 195.0, speedMps = 0.0))
        assertEquals(SpokenKind.TURN_CLOSE, VoiceLevels.turnKind(distanceMetres = 48.0, speedMps = 10.0))
        assertEquals(SpokenKind.TURN_HEADS_UP, VoiceLevels.turnKind(distanceMetres = 495.0, speedMps = 0.0))
        assertEquals(SpokenKind.TURN_HEADS_UP, VoiceLevels.turnKind(distanceMetres = 990.0, speedMps = 25.0))
    }

    @Test
    fun `at speed the 200 m cue fires early and still counts as close`() {
        // VoiceCues fires the 200 m cue 1.5 s of travel early: at 30 m/s that is at about 245 m.
        assertEquals(SpokenKind.TURN_CLOSE, VoiceLevels.turnKind(distanceMetres = 244.0, speedMps = 30.0))
        // The 500 m cue at the same speed (about 545 m) is still a heads-up.
        assertEquals(SpokenKind.TURN_HEADS_UP, VoiceLevels.turnKind(distanceMetres = 544.0, speedMps = 30.0))
    }

    @Test
    fun `in town both cues are close, so Important never leaves a turn unannounced`() {
        // Town cues are 200 m and 50 m; fast roads end with 200 m. Each road's last cue is close.
        listOf(199.0, 50.0).forEach { assertEquals(SpokenKind.TURN_CLOSE, VoiceLevels.turnKind(it, speedMps = 13.0)) }
        assertEquals(SpokenKind.TURN_CLOSE, VoiceLevels.turnKind(Double.NaN, speedMps = Double.NaN), "unknown distance: say it")
    }
}
