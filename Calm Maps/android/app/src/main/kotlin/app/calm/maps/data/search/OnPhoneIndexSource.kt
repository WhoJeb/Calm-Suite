package app.calm.maps.data.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.data.index.IndexFile
import app.calm.maps.data.index.IndexSchema
import app.calm.maps.data.index.SqlOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The on-phone index layer (ADR 0006 decision 2.2): the home state's `gnaf.sqlite` and every city download's
 * `search.sqlite`, asked in turn. [files] lists them on each search, so a file built or replaced while the app runs is
 * picked up; open files are kept and reopened only when a file changes. A city file whose box is far from the search
 * point is skipped; a file from an older schema is ignored until it is rebuilt.
 */
class OnPhoneIndexSource(
    private val files: () -> List<File>,
    private val opener: SqlOpener,
) : CandidateSource {
    private class Opened(val stamp: Long, val index: IndexFile)

    private val open = HashMap<String, Opened>()

    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> = withContext(Dispatchers.IO) {
        indexes(searchPoint).flatMap { runCatching { it.find(query, searchPoint) }.getOrDefault(emptyList()) }
    }

    override suspend fun near(point: LatLng, radiusMetres: Double): List<Place> = withContext(Dispatchers.IO) {
        indexes(point).flatMap { runCatching { it.near(point, radiusMetres) }.getOrDefault(emptyList()) }
    }

    /** True when the point is inside a city download's box (the home state's addresses don't count as a city). */
    fun covers(point: LatLng): Boolean = synchronized(open) {
        current().any { box -> box.bbox?.let { inside(it, point, 0.0) } == true }
    }

    private fun indexes(point: LatLng): List<IndexFile> = synchronized(open) {
        current().filter { f -> f.bbox?.let { inside(it, point, NEAR_DEGREES) } ?: true }
    }

    private fun current(): List<IndexFile> {
        val present = files().filter { it.isFile }
        val keys = present.map { it.path }.toSet()
        open.keys.filter { it !in keys }.forEach { open.remove(it)?.index?.close() }
        return present.mapNotNull { file ->
            val stamp = file.lastModified() xor file.length()
            val known = open[file.path]
            if (known != null && known.stamp == stamp) return@mapNotNull known.index
            known?.index?.close()
            val index = runCatching { IndexFile(opener.read(file)) }.getOrNull()?.takeIf { it.schema == IndexSchema.SCHEMA }
            if (index != null) open[file.path] = Opened(stamp, index) else open.remove(file.path)
            index
        }
    }

    private fun inside(box: DoubleArray, p: LatLng, margin: Double): Boolean =
        p.lat in box[0] - margin..box[2] + margin && p.lng in box[1] - margin..box[3] + margin

    companion object {
        /** How far outside a city's box (about 50 km) its index is still asked. */
        private const val NEAR_DEGREES = 0.5

        /**
         * `addresses/<state>/gnaf.sqlite`, and each finished city download's `search.sqlite` and (in another state)
         * `gnaf.sqlite`, under [root] (ADR 0005 decision 1). Folders being built or swapped (`<id>.building`,
         * `<id>.old`) are left out.
         */
        fun filesUnder(root: File): () -> List<File> = {
            val states = File(root, "addresses").listFiles()?.map { File(it, "gnaf.sqlite") }.orEmpty()
            val cities = File(root, "cities").listFiles()
                ?.filter { it.isDirectory && '.' !in it.name }
                ?.flatMap { listOf(File(it, "search.sqlite"), File(it, "gnaf.sqlite")) }
                .orEmpty()
            (states + cities).filter { it.isFile }.sortedBy { it.path }
        }
    }
}
