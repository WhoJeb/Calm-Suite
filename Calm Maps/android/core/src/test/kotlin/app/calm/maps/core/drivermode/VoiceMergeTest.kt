package app.calm.maps.core.drivermode

import app.calm.maps.core.drivermode.VoiceAction.AFTER
import app.calm.maps.core.drivermode.VoiceAction.DROP
import app.calm.maps.core.drivermode.VoiceAction.NOW
import app.calm.maps.core.drivermode.VoiceLine.OTHER
import app.calm.maps.core.drivermode.VoiceLine.PACE
import app.calm.maps.core.drivermode.VoiceLine.TURN
import kotlin.test.Test
import kotlin.test.assertEquals

/** One voice for turn-by-turn and pace notes (ADR 0009 amendment): who speaks, who waits, what's left out. */
class VoiceMergeTest {
    @Test
    fun `a turn prompt close to the turn is left to the pace call`() {
        // Town: the 50 m cue (said at about 70 m) goes; the 200 m heads-up stays.
        assertEquals(DROP, VoiceMerge.decide(TURN, speaking = null, turnDistanceMetres = 70.0, speedMps = 14.0))
        assertEquals(NOW, VoiceMerge.decide(TURN, speaking = null, turnDistanceMetres = 220.0, speedMps = 14.0))
        // Highway at 100 km/h: the 1 km and 500 m heads-ups stay; the 200 m cue (about 240 m, under 10 s) goes.
        assertEquals(NOW, VoiceMerge.decide(TURN, speaking = null, turnDistanceMetres = 1_040.0, speedMps = 28.0))
        assertEquals(NOW, VoiceMerge.decide(TURN, speaking = null, turnDistanceMetres = 540.0, speedMps = 28.0))
        assertEquals(DROP, VoiceMerge.decide(TURN, speaking = null, turnDistanceMetres = 240.0, speedMps = 28.0))
    }

    @Test
    fun `a pace call cuts a turn heads-up short, but never another call or the arrival`() {
        assertEquals(NOW, VoiceMerge.decide(PACE, speaking = null))
        assertEquals(NOW, VoiceMerge.decide(PACE, speaking = TURN))
        assertEquals(AFTER, VoiceMerge.decide(PACE, speaking = PACE))
        assertEquals(AFTER, VoiceMerge.decide(PACE, speaking = OTHER))
    }

    @Test
    fun `turn prompts and other lines wait for whatever is being said`() {
        assertEquals(AFTER, VoiceMerge.decide(TURN, speaking = PACE, turnDistanceMetres = 900.0, speedMps = 20.0))
        assertEquals(AFTER, VoiceMerge.decide(TURN, speaking = TURN, turnDistanceMetres = 900.0, speedMps = 20.0))
        assertEquals(AFTER, VoiceMerge.decide(OTHER, speaking = PACE))
        assertEquals(NOW, VoiceMerge.decide(OTHER, speaking = null))
    }
}
