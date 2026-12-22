package app.calm.maps.core.offline

/** One map tile: zoom [z], column [x] from the west, row [y] from the north (the XYZ scheme). */
data class Tile(val z: Int, val x: Int, val y: Int)

/**
 * PMTiles v3 tile IDs: every tile of every zoom on one number line. Zoom 0 is 0; each zoom's tiles follow all the
 * tiles of lower zooms, in the order a Hilbert curve visits them. Neighbouring IDs are neighbouring tiles, which
 * is why a city's tiles sit in a few long runs of a clustered archive and can be fetched in few requests.
 */
object TileId {
    /** The deepest zoom whose IDs fit in a [Long] with room to spare (the spec allows up to 31 in unsigned 64-bit). */
    const val MAX_ZOOM = 26

    /** The first ID of zoom [z]: the count of all tiles at lower zooms, (4^z - 1) / 3. */
    fun firstOf(z: Int): Long = ((1L shl (2 * z)) - 1) / 3

    fun of(tile: Tile): Long = of(tile.z, tile.x, tile.y)

    fun of(z: Int, x: Int, y: Int): Long {
        require(z in 0..MAX_ZOOM) { "zoom $z out of range" }
        val n = 1L shl z
        require(x in 0 until n && y in 0 until n) { "tile $z/$x/$y is outside zoom $z" }
        var rx: Long
        var ry: Long
        var d = 0L
        var tx = x.toLong()
        var ty = y.toLong()
        var s = n / 2
        while (s > 0) {
            rx = if (tx and s != 0L) 1 else 0
            ry = if (ty and s != 0L) 1 else 0
            d += s * s * ((3 * rx) xor ry)
            // Rotate the quadrant so the curve inside it runs the right way.
            if (ry == 0L) {
                if (rx == 1L) {
                    tx = n - 1 - tx
                    ty = n - 1 - ty
                }
                val t = tx; tx = ty; ty = t
            }
            s /= 2
        }
        return firstOf(z) + d
    }

    fun toTile(id: Long): Tile {
        require(id >= 0) { "negative tile id" }
        var z = 0
        while (z < MAX_ZOOM && firstOf(z + 1) <= id) z++
        val n = 1L shl z
        var t = id - firstOf(z)
        var x = 0L
        var y = 0L
        var s = 1L
        while (s < n) {
            val rx = 1 and (t / 2).toInt()
            val ry = 1 and (t xor rx.toLong()).toInt()
            if (ry == 0) {
                if (rx == 1) {
                    x = s - 1 - x
                    y = s - 1 - y
                }
                val tmp = x; x = y; y = tmp
            }
            x += s * rx
            y += s * ry
            t /= 4
            s *= 2
        }
        return Tile(z, x.toInt(), y.toInt())
    }
}
