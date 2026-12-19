package app.calm.maps.ui.savedlists

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.SavedList
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.map.PinIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OwnPinsTest {
    private fun place(label: String?, lists: Set<String> = emptySet()) = Place(
        LatLng(-37.84, 145.15), source = PlaceSource.OSM, id = UUID.randomUUID(), label = label, lists = lists,
    )

    private val home = place("Home")
    private val work = place("Work")
    private val mums = place("Mum's")
    private val cafe = place(null, lists = setOf("favs"))
    private val favs = SavedList("favs", "Favourites", ListColour.ROSE, ListIcon.HEART)

    @Test
    fun `Home and Work get their own pins with the house and briefcase, even in no list`() {
        val pins = ownPins(listOf(home, work), homeId = home.id.toString(), workId = work.id.toString())
        assertEquals(listOf(PinIcon.HOME, PinIcon.BRIEFCASE), pins.map { it.icon })
        assertEquals(listOf("Home", "Work"), pins.map { it.label })
    }

    @Test
    fun `a saved place in no list still shows, and a place in a list is left to its list`() {
        val pins = ownPins(listOf(mums, cafe), homeId = null, workId = null)
        assertEquals(listOf(pinId(mums)), pins.map { it.id })
    }

    @Test
    fun `Home in a list draws once, as Home, not again in the list`() {
        val homeInFavs = home.copy(lists = setOf("favs"))
        val lists = listOf(ListWithPlaces(favs, listOf(homeInFavs, cafe)))
        assertEquals(listOf(PinIcon.HOME), ownPins(listOf(homeInFavs, cafe), home.id.toString(), null).map { it.icon })
        assertEquals(listOf(cafe), withoutRoles(lists, setOf(home.id.toString())).single().places)
    }

    @Test
    fun `tapping an own pin finds its place`() {
        val event = MapEvent.PinTap(PinGroups.OWN, pinId(home))
        assertEquals(home, savedPlaceAt(event, emptyList(), listOf(home, work)))
        assertTrue(savedPlaceAt(MapEvent.PinTap(PinGroups.OWN, "nope"), emptyList(), listOf(home)) == null)
    }
}
