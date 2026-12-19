package app.calm.maps.data.places

import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SavedPlacesRepositoryTest {
    private val repository = InMemorySavedPlacesRepository()

    @Test
    fun `the seed has mockup 08's lists, counts and map states`() = runTest {
        val lists = withPlaces(repository.lists.first(), repository.places.first())
        assertEquals(listOf("Favourites", "Want to go", "Work sites", "Tassie trip · March"), lists.map { it.list.name })
        assertEquals(listOf(12, 3, 5, 14), lists.map { it.count })
        assertEquals(listOf(true, true, true, false), lists.map { it.list.shownOnMap })
        assertEquals(listOf("Marlowe & Finch", "Hollow Oak Books", "Sydney Park wetlands"), lists[1].places.map { it.name })
    }

    @Test
    fun `home and work are the labelled places`() = runTest {
        assertEquals("Wilson St", repository.home.first()?.address?.street)
        assertEquals("Market St", repository.work.first()?.address?.street)
    }

    @Test
    fun `hiding a list keeps its places`() = runTest {
        repository.setShownOnMap(MockupSeed.WANT_TO_GO, false)
        assertFalse(repository.lists.first().single { it.id == MockupSeed.WANT_TO_GO }.shownOnMap)
        assertEquals(3, repository.placesIn(MockupSeed.WANT_TO_GO).first().size)
    }

    @Test
    fun `a new list goes at the end, empty and shown`() = runTest {
        val list = repository.addList("Dog parks", ListColour.GREEN, ListIcon.PIN)
        assertEquals(list, repository.lists.first().last())
        assertEquals(0, repository.placesIn(list.id).first().size)
    }

    @Test
    fun `the suburb chip names the nearest saved place's suburb, if close`() {
        val places = MockupSeed.places
        assertEquals("Newtown", nearbyLocality(places, LatLng(-33.8978, 151.1794)))
        assertNull(nearbyLocality(places, LatLng(-37.8136, 144.9631)))
    }
}
