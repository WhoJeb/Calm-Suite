package app.calm.maps.data.offline

import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * An update that keeps the city's map (ADR 0005 amendment 2026-12-20 (2)): Update found no newer map build, but a
 * newer source for [parts]. Written into `cities/<id>.building/` before the job is scheduled; the job then puts the
 * finished map and the unchanged parts' files into the building folder ([seed]) instead of downloading them, rebuilds
 * [parts], and swaps in as usual.
 *
 * @property mapVersion the map's build, kept as the map part's version.
 * @property parts the [CityPart] names to rebuild (SEARCH, ADDRESSES).
 */
@Serializable
data class CityRefresh(val mapVersion: String?, val parts: List<String>) {
    fun rebuilds(part: CityPart) = part.name in parts

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** What each kept part brings from the finished folder. The route files live in their route area, not here. */
        private val PART_FILES = mapOf(
            CityPart.SEARCH to listOf(OfflineFiles.SEARCH_FILE),
            CityPart.ADDRESSES to listOf(GnafAddressesBuilder.FILE_NAME),
        )

        fun read(building: File): CityRefresh? =
            runCatching { json.decodeFromString<CityRefresh>(File(building, OfflineFiles.REFRESH_FILE).readText()) }.getOrNull()

        fun write(building: File, refresh: CityRefresh) {
            building.mkdirs()
            val tmp = File(building, OfflineFiles.REFRESH_FILE + ".tmp")
            tmp.writeText(json.encodeToString(serializer(), refresh))
            if (!tmp.renameTo(File(building, OfflineFiles.REFRESH_FILE))) error("Can't save the update plan")
        }

        /**
         * Puts the finished download's map into [building] as `map.pmtiles` and the files of every part [refresh]
         * doesn't rebuild beside it. Linked where the file system allows (no extra space), else copied. False when the
         * finished map is missing, so the caller downloads it after all.
         */
        fun seed(finished: File, building: File, finishedMap: File?, refresh: CityRefresh): Boolean {
            if (finishedMap == null || !finishedMap.isFile) return false
            linkOrCopy(finishedMap, File(building, OfflineFiles.MAP_FILE))
            for ((part, names) in PART_FILES) {
                if (refresh.rebuilds(part)) continue
                for (name in names) {
                    val from = File(finished, name)
                    if (from.isFile) linkOrCopy(from, File(building, name))
                }
            }
            return true
        }

        private fun linkOrCopy(from: File, to: File) {
            to.delete()
            val linked = runCatching { Files.createLink(to.toPath(), from.toPath()) }.isSuccess
            if (linked) return
            val tmp = File(to.path + ".tmp")
            Files.copy(from.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (!tmp.renameTo(to)) error("Can't put ${to.name} in place")
        }
    }
}
