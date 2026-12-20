package app.calm.maps.ui.layers

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.HomeState
import app.calm.maps.core.geo.HomeStateSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR 0008 amendment 2026-12-20 (4): Driving data starts with the home state and lists it first. */
class HomeStateRowTest {
    @Test
    fun theHomeStateIsListedFirstAndTheRestKeepTheirOrder() {
        val usual = listOf(AuState.NSW, AuState.VIC, AuState.QLD, AuState.SA, AuState.WA)
        assertEquals(listOf(AuState.SA, AuState.NSW, AuState.VIC, AuState.QLD, AuState.WA), homeFirst(usual, AuState.SA) { it })
        assertEquals(usual, homeFirst(usual, null) { it })
    }

    @Test
    fun theRowSaysTheStateAndWhereItCameFrom() {
        assertEquals("Home state: South Australia", homeStateTitle(HomeState(AuState.SA, HomeStateSource.PHONE)))
        assertEquals("From where the phone was", homeStateSource(HomeState(AuState.SA, HomeStateSource.PHONE)))
        assertEquals("From Home's address", homeStateSource(HomeState(AuState.VIC, HomeStateSource.HOME_PLACE)))
        assertEquals("Your choice", homeStateSource(HomeState(AuState.SA, HomeStateSource.CHOSEN)))
        assertEquals("Home state: not known yet", homeStateTitle(null))
        assertEquals("Set Home, or tap Change", homeStateSource(null))
    }
}
