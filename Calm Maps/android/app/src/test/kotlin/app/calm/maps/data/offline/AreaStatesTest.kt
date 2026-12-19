package app.calm.maps.data.offline

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import org.junit.Assert.assertEquals
import org.junit.Test

class AreaStatesTest {
    @Test
    fun adelaideIsSouthAustralia() {
        assertEquals(setOf(AuState.SA), AreaStates.of(Bbox(138.45, -35.20, 138.80, -34.65)))
    }

    @Test
    fun sydneyIsNewSouthWalesOnly() {
        assertEquals(setOf(AuState.NSW), AreaStates.of(Bbox(150.50, -34.20, 151.35, -33.55)))
    }

    @Test
    fun alburyWodongaTouchesBothSidesOfTheMurray() {
        assertEquals(setOf(AuState.NSW, AuState.VIC), AreaStates.of(Bbox(146.80, -36.20, 147.05, -35.98)))
    }

    @Test
    fun theGoldCoastReachesOverTheBorderToTweedHeads() {
        assertEquals(setOf(AuState.QLD, AuState.NSW), AreaStates.of(Bbox(153.15, -28.25, 153.55, -27.75)))
    }

    @Test
    fun placesAbroadTouchNoState() {
        assertEquals(emptySet<AuState>(), AreaStates.of(Bbox(106.25, 29.30, 106.85, 29.85))) // Chongqing
        assertEquals(emptySet<AuState>(), AreaStates.of(Bbox(-97.10, 32.60, -96.50, 33.10))) // Dallas
    }

    @Test
    fun ourNeighboursToTheNorthAreNotQueenslandOrWesternAustralia() {
        assertEquals(emptySet<AuState>(), AreaStates.of(Bbox(147.05, -9.55, 147.30, -9.35))) // Port Moresby
        assertEquals(emptySet<AuState>(), AreaStates.of(Bbox(123.50, -10.25, 123.70, -10.10))) // Kupang, Timor
    }

    @Test
    fun darwinAndHobartAreTheTerritoryAndTasmania() {
        assertEquals(setOf(AuState.NT), AreaStates.of(Bbox(130.80, -12.60, 131.10, -12.30)))
        assertEquals(setOf(AuState.TAS), AreaStates.of(Bbox(147.10, -43.05, 147.50, -42.70)))
    }
}
