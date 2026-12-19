package app.calm.maps.data.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.calm.maps.MainActivity
import app.calm.maps.core.offline.ExtractPlan
import app.calm.maps.core.offline.ExtractRun
import app.calm.maps.core.offline.FileRangeSource
import app.calm.maps.core.offline.HttpRangeSource
import app.calm.maps.core.offline.PmtilesReader
import app.calm.maps.core.offline.SourceChanged
import app.calm.maps.ui.map.MapSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * Downloads one city (ADR 0005 decision 2): the map first, cut from the Protomaps build by range requests
 * ([ExtractRun], resumable), then every registered [CityPartBuilder] (search, addresses, routes), then a manifest,
 * then one rename puts the new folder in place. Runs as a foreground `dataSync` job with a progress notification.
 *
 * Interrupted (Wi-Fi lost, phone restarted, app killed, the user switched mobile data on or off), it runs again and
 * carries on: the map from its last saved request, a part from its own start. Done markers in the building folder
 * say which steps are finished.
 */
class CityDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val downloads = CityDownloads.get(context)
    private val dao = downloads.registry
    private val files = downloads.files

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_CITY) ?: return Result.failure()
        val requestedAt = inputData.getLong(KEY_REQUESTED_AT, 0)
        val city = dao.city(id) ?: return Result.success() // deleted meanwhile
        val building = files.buildingDir(id)
        // Already finished (the app was killed between the swap and WorkManager hearing about it).
        if (city.city.updatedAt >= requestedAt && !building.exists() && files.mapFile(id) != null) return Result.success()

        val name = city.city.name
        showProgress(name, "Getting ready", 0, 0)
        building.mkdirs()
        val mapFile = File(building, OfflineFiles.MAP_FILE)
        return try {
            if (!File(building, MAP_DONE).exists()) {
                if (!downloadMap(city, building, mapFile)) return Result.retry()
                File(building, MAP_DONE).createNewFile()
            }
            val built = buildParts(city, building, mapFile) ?: return Result.retry()
            // A rerun after a kill may find the map already renamed.
            val named = files.versionedMapIn(building)
            if (named == null) {
                val version = writeManifest(city, building, mapFile.length(), built)
                if (!mapFile.renameTo(File(building, files.versionedMapName(version)))) throw IOException("Can't name the map file")
            }
            files.swapIn(id)

            val now = downloads.now()
            val size = files.mapFile(id)?.length() ?: error("The map file is missing after the swap")
            dao.upsertPart(CityPartEntity(id, CityPart.MAP, PartState.READY, size, MapSources.BUILD_VERSION, size, size, null, now))
            for ((part, outcome) in built) {
                // A deferred part's row belongs to its own job from here (buildParts left it QUEUED).
                if (outcome.state == PartState.QUEUED) continue
                dao.upsertPart(
                    CityPartEntity(id, part, outcome.state, outcome.result?.sizeBytes ?: 0, outcome.result?.version, 0, 0, outcome.error, now),
                )
            }
            dao.setUpdatedAt(id, now)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceChanged) {
            // The build was replaced mid-download: start the map again against the new one.
            File(building, OfflineFiles.PLAN_FILE).delete()
            File(building, OfflineFiles.PROGRESS_FILE).delete()
            mapFile.delete()
            Result.retry()
        } catch (e: IOException) {
            Log.i(TAG, "Download of $id paused: ${e.message}")
            mapState(id, PartState.QUEUED, error = "Waiting for a connection")
            Result.retry()
        } catch (e: NotEnoughSpace) {
            mapState(id, PartState.FAILED, error = e.message)
            Result.failure()
        } catch (e: Exception) {
            Log.w(TAG, "Download of $id failed", e)
            mapState(id, PartState.FAILED, error = e.message ?: "Something went wrong")
            Result.failure()
        }
    }

    /** Cuts `map.pmtiles` into the building folder. False when stopped before it finished. */
    private suspend fun downloadMap(city: CityWithParts, building: File, out: File): Boolean = coroutineScope {
        val id = city.city.id
        val planFile = File(building, OfflineFiles.PLAN_FILE)
        val plan = withContext(Dispatchers.IO) {
            if (planFile.isFile) planFile.inputStream().use(ExtractPlan::readFrom)
            else downloads.planFor(city.city.area, city.city.maxZoom).also { p ->
                val tmp = File(building, OfflineFiles.PLAN_FILE + ".tmp")
                tmp.outputStream().use(p::writeTo)
                if (!tmp.renameTo(planFile)) throw IOException("Can't save the download plan")
            }
        }
        val have = if (out.isFile) out.length() else 0L
        val need = plan.totalBytes - have
        if (files.freeBytes() - need < DownloadEstimate.SPACE_MARGIN) {
            throw NotEnoughSpace("Needs ${megabytes(need)} MB free; the phone has ${megabytes(files.freeBytes())} MB")
        }

        // The extract calls back from its own thread; the database and notification follow once a second.
        val progress = MutableStateFlow(have to plan.totalBytes)
        val reporter = launch {
            var shown: Pair<Long, Long>? = null
            while (true) {
                val p = progress.value
                if (p != shown) {
                    shown = p
                    mapState(id, PartState.RUNNING, p.first, p.second)
                    showProgress(city.city.name, "Map · ${megabytes(p.first)} of ${megabytes(p.second)} MB", p.first, p.second)
                    setProgress(workDataOf(KEY_DONE to p.first, KEY_TOTAL to p.second))
                }
                delay(1_000)
            }
        }
        try {
            val finished = withContext(Dispatchers.IO) {
                ExtractRun(plan, out, File(building, OfflineFiles.PROGRESS_FILE))
                    .run(HttpRangeSource(MapSources.BUILD_URL), isStopped = { isStopped }) { done, total -> progress.value = done to total }
            }
            if (finished) {
                // Open what was written, as MapLibre will (ADR 0005 decision 2.6: check before swapping in).
                withContext(Dispatchers.IO) {
                    val header = PmtilesReader(FileRangeSource(out)).header
                    check(header.maxZoom <= city.city.maxZoom && header.addressedTiles == plan.addressedTiles) {
                        "The map file doesn't match its plan"
                    }
                }
                mapState(id, PartState.RUNNING, plan.totalBytes, plan.totalBytes)
            }
            finished
        } finally {
            reporter.cancel()
        }
    }

    private class Outcome(val state: PartState, val result: PartResult?, val error: String?)

    /** Runs each available part builder. Null when stopped part-way (the job runs again later). */
    private suspend fun buildParts(city: CityWithParts, building: File, mapFile: File): Map<CityPart, Outcome>? {
        val id = city.city.id
        val out = LinkedHashMap<CityPart, Outcome>()
        for (builder in CityPartBuilders.all()) {
            val part = builder.part
            if (!builder.isAvailable) {
                out[part] = Outcome(PartState.NOT_STARTED, null, null)
                continue
            }
            val marker = File(building, "${part.name.lowercase()}.done")
            if (marker.isFile) {
                val saved = runCatching { Json.decodeFromString<SavedResult>(marker.readText()) }.getOrNull()
                if (saved != null) {
                    out[part] = Outcome(PartState.READY, PartResult(saved.sizeBytes, saved.version), null)
                    continue
                }
            }
            val existing = city.part(part)
            dao.upsertPart(
                (existing ?: CityPartEntity(id, part, PartState.RUNNING, 0, null, 0, 0, null, 0))
                    .copy(state = PartState.RUNNING, doneBytes = 0, totalBytes = 0, error = null, updatedAt = downloads.now()),
            )
            val job = CityBuildJob(
                cityId = id, name = city.city.name, area = city.city.area, folder = building, mapFile = mapFile,
                progress = { done, total ->
                    dao.setProgress(id, part, PartState.RUNNING, done, total, null, downloads.now())
                    showProgress(city.city.name, "${partLabel(part)}…", done, total)
                },
                isStopped = { isStopped },
            )
            try {
                val result = builder.build(job)
                if (isStopped) return null
                marker.writeText(Json.encodeToString(SavedResult.serializer(), SavedResult(result.sizeBytes, result.version)))
                out[part] = Outcome(PartState.READY, result, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e
            } catch (e: PartDeferred) {
                // Built by its own job (route files: charging and Wi-Fi), which updates the part from here on; it
                // keeps the size of what it last finished.
                dao.city(id)?.part(part)?.let { row ->
                    if (row.state == PartState.RUNNING && row.totalBytes == 0L) {
                        dao.upsertPart(row.copy(state = PartState.QUEUED, error = e.message, updatedAt = downloads.now()))
                    }
                }
                out[part] = Outcome(PartState.QUEUED, null, e.message)
            } catch (e: Exception) {
                Log.w(TAG, "${part.name} for $id failed", e)
                out[part] = Outcome(PartState.FAILED, null, e.message ?: "Couldn't be built")
            }
        }
        return out
    }

    @Serializable
    private data class SavedResult(val sizeBytes: Long, val version: String?)

    /** ADR 0005 decision 1's manifest, written into the folder before it's swapped in. */
    @Serializable
    private data class Manifest(
        val schema: Int,
        val id: String,
        val name: String,
        val kind: String,
        val bbox: List<Double>,
        val version: Int,
        val builtAt: String,
        val sources: Map<String, String>,
        val sizes: Map<String, Long>,
    )

    /** Writes the manifest and returns its version. */
    private fun writeManifest(city: CityWithParts, building: File, mapBytes: Long, built: Map<CityPart, Outcome>): Int {
        val previous = runCatching {
            json.decodeFromString<Manifest>(File(files.cityDir(city.city.id), OfflineFiles.MANIFEST_FILE).readText()).version
        }.getOrDefault(0)
        val c = city.city
        val sizes = mapOf("map" to mapBytes) + built.mapNotNull { (part, o) -> o.result?.let { part.name.lowercase() to it.sizeBytes } }
        val sources = mapOf("protomaps" to MapSources.BUILD_VERSION) +
            built.mapNotNull { (part, o) -> o.result?.version?.let { part.name.lowercase() to it } }
        val manifest = Manifest(
            schema = 1, id = c.id, name = c.name, kind = c.kind, bbox = listOf(c.west, c.south, c.east, c.north),
            version = previous + 1, builtAt = Instant.ofEpochMilli(downloads.now()).toString(), sources = sources, sizes = sizes,
        )
        File(building, OfflineFiles.MANIFEST_FILE).writeText(json.encodeToString(Manifest.serializer(), manifest))
        return manifest.version
    }

    private suspend fun mapState(id: String, state: PartState, done: Long = 0, total: Long = 0, error: String? = null) {
        val map = dao.city(id)?.part(CityPart.MAP) ?: return
        dao.setProgress(id, CityPart.MAP, state, if (total > 0) done else map.doneBytes, if (total > 0) total else map.totalBytes, error, downloads.now())
    }

    private suspend fun showProgress(name: String, text: String, done: Long, total: Long) {
        runCatching { setForeground(foregroundInfo(name, text, done, total)) }
            .onFailure { Log.i(TAG, "No foreground notification: ${it.message}") }
    }

    private fun foregroundInfo(name: String, text: String, done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "City downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while a city is downloaded for offline use"
            },
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $name")
            .setContentText(text)
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        return ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private class NotEnoughSpace(message: String) : Exception(message)

    companion object {
        const val KEY_CITY = "city"
        const val KEY_REQUESTED_AT = "requestedAt"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        /** The download notification's channel, shared with the route files job (data/offline/routes). */
        internal const val CHANNEL_ID = "city-downloads"
        private const val MAP_DONE = "map.done"
        private const val TAG = "CityDownload"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

        private fun megabytes(bytes: Long) = (bytes + 500_000) / 1_000_000

        fun partLabel(part: CityPart) = when (part) {
            CityPart.MAP -> "Map"
            CityPart.SEARCH -> "Search index"
            CityPart.ADDRESSES -> "Addresses"
            CityPart.ROUTES -> "Route files"
        }
    }
}
