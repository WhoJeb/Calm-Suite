package app.calm.maps.data.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Valhalla's configuration for the phone, made from the bundled template (`assets/valhalla/config.json`, Valhalla
 * 3.9.3's own defaults from `valhalla_build_config`) with the paths and limits of one build or one router filled in.
 * Pure, so the rules are tested on the JVM.
 */
object ValhallaConfig {
    private val json = Json { prettyPrint = false }

    /** The asset the template is read from. */
    const val TEMPLATE_ASSET = "valhalla/config.json"

    /**
     * Memory the builder may use for tiles it holds: 256 MB, not Valhalla's 1 GB, so a phone app's build stays clear
     * of Android's memory killer (the spike peaked at 1.65 GB with 1 GB).
     */
    const val BUILD_CACHE_BYTES = 256L * 1024 * 1024

    /** Threads for the build: four of the Pixel's eight cores, leaving the phone usable. */
    const val BUILD_THREADS = 4

    /** Tiles the router keeps decoded; the tiles themselves are read from the memory-mapped routes.tar. */
    const val ROUTER_CACHE_BYTES = 64L * 1024 * 1024

    /** For building a route area's tiles into [tileDir] with the bundled admin and time-zone tables. */
    fun forBuild(template: String, tileDir: String, admins: String, timezones: String): String = edit(template) { mjolnir ->
        mjolnir["tile_dir"] = JsonPrimitive(tileDir)
        mjolnir["admin"] = JsonPrimitive(admins)
        mjolnir["timezone"] = JsonPrimitive(timezones)
        mjolnir["max_cache_size"] = JsonPrimitive(BUILD_CACHE_BYTES)
        mjolnir["concurrency"] = JsonPrimitive(BUILD_THREADS)
        // Not built here: no tar, traffic, transit or landmarks, and nothing read from another folder.
        for (key in listOf("tile_extract", "traffic_extract", "landmarks", "transit_dir", "transit_feeds_dir")) mjolnir.remove(key)
    }

    /** For routing from a finished [routesTar]. */
    fun forRouting(template: String, routesTar: String): String = edit(template) { mjolnir ->
        mjolnir["tile_extract"] = JsonPrimitive(routesTar)
        mjolnir["max_cache_size"] = JsonPrimitive(ROUTER_CACHE_BYTES)
        mjolnir["concurrency"] = JsonPrimitive(1)
        for (key in listOf("tile_dir", "traffic_extract", "landmarks", "transit_dir", "transit_feeds_dir", "admin", "timezone")) {
            mjolnir.remove(key)
        }
    }

    private fun edit(template: String, change: (MutableMap<String, JsonElement>) -> Unit): String {
        val root = json.parseToJsonElement(template).jsonObject.toMutableMap()
        val mjolnir = (root["mjolnir"] as? JsonObject)?.toMutableMap() ?: mutableMapOf()
        change(mjolnir)
        root["mjolnir"] = JsonObject(mjolnir)
        return json.encodeToString(JsonObject.serializer(), JsonObject(root))
    }
}
