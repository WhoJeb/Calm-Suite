package app.calm.maps.core.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TileCoverTest {
    private fun tiles(box: Bbox, minZoom: Int, maxZoom: Int) = TileCover.ids(box, minZoom, maxZoom).map(TileId::toTile)

    @Test
    fun zoomZeroIsTheWholeWorldInOneTile() {
        assertEquals(listOf(Tile(0, 0, 0)), tiles(Bbox(144.9, -37.9, 145.0, -37.8), 0, 0))
    }

    @Test
    fun aBoxInOneQuadrantTakesThatQuadrantsTile() {
        // South-east of 0,0: column 1, row 1 at zoom 1.
        assertEquals(listOf(Tile(1, 1, 1)), tiles(Bbox(10.0, -20.0, 20.0, -10.0), 1, 1))
    }

    @Test
    fun aBoxAcrossTheEquatorAndPrimeMeridianTakesTheFourMiddleTiles() {
        val z2 = tiles(Bbox(-1.0, -1.0, 1.0, 1.0), 2, 2).toSet()
        assertEquals(setOf(Tile(2, 1, 1), Tile(2, 2, 1), Tile(2, 1, 2), Tile(2, 2, 2)), z2)
    }

    @Test
    fun melbournesCbdIsTheSlippyMapTileAtZoom15() {
        // OpenStreetMap wiki's slippy-map formula gives 29578/20106 for Flinders St station's corner.
        val cbd = Bbox(144.9630, -37.8137, 144.9632, -37.8135)
        assertEquals(listOf(Tile(15, 29578, 20106)), tiles(cbd, 15, 15))
    }

    @Test
    fun everyZoomFromMinToMaxIsCoveredAndIdsAreSortedAndUnique() {
        val box = Bbox(144.90, -37.85, 145.00, -37.78)
        val ids = TileCover.ids(box, 0, 14)
        assertEquals(ids.sorted(), ids.toList())
        assertEquals(ids.size, ids.toSet().size)
        assertEquals((0..14).toSet(), ids.map { TileId.toTile(it).z }.toSet())
        assertEquals(ids.size.toLong(), TileCover.count(box, 0, 14))
    }

    @Test
    fun countGrowsAboutFourfoldPerZoom() {
        val box = Bbox(144.5, -38.2, 145.5, -37.5)
        val z14 = TileCover.count(box, 14, 14)
        val z15 = TileCover.count(box, 15, 15)
        assertTrue(z15 in (3.5 * z14).toLong()..(4.5 * z14).toLong(), "z14 $z14, z15 $z15")
    }
}
