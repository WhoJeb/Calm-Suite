package app.calm.maps.ui.savedlists

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.SavedList
import app.calm.maps.ui.components.UndoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Looking after lists (ADR 0006 amendment 2026-12-20): sharing, the Saved screen's groups, and the Undo words. */
class ListCareTest {
    private val cafe = Place(
        LatLng(-33.8961, 151.1771),
        Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
        name = "Marlowe & Finch", source = PlaceSource.OSM, id = UUID.randomUUID(), lists = setOf("want"),
    )
    private val pin = Place(LatLng(-37.8136, 144.9631), source = PlaceSource.USER, id = UUID.randomUUID(), label = "Mum's")

    @Test
    fun `a shared list is its name, then each place's name, address and map link`() {
        assertEquals(
            """
            Want to go

            Marlowe & Finch
            12 Smith St, Newtown NSW 2042
            https://www.openstreetmap.org/?mlat=-33.896100&mlon=151.177100#map=17/-33.896100/151.177100

            Mum's
            https://www.openstreetmap.org/?mlat=-37.813600&mlon=144.963100#map=17/-37.813600/144.963100
            """.trimIndent(),
            listShareText("Want to go", listOf(cafe, pin)),
        )
    }

    @Test
    fun `a bare address is shared once, as its name`() {
        val house = Place(LatLng(-33.8936, 151.1829), Address(houseNumber = "27", street = "Wilson St", locality = "Newtown"), source = PlaceSource.GNAF)
        assertEquals(
            "Home list\n\n27 Wilson St, Newtown\nhttps://www.openstreetmap.org/?mlat=-33.893600&mlon=151.182900#map=17/-33.893600/151.182900",
            listShareText("Home list", listOf(house)),
        )
    }

    @Test
    fun `other saved places are those in no list that aren't Home or Work`() {
        val home = pin.copy(id = UUID.randomUUID(), label = "Home")
        val kept = cafe.copy(id = UUID.randomUUID(), lists = emptySet(), kept = true)
        val others = otherSavedPlaces(listOf(cafe, pin, home, kept), homeId = home.id.toString(), workId = null)
        assertEquals(listOf(pin.id, kept.id), others.map { it.id })
    }

    @Test
    fun `delete place says when it will also un-set Home or Work`() {
        assertNull(roleWarning(isHome = false, isWork = false))
        assertEquals("Also un-sets Home", roleWarning(isHome = true, isWork = false))
        assertEquals("Also un-sets Work", roleWarning(isHome = false, isWork = true))
        assertEquals("Also un-sets Home and Work", roleWarning(isHome = true, isWork = true))
    }

    @Test
    fun `undo messages are short and plain`() {
        assertEquals("Removed from Want to go", UndoText.removed("Want to go"))
        assertEquals("Deleted Marlowe & Finch", UndoText.deletedPlace("Marlowe & Finch"))
        assertEquals("Deleted Want to go. Its places are still saved.", UndoText.deletedList("Want to go"))
    }

    @Test
    fun `editing a list starts from its name, colour and icon`() {
        val draft = NewListDraft.of(SavedList("want", "Want to go", ListColour.BLUE, ListIcon.FLAG))
        assertEquals(NewListDraft("Want to go", ListColour.BLUE, ListIcon.FLAG), draft)
        assertTrue(draft.canCreate)
        assertFalse(draft.copy(name = "  ").canCreate)
    }

    @Test
    fun `undo runs once, and a newer message replaces an older one`() {
        val state = UndoState()
        var undone = ""
        state.show("Removed from A") { undone += "a" }
        val first = state.shown!!
        state.show("Removed from B") { undone += "b" }
        assertEquals("Removed from B", state.shown?.text)
        // The older message timing out doesn't hide the newer one.
        state.dismiss(first)
        assertEquals("Removed from B", state.shown?.text)
        state.undo()
        state.undo()
        assertEquals("b", undone)
        assertNull(state.shown)
    }
}
