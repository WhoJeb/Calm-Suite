package app.calm.maps.ui.map

import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One loaded Meridian map style (ADR 0004 decision 2): the style JSON to hand MapLibre, with the tile sources
 * set from [MapSources], and the Meridian colours the app draws its own map images in ([MapIcons]).
 */
internal class MeridianStyle(
    val json: String,
    val colors: Map<String, String>,
    /** The style layer the rain radar goes under (`metadata.calm:rain-radar-below`): over the roads, under labels. */
    val rainRadarBelow: String? = null,
) {
    /** The style's own colour for [key] (bg, surface, ink, ink2, peach, teal, terra, poi, poiic). */
    fun color(key: String): String = colors[key] ?: error("Map style has no colour '$key'")

    companion object {
        /** The style file for a base map and theme: dark is the main look, light the second (GLOSSARY "Base map"). */
        fun assetFor(baseMap: BaseMap, dark: Boolean): String = assetFor(baseMap, if (dark) "meridian-dark" else "meridian-light")

        /**
         * The style file for a base map in the look whose plain map is [styleName] (MeridianColors.mapStyle):
         * `meridian-dark`, `meridian-light`, or one of Nitro's (`nitro`, `nitro-underglow`, `nitro-volt`, ADR 0011).
         * Satellite has one style per look family.
         */
        fun assetFor(baseMap: BaseMap, styleName: String): String = when {
            baseMap == BaseMap.SATELLITE && styleName.startsWith("nitro") -> "styles/nitro-satellite.json"
            baseMap == BaseMap.SATELLITE -> "styles/meridian-satellite.json"
            else -> "styles/$styleName.json"
        }

        fun load(
            assets: AssetManager,
            baseMap: BaseMap,
            dark: Boolean,
            basemapUrl: String = MapSources.BASEMAP_URL,
            satelliteTiles: String = MapSources.SATELLITE_TILES,
        ): MeridianStyle = load(assets, baseMap, if (dark) "meridian-dark" else "meridian-light", basemapUrl, satelliteTiles)

        fun load(
            assets: AssetManager,
            baseMap: BaseMap,
            styleName: String,
            basemapUrl: String = MapSources.BASEMAP_URL,
            satelliteTiles: String = MapSources.SATELLITE_TILES,
        ): MeridianStyle {
            val text = assets.open(assetFor(baseMap, styleName)).bufferedReader().use { it.readText() }
            return parse(text, basemapUrl, satelliteTiles)
        }

        /** Sets the `protomaps` source's URL and the `satellite` source's tiles, and reads `metadata.calm:colors`. */
        fun parse(text: String, basemapUrl: String, satelliteTiles: String): MeridianStyle {
            val style = Json.parseToJsonElement(text).jsonObject
            val sources = style.getValue("sources").jsonObject.mapValues { (id, source) ->
                val fields = source.jsonObject.toMutableMap()
                when (id) {
                    "protomaps" -> fields["url"] = JsonPrimitive(basemapUrl)
                    "satellite" -> fields["tiles"] = JsonArray(listOf(JsonPrimitive(satelliteTiles)))
                }
                JsonObject(fields)
            }
            val patched = JsonObject(style + ("sources" to JsonObject(sources)))
            val colors = style["metadata"]?.jsonObject?.get("calm:colors")?.jsonObject
                ?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
            val rainBelow = style["metadata"]?.jsonObject?.get("calm:rain-radar-below")?.jsonPrimitive?.content
            return MeridianStyle(patched.toString(), colors, rainBelow)
        }
    }
}
