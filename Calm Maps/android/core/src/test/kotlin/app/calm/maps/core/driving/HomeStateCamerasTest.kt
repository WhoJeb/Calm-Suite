package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR 0008 amendment 2026-12-20 (4): cameras follow the home state, never turning a state off. */
class HomeStateCamerasTest {
    @Test
    fun aNewHomeStateTurnsItsCamerasOn() {
        val step = HomeStateCameras.step(home = AuState.SA, enabled = emptySet(), byHand = false, lastApplied = null)
        assertEquals(AuState.SA, step.turnOn)
        assertEquals(AuState.SA, step.applied)
    }

    @Test
    fun noHomeStateTurnsNothingOn() {
        val step = HomeStateCameras.step(home = null, enabled = emptySet(), byHand = false, lastApplied = null)
        assertNull(step.turnOn)
        assertNull(step.applied)
    }

    @Test
    fun itHappensOncePerHomeState() {
        // The user turned SA off again after it came on: it stays off.
        val step = HomeStateCameras.step(home = AuState.SA, enabled = emptySet(), byHand = false, lastApplied = AuState.SA)
        assertNull(step.turnOn)
        assertEquals(AuState.SA, step.applied)
    }

    @Test
    fun aStateAlreadyOnIsJustMarkedDone() {
        val step = HomeStateCameras.step(home = AuState.VIC, enabled = setOf(AuState.VIC, AuState.SA), byHand = false, lastApplied = null)
        assertNull(step.turnOn)
        assertEquals(AuState.VIC, step.applied)
    }

    @Test
    fun onceTheUserHasSwitchedStatesNothingTurnsOnByItself() {
        val step = HomeStateCameras.step(home = AuState.SA, enabled = setOf(AuState.VIC), byHand = true, lastApplied = null)
        assertNull(step.turnOn)
    }

    @Test
    fun aHomeStateWithNoReadableListTurnsNothingOn() {
        val step = HomeStateCameras.step(home = AuState.TAS, enabled = emptySet(), byHand = false, lastApplied = null)
        assertNull(step.turnOn)
        assertEquals(AuState.TAS, step.applied)
    }

    @Test
    fun aMoveToAnotherStateAddsItsCamerasAndKeepsTheOld() {
        val step = HomeStateCameras.step(home = AuState.SA, enabled = setOf(AuState.VIC), byHand = false, lastApplied = AuState.VIC)
        assertEquals(AuState.SA, step.turnOn)
    }

    @Test
    fun anOlderInstallCountsAsHandSetOnlyIfItsStatesDifferFromTheOldDefault() {
        // Nothing saved yet: nobody switched anything.
        assertFalse(HomeStateCameras.setByHandBefore(saved = null, fromDownloads = emptySet()))
        // VIC (the old default) plus SA from an Adelaide download: not the user's doing.
        assertFalse(HomeStateCameras.setByHandBefore(saved = setOf(AuState.VIC, AuState.SA), fromDownloads = setOf(AuState.SA)))
        // SA on with no download behind it: the user switched it on.
        assertTrue(HomeStateCameras.setByHandBefore(saved = setOf(AuState.VIC, AuState.SA), fromDownloads = emptySet()))
        // VIC switched off.
        assertTrue(HomeStateCameras.setByHandBefore(saved = emptySet(), fromDownloads = emptySet()))
    }
}
