package app.calm.maps.data.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceChoiceTest {
    private fun choose(onDevice: Boolean = false, system: Boolean = false, modelReady: Boolean = false) =
        VoiceChoice.of(VoiceAbilities(systemOnDevice = onDevice, system = system, offlineModelReady = modelReady))

    @Test
    fun thePhonesOwnOnDeviceRecogniserComesFirst() {
        assertEquals(VoiceChoice.SystemOnDevice, choose(onDevice = true, system = true, modelReady = true))
    }

    @Test
    fun aDownloadedModelBeatsASystemRecogniserThatMightSendAudioAway() {
        assertEquals(VoiceChoice.OfflineModel, choose(system = true, modelReady = true))
    }

    @Test
    fun withoutAModelAnySystemRecogniserIsUsed() {
        assertEquals(VoiceChoice.System, choose(system = true))
    }

    @Test
    fun withNothingOnThePhoneTheModelIsOffered() {
        assertEquals(VoiceChoice.OfflineModel, choose(modelReady = true))
        assertEquals(VoiceChoice.DownloadModel, choose())
    }
}
