package app.calm.maps.ui.home

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.data.places.PlaceRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words on Home's Home and Work chips (ADR 0006 amendment 2026-12-20 (2)). */
class QuickChipTextTest {
    private val smithSt = Place(LatLng(-34.92, 138.6), Address(houseNumber = "12", street = "Smith St"), source = PlaceSource.GNAF, label = "Home")

    @Test
    fun `the chip's time reads as on the route preview`() {
        assertEquals("12 min", chipTime(12))
        assertEquals("1 h 5 min", chipTime(65))
        assertNull(chipTime(null))
    }

    @Test
    fun `the hold hint names the chips that are set`() {
        assertEquals("Hold Home or Work for its card", holdHint(home = true, work = true))
        assertEquals("Hold Home for its card", holdHint(home = true, work = false))
        assertEquals("Hold Work for its card", holdHint(home = false, work = true))
        assertNull(holdHint(home = false, work = false))
    }

    @Test
    fun `picking Home says where Home is now`() {
        assertEquals("Home is now 12 Smith St", pickedText(PlaceRole.HOME, smithSt))
        assertEquals("Work is now Marlowe & Finch", pickedText(PlaceRole.WORK, smithSt.copy(name = "Marlowe & Finch")))
        assertEquals("Home is set", pickedText(PlaceRole.HOME, Place(LatLng(-34.9, 138.5), source = PlaceSource.USER)))
    }

    @Test
    fun `the pick header and box say what is being chosen`() {
        assertEquals("Choose your Home", pickTitle(PlaceRole.HOME))
        assertEquals("Choose your Work", pickTitle(PlaceRole.WORK))
    }
}
