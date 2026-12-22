package app.calm.maps.data.offline

import android.util.Log
import app.calm.maps.core.offline.ProtomapsBuilds
import app.calm.maps.ui.map.MapSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset

/** The map build a download is cut from. [checked] is false when it's the pinned build because the list couldn't be read. */
data class MapBuild(val version: String, val checked: Boolean) {
    val url: String get() = MapSources.buildUrl(version)
}

/**
 * What the sources of a city download offer now (ADR 0005 amendment 2026-12-20 (2)), asked quickly so Update can
 * decide before it downloads anything. Every request names only the app.
 */
object NewestSources {
    const val USER_AGENT = "CalmMaps/0.1 (Android)"
    private const val TIMEOUT_MS = 5_000
    private const val TAG = "NewestSources"

    /** The build list's own cache time (`max-age=600`). */
    private const val KEEP_MS = 10 * 60_000L

    @Volatile private var cached: Pair<Long, MapBuild>? = null

    /**
     * The newest Protomaps build the styles can draw ([MapSources.SCHEMA_MAJOR]), from Protomaps' build list, never
     * older than the pinned build. The pinned build, unchecked, when the list can't be read in 5 seconds.
     */
    suspend fun mapBuild(): MapBuild = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - it.first < KEEP_MS }?.let { return@withContext it.second }
        val listed = runCatching { get(MapSources.BUILDS_LIST_URL) }
            .onFailure { Log.i(TAG, "No build list: ${it.message}") }
            .getOrNull()
            ?.let { ProtomapsBuilds.newest(ProtomapsBuilds.parse(it), MapSources.SCHEMA_MAJOR, floor = MapSources.BUILD_VERSION) }
        val build = listed?.let { MapBuild(it.version, checked = true) } ?: MapBuild(MapSources.BUILD_VERSION, checked = false)
        if (build.checked) cached = now to build
        build
    }

    /** Forgets the remembered build, after the job found it gone from the server. */
    fun forgetMapBuild() {
        cached = null
    }

    /** A file's date on its server (`Last-Modified`, UTC), as `2026-12-19`; null when it can't be learnt. */
    suspend fun fileDate(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "HEAD"
                c.connectTimeout = TIMEOUT_MS
                c.readTimeout = TIMEOUT_MS
                c.setRequestProperty("User-Agent", USER_AGENT)
                if (c.responseCode !in 200..299) null
                else c.lastModified.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            if (code != 200) throw java.io.IOException("Build list answered $code")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            c.disconnect()
        }
    }
}
