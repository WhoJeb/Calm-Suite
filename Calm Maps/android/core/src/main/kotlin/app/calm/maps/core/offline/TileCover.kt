package app.calm.maps.core.offline

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/**
 * Which tiles cover a [Bbox], at each zoom from min to max: the standard Web Mercator ("slippy map") tiles that the
 * box touches. A city download keeps all of them, so the city draws at every zoom (ADR 0005 decision 1).
 */
object TileCover {
    /** Web Mercator stops here; tiles don't reach the poles. */
    private const val MAX_LAT = 85.05112878

    /** Every covering tile's ID, sorted and unique. */
    fun ids(box: Bbox, minZoom: Int, maxZoom: Int): LongArray {
        val total = count(box, minZoom, maxZoom)
        require(total <= Int.MAX_VALUE) { "$total tiles is too many for one download" }
        val out = LongArray(total.toInt())
        var i = 0
        for (z in minZoom..maxZoom) {
            val r = range(box, z)
            for (x in r.minX..r.maxX) for (y in r.minY..r.maxY) out[i++] = TileId.of(z, x, y)
        }
        out.sort()
        return out
    }

    /** How many tiles [ids] would return, without listing them. */
    fun count(box: Bbox, minZoom: Int, maxZoom: Int): Long =
        (minZoom..maxZoom).sumOf { z -> range(box, z).let { (it.maxX - it.minX + 1).toLong() * (it.maxY - it.minY + 1) } }

    private data class Range(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int)

    private fun range(box: Bbox, z: Int): Range {
        require(z in 0..TileId.MAX_ZOOM) { "zoom $z out of range" }
        val n = 1 shl z
        return Range(
            minX = column(box.west, n), maxX = column(box.east, n),
            // Rows count down from the north.
            minY = row(box.north, n), maxY = row(box.south, n),
        )
    }

    private fun column(lng: Double, n: Int): Int = floor((lng + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)

    private fun row(lat: Double, n: Int): Int {
        val rad = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        return floor((1.0 - asinh(tan(rad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    }
}
