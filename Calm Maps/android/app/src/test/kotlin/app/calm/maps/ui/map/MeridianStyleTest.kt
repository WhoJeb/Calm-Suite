package app.calm.maps.ui.map

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Checks the built style assets against what the app expects of them (run build_styles.py after editing it). */
class MeridianStyleTest {
    private val assets = File("src/main/assets")
    private val styles = (
        listOf(BaseMap.SIMPLE to true, BaseMap.SIMPLE to false, BaseMap.SATELLITE to true)
            .map { (base, dark) -> MeridianStyle.assetFor(base, dark) } +
            // Nitro (ADR 0011): every colourway, and its satellite.
            NITRO_STYLES.map { MeridianStyle.assetFor(BaseMap.SIMPLE, it) } + MeridianStyle.assetFor(BaseMap.SATELLITE, "nitro")
        ).associateWith { File(assets, it).readText() }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun layers(style: JsonObject) = style.getValue("layers").jsonArray.map { it.jsonObject }

    @Test
    fun `the source URLs come from the app, not the file`() {
        for ((name, text) in styles) {
            val parsed = json(MeridianStyle.parse(text, "pmtiles://file:///x/map.pmtiles", "https://tiles/{z}/{y}/{x}").json)
            val sources = parsed.getValue("sources").jsonObject
            assertEquals(name, "pmtiles://file:///x/map.pmtiles", sources.getValue("protomaps").jsonObject.getValue("url").jsonPrimitive.content)
            sources["satellite"]?.let {
                assertEquals(name, "https://tiles/{z}/{y}/{x}", it.jsonObject.getValue("tiles").jsonArray.single().jsonPrimitive.content)
            }
        }
    }

    @Test
    fun `every style has the app's sources and layers, and the colours its images are drawn in`() {
        for ((name, text) in styles) {
            val style = json(text)
            val sources = style.getValue("sources").jsonObject.keys
            val layerIds = layers(style).map { it.getValue("id").jsonPrimitive.content }
            assertTrue(name, "calm-pins" in sources && "calm-routes" in sources && "calm-pins" in layerIds && "calm-route" in layerIds)
            // Rain radar's frames are added by the app at runtime (MapLibreController.applyRadar), not in the style.
            for (layer in MapLayer.entries - MapLayer.RAIN_RADAR) {
                val id = MapLibreController.layerId(layer)
                assertTrue("$name: $id", id in sources && id in layerIds)
            }
            val colors = MeridianStyle.parse(text, "", "").colors
            for (key in listOf("bg", "surface", "ink", "ink2", "peach", "poi", "poiic")) assertTrue("$name: $key", key in colors)
        }
    }

    @Test
    fun `every style can draw Driver mode's racetrack`() {
        for ((name, text) in styles) {
            val style = json(text)
            val layerIds = layers(style).map { it.getValue("id").jsonPrimitive.content }
            assertTrue(name, "calm-racing" in style.getValue("sources").jsonObject.keys)
            for (id in listOf("calm-racing-track", "calm-racing-edge", "calm-racing-kerb", "calm-racing-line", "calm-racing-apex")) {
                assertTrue("$name: $id", id in layerIds)
            }
            // Under the labels, like the routes.
            assertTrue(name, layerIds.indexOf("calm-racing-line") < layerIds.indexOf("label-road-major"))
        }
    }

    @Test
    fun `Nitro's colourways are one style in different colours, and Nitro keeps satellite separate`() {
        val base = layers(json(styles.getValue("styles/nitro.json")))
        for (way in NITRO_STYLES) {
            val other = layers(json(styles.getValue("styles/$way.json")))
            assertEquals(way, base.map { it["id"] }, other.map { it["id"] })
        }
        assertEquals("styles/nitro-satellite.json", MeridianStyle.assetFor(BaseMap.SATELLITE, "nitro-volt"))
        assertEquals("styles/meridian-satellite.json", MeridianStyle.assetFor(BaseMap.SATELLITE, "meridian-light"))
    }

