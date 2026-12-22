package app.calm.maps.core.geo

import app.calm.maps.core.geo.HomeStateSource.CHOSEN
import app.calm.maps.core.geo.HomeStateSource.DOWNLOADS
import app.calm.maps.core.geo.HomeStateSource.HOME_PLACE
import app.calm.maps.core.geo.HomeStateSource.PHONE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** ADR 0005 amendment 2026-12-20 (2): the home state is worked out, never assumed. */
class HomeStateRuleTest {
    private fun decide(
        chosen: AuState? = null,
        homePlace: AuState? = null,
        phone: AuState? = null,
        downloads: List<AuState> = emptyList(),
        stored: HomeState? = null,
    ) = HomeStateRule.decide(chosen, homePlace, phone, downloads, stored)

    @Test
    fun nothingKnownMeansNoHomeState() {
        assertNull(decide())
    }

    @Test
    fun homesSavedPlaceComesFirst() {
        assertEquals(HomeState(AuState.SA, HOME_PLACE), decide(homePlace = AuState.SA, phone = AuState.VIC, downloads = listOf(AuState.NSW)))
    }

    @Test
    fun theUsersChoiceBeatsEverything() {
        assertEquals(HomeState(AuState.SA, CHOSEN), decide(chosen = AuState.SA, homePlace = AuState.VIC, stored = HomeState(AuState.VIC, HOME_PLACE)))
    }

    @Test
    fun withoutHomeThePhonesFirstFixDecides() {
        assertEquals(HomeState(AuState.QLD, PHONE), decide(phone = AuState.QLD, downloads = listOf(AuState.NSW)))
    }

    @Test
    fun withoutHomeOrAFixTheDownloadsDecide() {
        assertEquals(HomeState(AuState.SA, DOWNLOADS), decide(downloads = listOf(AuState.SA)))
    }

    @Test
    fun theStateMostDownloadsAreInWinsAndTheOldestBreaksATie() {
        assertEquals(AuState.VIC, decide(downloads = listOf(AuState.SA, AuState.VIC, AuState.VIC))?.state)
        assertEquals(AuState.SA, decide(downloads = listOf(AuState.SA, AuState.VIC))?.state)
    }

    @Test
    fun travellingDoesNotMoveIt() {
        // Worked out from the first fix in Adelaide; a later fix in Sydney changes nothing.
        val stored = HomeState(AuState.SA, PHONE)
        assertEquals(stored, decide(phone = AuState.NSW, stored = stored))
    }

    @Test
    fun aFixReplacesAStateThatOnlyCameFromDownloads() {
        val stored = HomeState(AuState.VIC, DOWNLOADS)
        assertEquals(HomeState(AuState.SA, PHONE), decide(phone = AuState.SA, downloads = listOf(AuState.VIC), stored = stored))
    }

    @Test
    fun moreDownloadsElsewhereDoNotMoveIt() {
        val stored = HomeState(AuState.SA, DOWNLOADS)
        assertEquals(stored, decide(downloads = listOf(AuState.SA, AuState.VIC, AuState.VIC), stored = stored))
    }

    @Test
    fun homeMovingToAnotherStateMovesIt() {
        assertEquals(HomeState(AuState.SA, HOME_PLACE), decide(homePlace = AuState.SA, stored = HomeState(AuState.VIC, HOME_PLACE)))
    }

    @Test
    fun deletingHomeKeepsTheStateItGave() {
        val stored = HomeState(AuState.VIC, HOME_PLACE)
        assertEquals(stored, decide(phone = AuState.SA, downloads = listOf(AuState.SA), stored = stored))
    }

    @Test
    fun goingBackToWorkItOutForgetsTheChoice() {
        // The user had chosen SA, then picked "Work it out": the stored choice doesn't stick.
        assertEquals(HomeState(AuState.VIC, DOWNLOADS), decide(downloads = listOf(AuState.VIC), stored = HomeState(AuState.SA, CHOSEN)))
        assertNull(decide(stored = HomeState(AuState.SA, CHOSEN)))
    }

    @Test
    fun homeInVictoriaWithAdelaideAlsoDownloadedIsVictoria() {
        // The user's phone: Home in Blackburn South, Adelaide and Melbourne downloaded, SA cameras on.
        assertEquals(
            HomeState(AuState.VIC, HOME_PLACE),
            decide(homePlace = AuState.VIC, phone = AuState.SA, downloads = listOf(AuState.SA, AuState.VIC)),
        )
    }
}
