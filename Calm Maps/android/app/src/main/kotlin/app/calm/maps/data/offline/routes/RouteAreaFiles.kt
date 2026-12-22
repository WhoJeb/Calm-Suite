package app.calm.maps.data.offline.routes

import android.content.Context
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.routing.OfflineRouteArea
import app.calm.maps.data.routing.ValhallaNative
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Where route files live (ADR 0005 decision 1), beside the city downloads under `noBackupFilesDir`:
 *
 * ```
 * route-areas/<id>/            routes.tar and area.json: a finished route area
 * route-areas/<id>.building/   a build in progress (the extract, Valhalla's working folder, step markers)
 * valhalla/                    the bundled admin and time-zone tables, copied out of the APK for the builder
 * ```
 *
 * A route area holds one city download for now, so its id is the city's id. ADR 0005 decision 4's joined areas
 * (downloads that touch, built from their extracts together) are still to come; until then each download routes on
 * its own files, and a trip that crosses from one to another goes online.
 */
class RouteAreaFiles(val root: File) {
    val areas: File = File(root, "route-areas")
    val bundled: File = File(root, "valhalla")

    fun areaDir(id: String) = File(areas, id)
    fun buildingDir(id: String) = File(areas, "$id.building")
    fun routesTar(id: String) = File(areaDir(id), ROUTES_FILE)
    fun manifestFile(id: String) = File(areaDir(id), MANIFEST_FILE)

    /** Every finished route area this app version can route on (built by the same Valhalla, ADR 0005). */
    fun finished(): List<RouteAreaManifest> =
        areas.listFiles { f -> f.isDirectory && !f.name.contains('.') }.orEmpty().mapNotNull { dir ->
            val manifest = runCatching { json.decodeFromString<RouteAreaManifest>(File(dir, MANIFEST_FILE).readText()) }.getOrNull()
            manifest?.takeIf { it.valhalla == ValhallaNative.VALHALLA_VERSION && File(dir, ROUTES_FILE).isFile }
        }

    fun writeManifest(dir: File, manifest: RouteAreaManifest) {
        val tmp = File(dir, "$MANIFEST_FILE.tmp")
        tmp.writeText(json.encodeToString(RouteAreaManifest.serializer(), manifest))
        if (!tmp.renameTo(File(dir, MANIFEST_FILE))) error("Can't write the route area's manifest")
    }

    /** Puts a finished [buildingDir] in place of the old route files, keeping the old ones until the new are in. */
    fun swapIn(id: String) {
        val building = buildingDir(id)
        val finished = areaDir(id)
        val old = File(areas, "$id.old")
        old.deleteRecursively()
        if (finished.exists() && !finished.renameTo(old)) error("Can't move the old route files aside")
        if (!building.renameTo(finished)) {
            old.renameTo(finished)
            error("Can't move the new route files into place")
        }
        old.deleteRecursively()
    }

    fun delete(id: String) {
        buildingDir(id).deleteRecursively()
        areaDir(id).deleteRecursively()
        File(areas, "$id.old").deleteRecursively()
    }

    /** Bytes of everything in [dir] (a build's own files count toward what it needs, not against free space). */
    fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun freeBytes(): Long = root.usableSpace

    /**
     * The bundled admin and time-zone tables as files, copied from the APK when missing or from an older app version.
     * Returns (admins, time zones).
     */
    fun bundledTables(context: Context, appVersion: Long): Pair<File, File> {
        bundled.mkdirs()
        val stamp = File(bundled, "version")
        val admins = File(bundled, ADMINS_FILE)
        val zones = File(bundled, TIMEZONES_FILE)
        if (stamp.takeIf { it.isFile }?.readText() != appVersion.toString() || !admins.isFile || !zones.isFile) {
            for ((asset, file) in listOf("valhalla/$ADMINS_FILE" to admins, "valhalla/$TIMEZONES_FILE" to zones)) {
                val tmp = File(bundled, file.name + ".tmp")
                context.assets.open(asset).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(file)) error("Can't copy $asset")
            }
            stamp.writeText(appVersion.toString())
        }
        return admins to zones
    }

    companion object {
        const val ROUTES_FILE = "routes.tar"
        const val MANIFEST_FILE = "area.json"
        const val ADMINS_FILE = "admins.sqlite"
        const val TIMEZONES_FILE = "tz.sqlite"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    }
}

/** A route area's own manifest (ADR 0005 decision 1's `routeArea` and `builder`). */
@Serializable
data class RouteAreaManifest(
    val schema: Int = 1,
    val id: String,
    val name: String,
    /** The city downloads whose areas it covers. */
    val cities: List<String>,
    /** west, south, east, north: where every stop must be for the phone to route a trip. */
    val bbox: List<Double>,
    val builtAt: Long,
    /** The Valhalla version that built it; route files from another version are rebuilt, never loaded. */
    val valhalla: String,
    val osmUrl: String,
    /** The extract's date (YYYY-MM-DD), the route part's version. */
    val osmVersion: String?,
    val routesBytes: Long,
    val osmBytes: Long,
    val buildSeconds: Long,
) {
    fun toOfflineArea(files: RouteAreaFiles) =
        OfflineRouteArea(id, Bbox(bbox[0], bbox[1], bbox[2], bbox[3]), files.routesTar(id).absolutePath, builtAt)
}

/**
 * The finished route areas, for the router to choose from on every request: read from disk once, then again only
 * after a build or a delete ([reload]).
 */
class RouteAreas(private val files: RouteAreaFiles) {
    @Volatile private var cached: List<OfflineRouteArea>? = null

    fun list(): List<OfflineRouteArea> = cached ?: synchronized(this) {
        cached ?: runCatching { files.finished().map { it.toOfflineArea(files) } }.getOrDefault(emptyList()).also { cached = it }
    }

    fun reload() {
        cached = null
    }
}
