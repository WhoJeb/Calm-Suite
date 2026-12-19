package app.calm.maps.ui.search

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import app.calm.maps.core.search.ResultGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiTest {
    private val ui = previewSearchUi("12 smith st")

    @Test
    fun groupsAreTitledAsMockup02Does() {
        assertEquals(listOf("Place", "Addresses"), ui.groups.map { it.title })
        assertEquals(listOf(ResultGroup.PLACES, ResultGroup.ADDRESSES), ui.groups.map { it.group })
        assertEquals(14, ui.total)
    }

    @Test
    fun addressesInDistanceOrderSayClosestFirst() {
        assertTrue(ui.groups.single { it.group == ResultGroup.ADDRESSES }.closestFirst)
        assertFalse(ui.groups.single { it.group == ResultGroup.PLACES }.closestFirst)
    }

    @Test
    fun chipsFilterTheRows() {
        assertEquals(13, previewSearchUi("12 smith st", SearchFilter.ADDRESSES).total)
        assertEquals(1, previewSearchUi("12 smith st", SearchFilter.PLACES).total)
        // Within 5 km: the cafe, Marrickville, Surry Hills, Summer Hill and Balmain (4.98 km).
        assertEquals(5, previewSearchUi("12 smith st", SearchFilter.NEAR_ME).total)
    }

    @Test
    fun nothingFoundIsANoMatch() {
        val none = previewSearchUi("12 smth st zzz")
        assertTrue(none.noMatch)
        assertTrue(none.groups.isEmpty())
        assertFalse(previewSearchUi("").noMatch)
    }

    @Test
    fun mockupIconPathsKeepTheirImplicitLines() {
        // SVG's "M x y x2 y2" is a move then a line; the icons are copied in that short form.
        val nodes = addPathNodes("M17.5 17.5 7 7M7 15V7h8")
        assertEquals(PathNode.MoveTo(17.5f, 17.5f), nodes[0])
        assertEquals(PathNode.LineTo(7f, 7f), nodes[1])
    }
}
