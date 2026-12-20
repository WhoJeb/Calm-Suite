package app.calm.maps.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ADR 0005 amendment 2026-12-20 (2): Home's tip names the home state, and doesn't show while none is known. */
class AddressesTipTest {
    @Test
    fun theTipNamesTheHomeState() {
        assertEquals("Get South Australia's addresses for exact address search", addressesTip("SA"))
        assertEquals("Get Victoria's addresses for exact address search", addressesTip("VIC"))
    }

    @Test
    fun noHomeStateNoTip() {
        assertNull(addressesTip(null))
    }
}
