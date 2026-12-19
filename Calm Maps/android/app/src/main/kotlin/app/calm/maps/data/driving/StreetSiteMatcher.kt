package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.SiteMatches
import app.calm.maps.core.driving.StreetLineLookup
import app.calm.maps.core.driving.UnmatchedReason
import app.calm.maps.core.driving.UnmatchedSite
import app.calm.maps.core.driving.matchStreetSites
import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.index.IndexSchema
import app.calm.maps.data.index.SqlDb
import app.calm.maps.data.index.SqlOpener
import app.calm.maps.data.index.list
import app.calm.maps.data.routing.Polyline6
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File
import java.time.Instant

/**
 * The street lines of the downloaded cities' `search.sqlite` files ([IndexSchema] `street_line`), for `:core`'s
 * matching. A file built before street lines existed has none, so its suburbs count as not downloaded until the
 * city is updated.
 */
class StreetLineFiles(files: List<File>, opener: SqlOpener) : StreetLineLookup, Closeable {
    private val dbs: List<SqlDb> = files.mapNotNull { f ->
        val db = runCatching { opener.read(f) }.getOrNull() ?: return@mapNotNull null
        val has = runCatching {
            db.list("SELECT value FROM meta WHERE key = ?", listOf(IndexSchema.STREET_LINES_META)) { it.string(0) }.isNotEmpty()
        }.getOrDefault(false)
        if (has) db else null.also { db.close() }
    }
    private val suburbs = HashMap<String, Boolean>()

    override fun hasSuburb(suburbKey: String): Boolean = suburbs.getOrPut(suburbKey) {
        dbs.any { db -> db.list("SELECT 1 FROM street_line WHERE suburb_norm = ? LIMIT 1", listOf(suburbKey)) { true }.isNotEmpty() }
    }

    override fun lines(streetKey: String, suburbKey: String): List<List<LatLng>> = dbs.flatMap { db ->
        db.list("SELECT geometry FROM street_line WHERE suburb_norm = ? AND street_norm = ?", listOf(suburbKey, streetKey)) { it.string(0).orEmpty() }
            .flatMap { geometry -> geometry.split(' ').filter { it.isNotEmpty() }.map { Polyline6.decode(it) } }
    }

    override fun close() = dbs.forEach { runCatching { it.close() } }
}

/**
 * Matches each camera list's street-and-suburb sites to the downloaded cities' roads (ADR 0008 point 3), and keeps the
 * result per list version: a list is matched again only when it is downloaded anew or the cities change (a download
 * finishes, is updated or deleted). Results are also saved under [cacheDir], so a restart doesn't match again.
 *
 * @param cityFiles the finished cities' `search.sqlite` files, listed afresh on each call.
 */
class StreetSiteMatcher(
    private val cityFiles: () -> List<File>,
    private val opener: SqlOpener,
    private val cacheDir: File?,
) {
    private class Kept(val key: String, val matches: SiteMatches)

    private val kept = HashMap<String, Kept>()
    private val json = Json { ignoreUnknownKeys = true }

    /** What a list's matches depend on: its version, and which city files there are, as they are now. */
    fun citiesStamp(): String = cityFiles().filter { it.isFile }.sortedBy { it.path }
        .joinToString(";") { "${it.path}:${it.length()}:${it.lastModified()}" }

    /** [alerts] of feed [feedId], downloaded at [fetchedAt], matched; reused when neither has changed. */
    @Synchronized
    fun match(feedId: String, fetchedAt: Instant, alerts: List<Alert>): SiteMatches {
        if (alerts.none { it.shape is AlertShape.StreetInSuburb }) return SiteMatches.NONE
        val stamp = citiesStamp()
        val key = "$feedId|${fetchedAt.toEpochMilli()}|${stamp.hashCode()}|${stamp.length}"
        kept[feedId]?.takeIf { it.key == key }?.let { return it.matches }
        val matches = readCache(feedId, key, alerts) ?: StreetLineFiles(cityFiles().filter { it.isFile }, opener).use { lookup ->
            matchStreetSites(alerts, lookup)
        }.also { writeCache(feedId, key, it) }
        kept[feedId] = Kept(key, matches)
        return matches
    }

    @Serializable
    private data class CacheFile(
        val key: String,
        val matched: List<CachedStretch> = emptyList(),
        val unmatched: Map<String, String> = emptyMap(),
    )

    @Serializable
    private data class CachedStretch(val id: String, val site: String, val line: String)

    private fun cacheFile(feedId: String) = cacheDir?.let { File(it, feedId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json") }

    private fun readCache(feedId: String, key: String, alerts: List<Alert>): SiteMatches? {
        val file = cacheFile(feedId)?.takeIf { it.isFile } ?: return null
        val cached = runCatching { json.decodeFromString<CacheFile>(file.readText()) }.getOrNull()?.takeIf { it.key == key } ?: return null
        val byId = alerts.associateBy { it.id }
        val matched = cached.matched.map { s ->
            val site = byId[s.site] ?: return null
            site.copy(id = s.id, shape = AlertShape.RoadSection(Polyline6.decode(s.line)))
        }
        val unmatched = cached.unmatched.map { (id, reason) ->
            UnmatchedSite(byId[id] ?: return null, runCatching { UnmatchedReason.valueOf(reason) }.getOrNull() ?: return null)
        }
        return SiteMatches(matched, unmatched)
    }

    private fun writeCache(feedId: String, key: String, matches: SiteMatches) {
        val file = cacheFile(feedId) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val body = CacheFile(
                key,
                matches.matched.map { a ->
                    CachedStretch(a.id, SiteMatches.siteIdOf(a.id), Polyline6.encode((a.shape as AlertShape.RoadSection).points))
                },
                matches.unmatched.associate { it.alert.id to it.reason.name },
            )
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(body))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    companion object {
        /** Each finished city's `search.sqlite` under [root] (`noBackupFilesDir`); folders being built are left out. */
        fun citySearchFiles(root: File): () -> List<File> = {
            File(root, "cities").listFiles()
                ?.filter { it.isDirectory && '.' !in it.name }
                ?.map { File(it, "search.sqlite") }
                ?.filter { it.isFile }
                .orEmpty()
        }
    }
}
