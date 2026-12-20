package app.calm.maps.data.driving

import app.calm.maps.core.geo.AuState
import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingSettingsTest {
    @Test
    fun aDownloadTurnsAStateOnAndOffAgain() {
        val settings = InMemoryDrivingSettings(setOf(AuState.VIC))
        settings.enableForDownload(AuState.SA)
        assertEquals(setOf(AuState.VIC, AuState.SA), settings.enabledStates.value)
        settings.disableForDownload(AuState.SA)
        assertEquals(setOf(AuState.VIC), settings.enabledStates.value)
    }

    @Test
    fun aStateThatWasOnAlreadyIsNotTheDownloadsToTurnOff() {
        val settings = InMemoryDrivingSettings(setOf(AuState.VIC))
        settings.enableForDownload(AuState.VIC)
        settings.disableForDownload(AuState.VIC)
        assertEquals(setOf(AuState.VIC), settings.enabledStates.value)
    }

    @Test
    fun switchingAStateByHandMakesItTheUsers() {
        val settings = InMemoryDrivingSettings(setOf(AuState.VIC))
        settings.enableForDownload(AuState.SA)
        settings.setStateEnabled(AuState.SA, false)
        settings.setStateEnabled(AuState.SA, true)
        settings.disableForDownload(AuState.SA)
        assertEquals(setOf(AuState.VIC, AuState.SA), settings.enabledStates.value)
    }

    @Test
    fun theCameraChimeStartsOnAndTheSpokenLineOff() {
        val settings = InMemoryDrivingSettings()
        assertEquals(true, settings.cameraChime.value)
        assertEquals(false, settings.spokenCameraAlerts.value)
        assertEquals(true, DrivingSettings.DEFAULT_CAMERA_CHIME)
        assertEquals(false, DrivingSettings.DEFAULT_SPOKEN_CAMERA_ALERTS)
    }

    @Test
    fun theCameraSoundSwitchesAreTheUsers() {
        val settings = InMemoryDrivingSettings()
        settings.setCameraChime(false)
        settings.setSpokenCameraAlerts(true)
        assertEquals(false, settings.cameraChime.value)
        assertEquals(true, settings.spokenCameraAlerts.value)
    }

    @Test
    fun noStateIsOnUntilAHomeStateIsKnown() {
        assertEquals(emptySet<AuState>(), InMemoryDrivingSettings().enabledStates.value)
    }

    @Test
    fun theHomeStatesCamerasComeOnOnceAndNothingIsTurnedOff() {
        val settings = InMemoryDrivingSettings(setOf(AuState.VIC))
        assertEquals(AuState.SA, settings.enableForHomeState(AuState.SA))
        assertEquals(setOf(AuState.VIC, AuState.SA), settings.enabledStates.value)
        // Home state unknown again, or the same one again: nothing changes.
        assertEquals(null, settings.enableForHomeState(null))
        assertEquals(null, settings.enableForHomeState(AuState.SA))
        assertEquals(setOf(AuState.VIC, AuState.SA), settings.enabledStates.value)
    }

    @Test
    fun afterTheUserSwitchesAStateTheHomeStateTurnsNothingOn() {
        val settings = InMemoryDrivingSettings(emptySet())
        settings.setStateEnabled(AuState.NSW, true)
        assertEquals(null, settings.enableForHomeState(AuState.SA))
        assertEquals(setOf(AuState.NSW), settings.enabledStates.value)
    }
}