    @Test
    fun `dark and light are the same style in different colours`() {
        val dark = layers(json(styles.getValue("styles/meridian-dark.json")))
        val light = layers(json(styles.getValue("styles/meridian-light.json")))
        assertEquals(dark.map { it["id"] }, light.map { it["id"] })
        assertEquals(dark.map { it["filter"] }, light.map { it["filter"] })
    }

    @Test
    fun `every font has glyphs and every named icon has a drawing`() {
        val iconNames = json(File(assets, "styles/icons.json").readText()).getValue("icons").jsonObject.keys
        for (icon in PinIcon.entries - PinIcon.DOT) assertTrue(icon.key, icon.key in iconNames)
        for ((name, text) in styles) {
            for (layer in layers(json(text))) {
                val layout = layer["layout"]?.jsonObject ?: continue
                layout["text-font"]?.jsonArray?.forEach { font ->
                    assertTrue("$name: ${font.jsonPrimitive.content}", File(assets, "glyphs/${font.jsonPrimitive.content}/0-255.pbf").isFile)
                }
                strings(layout["icon-image"]).filter { it.startsWith("poi-") }.forEach {
                    assertTrue("$name: $it", it.removePrefix("poi-") in iconNames)
                }
            }
        }
    }

    @Test
    fun `the rain radar goes over the roads and under the routes and every label`() {
        for ((name, text) in styles) {
            val below = MeridianStyle.parse(text, "", "").rainRadarBelow
            val ids = layers(json(text)).map { it.getValue("id").jsonPrimitive.content }
            val at = ids.indexOf(below)
            assertTrue("$name: $below", at > 0)
            val firstLabel = ids.indexOfFirst { it.startsWith("label-") }
            assertTrue("$name: radar under labels", at < firstLabel && at < ids.indexOf("calm-route"))
            assertTrue("$name: radar over the roads", ids.take(at).any { it.startsWith("road-") || it == "satellite" })
        }
    }

    @Test
    fun `approved-only mobile sites wait for street zoom, used ones show at every zoom and shade by use`() {
        val hot = MapLibreController.layerId(MapLayer.MOBILE_CAMERA_HOTSPOTS)
        for ((name, text) in styles) {
            val byId = layers(json(text)).associateBy { it.getValue("id").jsonPrimitive.content }
            for (id in listOf("$hot-approved", "$hot-sites-approved")) {
                val layer = byId.getValue(id)
                assertEquals("$name: $id", 14.0, layer.getValue("minzoom").jsonPrimitive.content.toDouble(), 0.0)
                assertTrue("$name: $id", "\"APPROVED_ONLY\"" in layer.getValue("filter").toString())
            }
            for (id in listOf(hot, "$hot-sites")) {
                val layer = byId.getValue(id)
                assertTrue("$name: $id", "minzoom" !in layer)
                for (shade in app.calm.maps.core.driving.HotspotShade.entries - app.calm.maps.core.driving.HotspotShade.APPROVED_ONLY) {
                    assertTrue("$name: $id shades ${shade.name}", "\"${shade.name}\"" in layer.getValue("paint").toString())
                }
            }
        }
    }

    @Test
    fun `every label reads the English name first, then the local one`() {
        val english = """["coalesce",["get","name:en"],["get","name"]]"""
        for ((name, text) in styles) {
            for (layer in layers(json(text))) {
                val field = layer["layout"]?.jsonObject?.get("text-field") ?: continue
                val f = field.toString()
                // Only labels drawn from the map's own names (not pins, which carry the app's labels).
                if (!f.contains("\"name")) continue
                assertTrue("$name: ${layer["id"]}", f.contains(english))
                assertTrue("$name: ${layer["id"]} reads name only through name:en", f.replace(english, "").let { !it.contains("\"name\"") })
            }
        }
    }

    private fun strings(e: JsonElement?): List<String> = when (e) {
        is JsonPrimitive -> if (e.isString) listOf(e.content) else emptyList()
        is JsonArray -> e.flatMap(::strings)
        is JsonObject -> e.values.flatMap(::strings)
        else -> emptyList()
    }
}

private val NITRO_STYLES = listOf("nitro", "nitro-underglow", "nitro-volt")
