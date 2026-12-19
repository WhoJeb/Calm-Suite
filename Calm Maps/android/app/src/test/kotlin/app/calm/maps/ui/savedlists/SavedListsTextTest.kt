package app.calm.maps.ui.savedlists

import app.calm.maps.data.places.MockupSeed
import app.calm.maps.data.places.withPlaces
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedListsTextTest {
    private val lists = withPlaces(MockupSeed.lists, MockupSeed.places)

    @Test
    fun `place lines read as in mockup 08`() {
        val want = lists.single { it.list.id == MockupSeed.WANT_TO_GO }.places
        assertEquals(
            listOf("Cafe · 12 Smith St, Newtown", "Bookshop · 201 King St, Newtown", "Park · Sydney Park Rd, St Peters"),
            want.map(::placeLine),
        )
    }

    @Test
    fun `count lines say whether a list is on the map`() {
        assertEquals("12 places", countLine(lists[0], open = false))
        assertEquals("3 places · showing on map", countLine(lists[1], open = true))
        assertEquals("14 places · hidden on map", countLine(lists[3], open = false))
    }
}
