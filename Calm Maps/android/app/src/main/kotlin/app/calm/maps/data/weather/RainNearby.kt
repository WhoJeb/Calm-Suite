package app.calm.maps.data.weather

import app.calm.maps.core.geo.LatLng
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** One decoded radar tile: [argb] is a pixel as Android packs it (alpha in the top byte). */
interface TilePixels {
    val width: Int
    val height: Int
    fun argb(x: Int, y: Int): Int
}

/** What the latest radar picture shows round a point. */
enum class RainHere { RAIN, DRY, UNKNOWN }

/**
 * "Rain nearby" (mockup 07's chip), read honestly from the radar picture itself: is there rain within [RADIUS_METRES]
 * of a point in one frame?
 *
 * The frame's zoom-7 tiles are fetched unsmoothed ([RainViewer.RAW_OPTIONS]), so every pixel is one step of
 * RainViewer's Universal Blue colour table (rainviewer.com/files/rainviewer_api_colors_table.csv, read 2026-12-19):
 * below 15 dBZ the steps are translucent beige (drizzle, or radar clutter), and from 15 dBZ up they are fully opaque
 * blues, then yellows, reds and pinks. So "rain" here means an opaque pixel: 15 dBZ or more, light rain (about
 * 0.3 mm an hour by the usual Marshall-Palmer reading) or heavier. At zoom 7 a pixel is about 1 km across in southern
 * Australia; [MIN_PIXELS] of them must be wet so one speck of clutter doesn't count.
 *
 * It says nothing about where rain is heading, and nothing when a tile couldn't be read ([RainHere.UNKNOWN]).
 */
object RainNearby {
    const val RADIUS_METRES = 5_000.0
    const val MIN_PIXELS = 3

    /** Universal Blue is fully opaque from 15 dBZ up and translucent below. */
    fun isRain(argb: Int): Boolean = (argb ushr 24) == 0xFF

    /** A tile at [RainViewer.MAX_ZOOM] and the pixels of it to look at. */
    data class TileArea(val x: Int, val y: Int, val pixels: List<Pair<Int, Int>>)

    /** The zoom-7 tiles (usually one) and pixels within [radiusMetres] of [at]. */
    fun area(at: LatLng, radiusMetres: Double = RADIUS_METRES, zoom: Int = RainViewer.MAX_ZOOM): List<TileArea> {
        val size = RainViewer.TILE_SIZE
        val world = size.toDouble() * (1 shl zoom)
        val lat = at.lat.coerceIn(-85.0, 85.0)
        val cx = (at.lng + 180.0) / 360.0 * world
        val rad = Math.toRadians(lat)
        val cy = (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * world
        val metresPerPixel = EARTH_CIRCUMFERENCE * cos(rad) / world
        val r = radiusMetres / metresPerPixel
        val tiles = 1 shl zoom
        val byTile = linkedMapOf<Pair<Int, Int>, MutableList<Pair<Int, Int>>>()
        val y0 = floor(cy - r).toInt().coerceAtLeast(0)
        val y1 = floor(cy + r).toInt().coerceAtMost(world.toInt() - 1)
        for (py in y0..y1) {
            for (px in floor(cx - r).toInt()..floor(cx + r).toInt()) {
                val dx = px + 0.5 - cx
                val dy = py + 0.5 - cy
                if (dx * dx + dy * dy > r * r) continue
                val tx = Math.floorMod(Math.floorDiv(px, size), tiles)
                val ty = py / size
                byTile.getOrPut(tx to ty) { mutableListOf() } += Math.floorMod(px, size) to (py % size)
            }
        }
        return byTile.map { (tile, pixels) -> TileArea(tile.first, tile.second, pixels) }
    }

    /** Reads [area]'s pixels from [tiles] (null for a tile that couldn't be had). */
    fun check(area: List<TileArea>, tiles: (x: Int, y: Int) -> TilePixels?): RainHere {
        var wet = 0
        var unknown = false
        for (t in area) {
            val pixels = tiles(t.x, t.y)
            if (pixels == null) {
                unknown = true
                continue
            }
            for ((x, y) in t.pixels) {
                if (x < pixels.width && y < pixels.height && isRain(pixels.argb(x, y))) wet++
                if (wet >= MIN_PIXELS) return RainHere.RAIN
            }
        }
        return if (unknown) RainHere.UNKNOWN else RainHere.DRY
    }

    private const val EARTH_CIRCUMFERENCE = 40_075_016.686
}
