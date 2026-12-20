package app.calm.maps.core.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Protomaps' public list of kept builds, `builds.json` (ADR 0005 amendment 2026-12-20 (2)): free, no key. Each entry
 * has a `key` (`20261219.pmtiles`) and the basemap schema `version` (`4.15.2`). Only reading and choosing is here; the
 * app fetches it.
 */
object ProtomapsBuilds {
    /** One build: its date, `20261219`, which is also its version in a city download, and its schema, `4.15.2`. */
    data class Build(val version: String, val schema: String) {
        val schemaMajor: Int? get() = schema.substringBefore('.').toIntOrNull()
    }

    private val KEY = Regex("""(\d{8})\.pmtiles""")
    private val json = Json { ignoreUnknownKeys = true }

    /** Every well-formed entry, in the list's order. Anything that isn't the list gives none. */
    fun parse(text: String): List<Build> {
        val array = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return emptyList()
        return array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val key = runCatching { o["key"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return@mapNotNull null
            val schema = runCatching { o["version"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return@mapNotNull null
            val date = KEY.matchEntire(key)?.groupValues?.get(1) ?: return@mapNotNull null
            Build(date, schema)
        }
    }

    /**
     * The newest build on [schemaMajor] (the schema the app's map styles are made for), and never older than [floor]
     * (the pinned build, which Protomaps keeps): null only when there is neither.
     */
    fun newest(builds: List<Build>, schemaMajor: Int, floor: String? = null): Build? {
        val best = builds.filter { it.schemaMajor == schemaMajor }.maxByOrNull { it.version }
        if (floor == null) return best
        return if (best != null && best.version >= floor) best else Build(floor, best?.schema ?: "$schemaMajor")
    }
}
