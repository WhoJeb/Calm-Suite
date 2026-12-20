package app.calm.maps.data.offline

import java.io.File

/**
 * Where city downloads live on the phone (ADR 0005 decision 1): under `noBackupFilesDir`, so gigabytes of maps never
 * go to Google Drive backups.
 *
 * ```
 * cities/<id>/            the finished download: map.v<N>.pmtiles, manifest.json, and the other parts' files
 * cities/<id>.building/   a download or update in progress; renamed over cities/<id>/ when every part is done
 * ```
 *
 * One change from ADR 0005's layout: the finished map is `map.v<N>.pmtiles` (N is the manifest's version), not
 * `map.pmtiles`. MapLibre Native keeps a PMTiles file's header and directories in memory by URL, so an updated file
 * at the same path would be read with the old directories; a new name per update gives it a new URL.
 */
class OfflineFiles(val root: File) {
    val cities: File = File(root, "cities")

    fun cityDir(id: String) = File(cities, id)
    fun buildingDir(id: String) = File(cities, "$id.building")

    /** The finished download's map file (the newest version in its folder), or null before the first one is in. */
    fun mapFile(id: String): File? = versionedMapIn(cityDir(id))

    /** The newest `map.v<N>.pmtiles` in [dir], if any. */
    fun versionedMapIn(dir: File): File? = dir.listFiles { f -> f.isFile && MAP_NAME.matches(f.name) }
        ?.maxByOrNull { MAP_NAME.matchEntire(it.name)!!.groupValues[1].toInt() }

    /** What the building folder's `map.pmtiles` is renamed to before the swap, for manifest version [version]. */
    fun versionedMapName(version: Int) = "map.v$version.pmtiles"

    /** Bytes free where downloads are written. */
    fun freeBytes(): Long = root.usableSpace

    /** Puts a finished [buildingDir] in place of the old download, keeping the old one until the new one is in. */
    fun swapIn(id: String) {
        val building = buildingDir(id)
        val finished = cityDir(id)
        val old = File(cities, "$id.old")
        old.deleteRecursively()
        if (finished.exists() && !finished.renameTo(old)) error("Can't move the old download aside")
        if (!building.renameTo(finished)) {
            old.renameTo(finished)
            error("Can't move the new download into place")
        }
        old.deleteRecursively()
    }

    /** Removes everything of a download, finished or in progress. */
    fun delete(id: String) {
        buildingDir(id).deleteRecursively()
        cityDir(id).deleteRecursively()
        File(cities, "$id.old").deleteRecursively()
    }

    companion object {
        /** The map file while it's being downloaded, in the building folder. */
        const val MAP_FILE = "map.pmtiles"
        private val MAP_NAME = Regex("""map\.v(\d+)\.pmtiles""")
        const val MANIFEST_FILE = "manifest.json"

        /** The search index's file name (ADR 0005 decision 1), for the search index builder. */
        const val SEARCH_FILE = "search.sqlite"

        // The map part's working files, inside the building folder.
        const val PLAN_FILE = "map.plan"
        const val PROGRESS_FILE = "map.progress"

        /** The Protomaps build the map is cut from (`20261219`), saved with the plan so a resumed job reads the same one. */
        const val SOURCE_FILE = "map.source"

        /** Present when an update keeps the map and rebuilds only some parts ([CityRefresh]). */
        const val REFRESH_FILE = "refresh.json"
    }
}
