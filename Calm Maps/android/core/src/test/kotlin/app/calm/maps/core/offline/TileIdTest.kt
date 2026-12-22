package app.calm.maps.core.offline

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TileIdTest {
    @Test
    fun theSpecsFirstIds() {
        // PMTiles v3 spec: z0 is 0, then z1 runs 1..4 along the Hilbert curve, z2 starts at 5.
        assertEquals(0, TileId.of(0, 0, 0))
        assertEquals(1, TileId.of(1, 0, 0))
        assertEquals(2, TileId.of(1, 0, 1))
        assertEquals(3, TileId.of(1, 1, 1))
        assertEquals(4, TileId.of(1, 1, 0))
        assertEquals(5, TileId.of(2, 0, 0))
    }

    @Test
    fun zoomTwoFollowsTheOrderTwoHilbertCurve() {
        // The 4x4 Hilbert curve visits (0,0) (1,0) (1,1) (0,1) (0,2) (0,3) (1,3) (1,2) (2,2) (2,3) (3,3) (3,2)
        // (3,1) (2,1) (2,0) (3,0).
        assertEquals(5 + 1, TileId.of(2, 1, 0))
        assertEquals(5 + 4, TileId.of(2, 0, 2))
        assertEquals(5 + 8, TileId.of(2, 2, 2))
        assertEquals(5 + 15, TileId.of(2, 3, 0))
        assertEquals(21, TileId.of(3, 0, 0))
    }

    @Test
    fun idsTurnBackIntoTheirTiles() {
        for (z in 0..6) {
            val n = 1 shl z
            for (x in 0 until n) for (y in 0 until n) {
                assertEquals(Tile(z, x, y), TileId.toTile(TileId.of(z, x, y)))
            }
        }
        // A deep tile: Melbourne's CBD at z15.
        assertEquals(Tile(15, 29578, 20106), TileId.toTile(TileId.of(15, 29578, 20106)))
    }

    @Test
    fun neighbouringIdsAreNeighbouringTiles() {
        for (z in 1..6) {
            val first = TileId.of(z, 0, 0)
            val count = 1L shl (2 * z)
            for (id in first until first + count - 1) {
                val a = TileId.toTile(id)
                val b = TileId.toTile(id + 1)
                assertEquals(1, abs(a.x - b.x) + abs(a.y - b.y), "ids $id and ${id + 1} at z$z")
            }
        }
    }

    @Test
    fun tilesOutsideTheirZoomAreRejected() {
        assertFailsWith<IllegalArgumentException> { TileId.of(1, 2, 0) }
        assertFailsWith<IllegalArgumentException> { TileId.of(27, 0, 0) }
    }
}
