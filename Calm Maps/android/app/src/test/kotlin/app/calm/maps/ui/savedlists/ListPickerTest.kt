package app.calm.maps.ui.savedlists

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.SaveChoice
import app.calm.maps.data.places.SavedList
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.PinGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ListPickerTest {
    private val favs = SavedList("favs", "Favourites", ListColour.ROSE, ListIcon.HEART)
    private val want = SavedList("want", "Want to go", ListColour.BLUE, ListIcon.FLAG)
    private val place = Place(LatLng(-33.9, 151.18), name = "Marlowe & Finch", source = PlaceSource.OSM, lists = setOf("favs"), note = "Cookies")

    @Test
    fun `the picker opens with the place's lists, note and roles`() {
        val state = ListPickerState.of(place, isHome = false, isWork = true)
        assertEquals(setOf("favs"), state.lists)
        assertEquals("Cookies", state.note)
        assertTrue(state.work)
        assertFalse(state.home)
    }

    @Test
    fun `a role's own name isn't offered back as the place's name`() {
        val home = place.copy(label = "Home")
        assertEquals("", ListPickerState.of(home, isHome = true, isWork = false).label)
        assertEquals("Home", ListPickerState.of(home, isHome = false, isWork = false).label)
    }

    @Test
    fun `ticking toggles lists, Home and Work`() {
        val state = ListPickerState().toggle("want").toggle("favs").toggle("want").toggleHome().toggleWork().toggleWork()
        assertEquals(setOf("favs"), state.lists)
        assertTrue(state.home)
        assertFalse(state.work)
    }

    @Test
    fun `done saves trimmed text and only lists that still exist`() {
        val state = ListPickerState(label = "  Mum's ", note = " ", lists = setOf("favs", "gone"), home = true)
        assertEquals(SaveChoice(label = "Mum's", note = null, lists = setOf("favs"), home = true), state.choice(listOf(favs, want)))
    }

    @Test
    fun `nothing ticked and nothing written means not saved`() {
        assertFalse(ListPickerState().keepsPlace)
        assertTrue(ListPickerState(note = "x").keepsPlace)
        assertTrue(ListPickerState(work = true).keepsPlace)
    }

    @Test
    fun `a new list starts in the least used colour and icon, needs a name, and is ticked once made`() {
        val opened = ListPickerState().startNewList(listOf(favs, want))
        val draft = opened.draft!!
        assertEquals(ListColour.GREEN, draft.colour)
        assertEquals(ListIcon.BRIEFCASE, draft.icon)
        assertFalse(draft.canCreate)
        assertTrue(draft.copy(name = "Dog parks").canCreate)
        assertFalse(draft.copy(name = "   ").canCreate)
        assertFalse(ListIcon.HOME in NewListDraft.PICKABLE_ICONS)

        val made = SavedList("dogs", "Dog parks", draft.colour, draft.icon)
        val after = opened.created(made)
        assertNull(after.draft)
        assertEquals(setOf("dogs"), after.lists)
        assertNull(opened.cancelNewList().draft)
    }

    @Test
    fun `a saved card says Saved`() {
        assertTrue(isSaved(place, isHome = false, isWork = false))
        assertFalse(isSaved(place.copy(lists = emptySet(), note = null), isHome = false, isWork = false))
        assertTrue(isSaved(place.copy(lists = emptySet(), note = null), isHome = true, isWork = false))
    }

    @Test
    fun `a tap on a saved pin finds its place`() {
        val saved = place.copy(id = UUID.randomUUID())
        val lists = listOf(ListWithPlaces(favs, listOf(saved)), ListWithPlaces(want, emptyList()))
        assertEquals(saved, savedPlaceAt(MapEvent.PinTap(PinGroups.LISTS, saved.id.toString()), lists))
        assertNull(savedPlaceAt(MapEvent.PinTap(PinGroups.SEARCH, saved.id.toString()), lists))
        assertNull(savedPlaceAt(MapEvent.Tap(saved.point), lists))
    }

    @Test
    fun `Home's row says which place it would replace`() {
        val smithSt = Place(LatLng(-34.92, 138.6), address = app.calm.maps.core.place.Address(houseNumber = "12", street = "Smith St", locality = "Unley"),
            source = PlaceSource.GNAF, id = UUID.randomUUID(), label = "Home")
        assertEquals("One place, one tap from the map", roleLine(current = null, place = place))
        assertEquals("Replaces 12 Smith St", roleLine(current = smithSt, place = place))
        // The place that is Home already: nothing to replace.
        assertEquals("One place, one tap from the map", roleLine(current = smithSt, place = smithSt.copy(note = "Side gate")))
        // A named place goes by its name; a bare pin is "a pin".
        assertEquals("Replaces Marlowe & Finch", roleLine(current = place.copy(id = UUID.randomUUID()), place = smithSt))
        val pin = Place(LatLng(-34.9, 138.5), source = PlaceSource.USER, id = UUID.randomUUID(), label = "Work")
        assertEquals("Replaces a pin", roleLine(current = pin, place = place))
    }

    @Test
    fun `a place's plain name is its name, else its street address`() {
        assertEquals("Marlowe & Finch", plainName(place))
        val unit = Place(LatLng(-34.92, 138.6), address = app.calm.maps.core.place.Address(unit = "3", houseNumber = "12", street = "Smith St"), source = PlaceSource.GNAF, label = "Home")
        assertEquals("3/12 Smith St", plainName(unit))
        assertEquals("Unley", plainName(Place(LatLng(-34.9, 138.5), address = app.calm.maps.core.place.Address(locality = "Unley"), source = PlaceSource.USER)))
        assertNull(plainName(Place(LatLng(-34.9, 138.5), source = PlaceSource.USER, label = "Home")))
    }
}
