package app.calm.maps.data.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

class ValhallaConfigTest {
    /** The bundled template itself (assets/valhalla/config.json). */
    private val template = File("src/main/assets/valhalla/config.json").readText()

    private fun mjolnir(config: String): JsonObject = Json.parseToJsonElement(config).jsonObject["mjolnir"]!!.jsonObject

    @Test
    fun `the build config points at the build's folder and the bundled tables, with a small cache and 4 threads`() {
        val config = ValhallaConfig.forBuild(template, "/data/b/tiles", "/data/v/admins.sqlite", "/data/v/tz.sqlite")
        val m = mjolnir(config)
        assertEquals("/data/b/tiles", m["tile_dir"]!!.jsonPrimitive.content)
        assertEquals("/data/v/admins.sqlite", m["admin"]!!.jsonPrimitive.content)
        assertEquals("/data/v/tz.sqlite", m["timezone"]!!.jsonPrimitive.content)
        assertEquals(256L * 1024 * 1024, m["max_cache_size"]!!.jsonPrimitive.long)
        assertEquals(4, m["concurrency"]!!.jsonPrimitive.int)
        for (gone in listOf("tile_extract", "traffic_extract", "landmarks", "transit_dir")) assertFalse(gone, m.containsKey(gone))
        // The rest of Valhalla's defaults stay (the router's limits, the other services).
        assertNotNull(Json.parseToJsonElement(config).jsonObject["service_limits"])
        assertNotNull(m["hierarchy"])
    }

    @Test
    fun `the routing config reads only the route area's tar`() {
        val m = mjolnir(ValhallaConfig.forRouting(template, "/data/r/melbourne/routes.tar"))
        assertEquals("/data/r/melbourne/routes.tar", m["tile_extract"]!!.jsonPrimitive.content)
        for (gone in listOf("tile_dir", "traffic_extract", "admin", "timezone")) assertFalse(gone, m.containsKey(gone))
    }
}
