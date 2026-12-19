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
import org.junit.Test
import java.util.UUID

class SplitPinsTest {
    private val favs = SavedList("favs", "Favourites", ListColour.ROSE, ListIcon.HEART)
    private val coffee = SavedList("coffee", "Coffee", ListColour.BLUE, ListIcon.CUP)
    private val both = Place(LatLng(-34.9, 138.6), source = PlaceSource.OSM, id = UUID.randomUUID(), label = "Lucky", lists = setOf("favs", "coffee"))
    private val onlyCoffee = Place(LatLng(-34.91, 138.6), source = PlaceSource.OSM, id = UUID.randomUUID(), lists = setOf("coffee"))

    private fun lists(f: SavedList = favs, c: SavedList = coffee) =
        listOf(ListWithPlaces(f, listOf(both)), ListWithPlaces(c, listOf(both, onlyCoffee)))

    @Test
    fun `a place in two shown lists is one pin, split into both colours in list order, with the first list's icon`() {
        val pins = listPins(lists(), savedPinsOn = true)
        assertEquals(2, pins.size)
        val pin = pins.single { it.id == pinId(both) }
        assertEquals(listOf(ListColour.ROSE.color, ListColour.BLUE.color), pin.colors)
        assertEquals(PinIcon.HEART, pin.icon)
        assertEquals("Lucky", pin.label)
    }

    @Test
    fun `switching a list off takes its colour and icon out of the pin`() {
        val pin = listPins(lists(f = favs.copy(shownOnMap = false)), savedPinsOn = true).single { it.id == pinId(both) }
        assertEquals(listOf(ListColour.BLUE.color), pin.colors)
        assertEquals(PinIcon.CUP, pin.icon)
    }

    @Test
    fun `with every list off, or Saved pins off, nothing draws`() {
        assertEquals(emptyList<Any>(), listPins(lists(favs.copy(shownOnMap = false), coffee.copy(shownOnMap = false)), true))
        assertEquals(emptyList<Any>(), listPins(lists(), savedPinsOn = false))
    }

    @Test
    fun `an open list shows only its own places in its own look, even if hidden on the map`() {
        val pins = listPins(lists(f = favs.copy(shownOnMap = false)), savedPinsOn = false, only = "favs")
        assertEquals(listOf(pinId(both)), pins.map { it.id })
        assertEquals(listOf(ListColour.ROSE.color), pins.single().colors)
    }

    @Test
    fun `Home is left to its own pin`() {
        val pins = listPins(lists(), savedPinsOn = true, roleIds = setOf(both.id.toString()))
        assertEquals(listOf(pinId(onlyCoffee)), pins.map { it.id })
    }

    @Test
    fun `tapping a split pin opens its place`() {
        assertEquals(both, savedPlaceAt(MapEvent.PinTap(PinGroups.LISTS, pinId(both)), lists()))
    }
}
