package app.calm.maps.ui.layers

import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.core.speech.VoicePackProblem
import app.calm.maps.core.speech.VoicePackState
import app.calm.maps.core.speech.VoicePacks
import app.calm.maps.core.speech.VoicePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Voice screen's and voice button's words (ADR 0010 decisions 9–11). */
class VoiceTextTest {
    private val cori = VoicePacks.CORI

    @Test
    fun `the Layers row says who speaks and the level`() {
        assertEquals("Calm voice \u00B7 All", voiceSummary(VoicePreference.CALM, calmReady = true, calmFellBack = false, VoiceLevel.ALL))
        assertEquals("Phone\u2019s voice \u00B7 Important", voiceSummary(VoicePreference.CALM, calmReady = false, calmFellBack = false, VoiceLevel.IMPORTANT))
        assertEquals("Phone\u2019s voice \u00B7 Off", voiceSummary(VoicePreference.PHONE, calmReady = true, calmFellBack = false, VoiceLevel.OFF))
        assertEquals(
            "Phone\u2019s voice (Calm voice couldn\u2019t start) \u00B7 All",
            voiceSummary(VoicePreference.CALM, calmReady = true, calmFellBack = true, VoiceLevel.ALL),
        )
    }

    @Test
    fun `the Calm voice row follows the download`() {
        assertEquals("A natural voice made on the phone: 67 MB to download first", calmVoiceLine(cori, VoicePackState.NotDownloaded, false, onWifi = true))
        assertTrue(calmVoiceLine(cori, VoicePackState.NotDownloaded, false, onWifi = false).endsWith("(you\u2019re on mobile data; Wi-Fi is better)"))
        assertEquals("Downloading Cori\u2026 42%", calmVoiceLine(cori, VoicePackState.Downloading(42, 100), false, true))
        assertEquals("Unpacking Cori\u2026", calmVoiceLine(cori, VoicePackState.Unpacking, false, true))
        assertEquals(VoicePackProblem.DAMAGED.message, calmVoiceLine(cori, VoicePackState.Failed(VoicePackProblem.DAMAGED), false, true))
        assertEquals("Cori, natural and on the phone", calmVoiceLine(cori, VoicePackState.Ready, false, true))
    }

    @Test
    fun `a Calm voice that couldn't start says the phone's voice is speaking`() {
        assertEquals(
            "Couldn\u2019t start on this phone, so the phone\u2019s voice is speaking",
            calmVoiceLine(cori, VoicePackState.Ready, fellBack = true, onWifi = true),
        )
    }

    @Test
    fun `the voice button says the level and what a tap does`() {
        assertEquals("Voice: everything. Tap for important only", voiceButtonDescription(VoiceLevel.ALL))
        assertEquals("Voice: important only. Tap to turn off", voiceButtonDescription(VoiceLevel.IMPORTANT))
        assertEquals("Voice off. Tap to turn on", voiceButtonDescription(VoiceLevel.OFF))
        assertEquals("Voice: important only", VoiceLevel.IMPORTANT.note)
    }

    @Test
    fun `Test voice says a sample turn`() {
        assertEquals("In 300 metres, turn left onto Brighton Road.", TEST_VOICE_LINE)
    }
}
