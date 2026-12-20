package app.calm.maps.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which voice speaks (ADR 0010 decisions 6, 7 and 9). */
class EngineChoiceTest {

    private fun facts(
        preference: VoicePreference = VoicePreference.CALM,
        calmDownloaded: Boolean = true,
        calmBrokenOnVersion: Long? = null,
        appVersion: Long = 7,
        phoneVoiceWorks: Boolean = true,
    ) = EngineFacts(preference, calmDownloaded, calmBrokenOnVersion, appVersion, phoneVoiceWorks)

    @Test
    fun `Calm voice when chosen, downloaded and not broken`() {
        assertEquals(SpeechEngineKind.CALM, EngineChoice.choose(facts()))
        assertFalse(EngineChoice.calmFellBack(facts()))
    }

    @Test
    fun `the phone's voice when it is the choice, even with Calm voice downloaded`() {
        assertEquals(SpeechEngineKind.PHONE, EngineChoice.choose(facts(preference = VoicePreference.PHONE)))
        assertFalse(EngineChoice.calmFellBack(facts(preference = VoicePreference.PHONE)))
    }

    @Test
    fun `Calm voice chosen but not downloaded speaks with the phone's voice`() {
        assertEquals(SpeechEngineKind.PHONE, EngineChoice.choose(facts(calmDownloaded = false)))
        assertFalse(EngineChoice.calmFellBack(facts(calmDownloaded = false)), "nothing failed: it just isn't there")
    }

    @Test
    fun `Calm voice broken on this version falls back to the phone and says so`() {
        val broken = facts(calmBrokenOnVersion = 7)
        assertEquals(SpeechEngineKind.PHONE, EngineChoice.choose(broken))
        assertTrue(EngineChoice.calmFellBack(broken))
    }

    @Test
    fun `an app update tries Calm voice again`() {
        val updated = facts(calmBrokenOnVersion = 6, appVersion = 7)
        assertEquals(SpeechEngineKind.CALM, EngineChoice.choose(updated))
        assertFalse(EngineChoice.calmFellBack(updated))
    }

    @Test
    fun `no voice at all when the phone's voice won't start either`() {
        assertEquals(SpeechEngineKind.NONE, EngineChoice.choose(facts(preference = VoicePreference.PHONE, phoneVoiceWorks = false)))
        assertEquals(SpeechEngineKind.NONE, EngineChoice.choose(facts(calmBrokenOnVersion = 7, phoneVoiceWorks = false)))
        assertEquals(SpeechEngineKind.CALM, EngineChoice.choose(facts(phoneVoiceWorks = false)), "Calm voice needs no phone engine")
    }

    @Test
    fun `a load interrupted by a crash marks Calm voice broken for this version`() {
        assertEquals(7L, EngineChoice.brokenVersion(interruptedLoad = true, storedBrokenVersion = null, appVersion = 7))
        assertEquals(7L, EngineChoice.brokenVersion(interruptedLoad = true, storedBrokenVersion = 5, appVersion = 7))
        assertEquals(5L, EngineChoice.brokenVersion(interruptedLoad = false, storedBrokenVersion = 5, appVersion = 7))
        assertNull(EngineChoice.brokenVersion(interruptedLoad = false, storedBrokenVersion = null, appVersion = 7))
    }

    @Test
    fun `the no-voice note shows once, and again only after a voice has worked`() {
        assertTrue(EngineChoice.noteNoVoice(SpeechEngineKind.NONE, alreadyNoted = false))
        assertFalse(EngineChoice.noteNoVoice(SpeechEngineKind.NONE, alreadyNoted = true))
        assertFalse(EngineChoice.noteNoVoice(SpeechEngineKind.PHONE, alreadyNoted = false))
        assertFalse(EngineChoice.noteNoVoice(SpeechEngineKind.CALM, alreadyNoted = false))
    }

    @Test
    fun `preferences are stored by name, Calm voice once downloaded by default`() {
        assertEquals(VoicePreference.PHONE, VoicePreference.fromStored("PHONE", calmDownloaded = true))
        assertEquals(VoicePreference.CALM, VoicePreference.fromStored(null, calmDownloaded = true))
        assertEquals(VoicePreference.PHONE, VoicePreference.fromStored(null, calmDownloaded = false))
        assertEquals(VoicePreference.PHONE, VoicePreference.fromStored("ROBOT", calmDownloaded = false))
    }
}
