package app.calm.maps.data.weather

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * RainViewer's free radar API (spec "Map views and layers"): the frame list and how to name a frame's tiles.
 *
 * Terms, checked 2026-12-19 (rainviewer.com/api.html, /api/transition-faq.html, /api/weather-maps-api.md):
 * - Free for personal and educational use only; no key, no account. Calm Maps is one person's phone, so it fits.
 * - Credit "Weather data by RainViewer" with a link to rainviewer.com, somewhere visible ([CREDIT], [SITE_URL]).
 * - Since 1 January 2026: zoom 7 at most ([MAX_ZOOM]), the past 2 hours only in 10-minute frames, no nowcast (future)
 *   frames, and one colour scheme, Universal Blue ([COLOR_SCHEME]). 100 requests per IP per minute.
 * - No promise of availability: a failed fetch keeps the last frames and the switch says so.
 *
 * A higher zoom answers with a grey "Zoom Level Not Supported" picture, so nothing here ever names a tile above 7:
 * the map overzooms the zoom-7 tiles instead (MapLibre's raster source `maxzoom`).
 */
object RainViewer {
    const val FRAMES_URL = "https://api.rainviewer.com/public/weather-maps.json"
    const val SITE_URL = "https://www.rainviewer.com/"

    /** The credit the terms ask for. */
    const val CREDIT = "Weather data by RainViewer"

    /** The highest zoom the free API serves (since January 2026). */
    const val MAX_ZOOM = 7

    /** Universal Blue, the only scheme left. */
    const val COLOR_SCHEME = 2

    /** The tiles read for "Rain nearby": at zoom 7 a pixel is about 1 km across in southern Australia. */
    const val TILE_SIZE = 256

    /**
     * The map's tiles: 512 px (the API offers 256 or 512) at the same zoom cover four times the ground per request,
     * which keeps 13 frames of playback well inside RainViewer's 100 requests a minute, and they're sharper.
     */
    const val MAP_TILE_SIZE = 512

    /** For the map: smoothed (`1`), snow drawn in the rain colours (`0`). */
    const val MAP_OPTIONS = "1_0"

    /** For reading rain amounts: not smoothed, so each pixel is one of the colour table's dBZ steps. */
    const val RAW_OPTIONS = "0_0"

    /** The map's tile URL for [frame], with MapLibre's `{z}/{x}/{y}` left in. */
    fun tileTemplate(host: String, frame: RadarFrame): String =
        "$host${frame.path}/$MAP_TILE_SIZE/{z}/{x}/{y}/$COLOR_SCHEME/$MAP_OPTIONS.png"

    /** One tile of [frame] at zoom [z] (never above [MAX_ZOOM]). */
    fun tileUrl(host: String, frame: RadarFrame, z: Int, x: Int, y: Int, options: String = RAW_OPTIONS): String {
        require(z in 0..MAX_ZOOM) { "RainViewer serves zoom 0 to $MAX_ZOOM, not $z" }
        return "$host${frame.path}/$TILE_SIZE/$z/$x/$y/$COLOR_SCHEME/$options.png"
    }
}

/** One radar picture: [time] is when RainViewer made it (UTC), [path] names its tiles under the host. */
data class RadarFrame(val time: Instant, val path: String)

/** What `weather-maps.json` lists: the tile [host] and the past frames, oldest first. */
data class RadarFrames(val host: String, val generated: Instant, val past: List<RadarFrame>) {
    val latest: RadarFrame? get() = past.lastOrNull()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads `weather-maps.json`. Only `radar.past` is used: `nowcast` has been empty since January 2026 and
         * `satellite` isn't wanted. Frames are sorted oldest first; a file with no host or no frames is null.
         */
        fun parse(text: String): RadarFrames? {
            val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            val host = root["host"]?.jsonPrimitive?.contentOrNull?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return null
            val generated = root["generated"]?.jsonPrimitive?.longOrNull?.let(Instant::ofEpochSecond) ?: Instant.EPOCH
            val past = (root["radar"] as? JsonObject)?.get("past")?.jsonArray.orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val time = o["time"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val path = o["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
                RadarFrame(Instant.ofEpochSecond(time), path)
            }.sortedBy { it.time }
            if (past.isEmpty()) return null
            return RadarFrames(host, generated, past)
        }
    }
}
