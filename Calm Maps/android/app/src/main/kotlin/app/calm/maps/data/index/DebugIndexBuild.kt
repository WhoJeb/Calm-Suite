package app.calm.maps.data.index

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.CityBuildJob
import app.calm.maps.data.offline.OfflineFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug builds only: builds Melbourne's places (`cities/melbourne/search.sqlite`) and the home state's addresses
 * (`addresses/VIC/gnaf.sqlite`, the same file [HomeAddresses] downloads), so search can be tried on the phone without
 * downloading Melbourne's map. Started by
 * a long press on the search list's "from map centre" note; progress comes as toasts.
 *
 * It runs in the app's process with no foreground service, so keep the app open (and the phone on Wi-Fi and power)
 * until both "done" toasts show. The real paths are the city download job (which runs [OsmSearchBuilder] as its SEARCH
 * part) and the Offline maps screen's addresses row ([HomeAddresses]).
 */
object DebugIndexBuild {
    private const val CITY_ID = "melbourne"
    private val MELBOURNE = Bbox(west = 144.40, south = -38.50, east = 145.60, north = -37.40)

    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(context: Context) {
        val app = context.applicationContext
        if (!running.compareAndSet(false, true)) {
            toast(app, "Index build already running")
            return
        }
        val files = OfflineFiles(app.noBackupFilesDir)
        val work = File(app.cacheDir, "index-build")
        scope.launch {
            try {
                step(app, "Melbourne places") {
                    val folder = File(work, CITY_ID).apply { mkdirs() }
                    var lastTenth = -1
                    val job = CityBuildJob(
                        cityId = CITY_ID, name = "Melbourne", area = MELBOURNE, folder = folder, mapFile = File(folder, OfflineFiles.MAP_FILE),
                        progress = { done, total ->
                            val tenth = (done * 10 / total.coerceAtLeast(1)).toInt()
                            if (tenth != lastTenth) {
                                lastTenth = tenth
                                toast(app, "Melbourne places: ${tenth * 10}%")
                            }
                        },
                        isStopped = { false },
                    )
                    val result = OsmSearchBuilder(AndroidSql).build(job)
                    val finished = files.cityDir(CITY_ID).apply { mkdirs() }
                    moveInto(File(folder, OfflineFiles.SEARCH_FILE), File(finished, OfflineFiles.SEARCH_FILE))
                    "${result.sizeBytes / 1_000_000} MB, OSM of ${result.version}"
                }
                // The home state's addresses, once a home state is known (nothing is assumed).
                val home = HomeAddresses.get(app)
                val state = home.stateCode
                val homeFile = home.file
                if (state != null && homeFile != null) step(app, "$state addresses") {
                    homeFile.parentFile?.mkdirs()
                    var lastTenth = -1
                    val result = GnafAddressesBuilder(AndroidSql, homeState = { state }).buildState(state, homeFile, File(work, "gnaf"), { done, total ->
                        val tenth = (done * 10 / total.coerceAtLeast(1)).toInt()
                        if (tenth != lastTenth) {
                            lastTenth = tenth
                            toast(app, "$state addresses: ${tenth * 10}%")
                        }
                    })
                    home.refreshFromDisk()
                    "${result.sizeBytes / 1_000_000} MB, G-NAF ${result.version}"
                }
            } finally {
                work.deleteRecursively()
                running.set(false)
            }
        }
    }

    private suspend fun step(app: Context, label: String, body: suspend () -> String) {
        val started = System.nanoTime()
        toast(app, "$label: starting")
        try {
            val what = body()
            val seconds = (System.nanoTime() - started) / 1_000_000_000
            toast(app, "$label: done in ${seconds / 60} min ${seconds % 60} s, $what")
        } catch (e: Exception) {
            toast(app, "$label failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Replaces [to] with [from] (a rename when both are on one disk, as the cache and app files are). */
    private fun moveInto(from: File, to: File) {
        val temp = File(to.path + ".new")
        if (!from.renameTo(temp)) from.copyTo(temp, overwrite = true).also { from.delete() }
        if (!temp.renameTo(to)) error("Can't move the index into place")
    }

    private fun toast(app: Context, text: String) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() }
    }
}
