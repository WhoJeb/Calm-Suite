package app.calm.maps.data.search

import app.calm.maps.core.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPointsTest {
    private val newtown = LatLng(-33.8978, 151.1794)
    private val nearby = LatLng(-33.9000, 151.1800)
    private val melbourne = LatLng(-37.8136, 144.9631)

    @Test
    fun `unknown location measures from the map centre`() {
        val p = SearchPoints.of(null, newtown)
        assertTrue(p.fromMapCentre)
        assertEquals(newtown, p.origin)
        assertEquals(newtown, p.searchPoint)
        assertTrue(SearchPoints.of(LocationProvider.NONE.lastKnown(), newtown).fromMapCentre)
    }

    @Test
    fun `a known location is where distances start and, while the map is around it, where search looks`() {
        val p = SearchPoints.of(nearby, newtown)
        assertFalse(p.fromMapCentre)
        assertEquals(nearby, p.origin)
        assertEquals(nearby, p.searchPoint)
    }

    @Test
    fun `after the map moves away, search looks at the map but distances stay from the user`() {
        val p = SearchPoints.of(newtown, melbourne)
        assertEquals(newtown, p.origin)
        assertEquals(melbourne, p.searchPoint)
    }
}
