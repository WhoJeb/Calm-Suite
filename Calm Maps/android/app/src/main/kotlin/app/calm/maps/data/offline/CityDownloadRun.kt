package app.calm.maps.data.offline

import android.content.Context
import android.util.Log
import app.calm.maps.core.offline.ExtractPlan
import app.calm.maps.core.offline.ExtractRun
import app.calm.maps.core.offline.FileRangeSource
import app.calm.maps.core.offline.HttpRangeSource
import app.calm.maps.core.offline.PmtilesReader
import app.calm.maps.core.offline.SourceChanged
import app.calm.maps.core.offline.SourceGone
import app.calm.maps.data.driving.DrivingData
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
 * Downloads one city (ADR 0005 decision 2): the map first, cut from the newest Protomaps build by range requests
 * ([ExtractRun], resumable; the build is saved with the plan, [OfflineFiles.SOURCE_FILE]), then every registered [CityPartBuilder] (search, addresses, routes), then the driving data
 * of the states it touches ([fetchDrivingData], ADR 0008), then a manifest, then one rename puts the new folder in place. Run by [DownloadJobService], as a user-initiated data transfer job when
 * the user started it (no 10-minute limit), or as a plain job that Android stops after about 10 minutes and runs
 * again ([DownloadPlans]).
 *
 * Stopped (Wi-Fi lost, the job's time up, phone restarted, app killed, the user switched mobile data on or off), it runs
 * again and carries on from what's on disk in `cities/<id>.building/`: the map from its last saved request; a part
 * from its own checkpoints (the raw extract and G-NAF's entries resume byte by byte, G-NAF's staging file by file).
 * Done markers in the building folder say which steps are finished.
 *
 * An update that found no newer map ([CityRefresh] in the building folder) doesn't download the map: the finished one
 * and the unchanged parts are put in the building folder, and only the parts with a newer source are built.
 */
class CityDownloadRun(context: Context, private val host: TransferHost) {
    private val app = context.applicationContext
    private val downloads = CityDownloads.get(context)
    private val dao = downloads.registry
    private val files = downloads.files
    private val isStopped: Boolean get() = host.isStopped

    suspend fun run(id: String, requestedAt: Long): TransferHost.Result {
        val city = dao.city(id) ?: return TransferHost.Result.DONE // deleted meanwhile
        val building = files.buildingDir(id)
        // Already finished (the app was killed between the swap and the job hearing about it).
        if (city.city.updatedAt >= requestedAt && !building.exists() && files.mapFile(id) != null) return TransferHost.Result.DONE

        val name = city.city.name
        showProgress(name, "Getting ready", 0, 0)
        building.mkdirs()
        val mapFile = File(building, OfflineFiles.MAP_FILE)
        return try {
            var refresh = CityRefresh.read(building)
            if (!File(building, MAP_DONE).exists()) {
                if (refresh != null && !seedRefresh(city, building, refresh)) {
                    // The finished map has gone: download it after all.
                    File(building, OfflineFiles.REFRESH_FILE).delete()
                    refresh = null
                }
                if (refresh == null && !downloadMap(city, building, mapFile)) return TransferHost.Result.RETRY
                File(building, MAP_DONE).createNewFile()
            }
            val built = buildParts(city, building, mapFile, refresh) ?: return TransferHost.Result.RETRY
            if (!File(building, DRIVING_DONE).exists()) {
                fetchDrivingData(city)
                if (isStopped) return TransferHost.Result.RETRY
                File(building, DRIVING_DONE).createNewFile()
            }
            val mapVersion = File(building, OfflineFiles.SOURCE_FILE).takeIf { it.isFile }?.readText()?.trim()?.ifEmpty { null }
                ?: MapSources.BUILD_VERSION
            // A rerun after a kill may find the map already renamed.
            val named = files.versionedMapIn(building)
            if (named == null) {
                val version = writeManifest(city, building, mapFile.length(), mapVersion, built)
                if (!mapFile.renameTo(File(building, files.versionedMapName(version)))) throw IOException("Can't name the map file")
            }
            files.swapIn(id)
            withContext(Dispatchers.IO) {
                // An update's own notes are done with once it's in.
                File(files.cityDir(id), OfflineFiles.REFRESH_FILE).delete()
                files.cityDir(id).listFiles { f -> f.name.endsWith(KEPT) }?.forEach { it.delete() }
            }

            val now = downloads.now()
            val size = files.mapFile(id)?.length() ?: error("The map file is missing after the swap")
            dao.upsertPart(CityPartEntity(id, CityPart.MAP, PartState.READY, size, mapVersion, size, size, null, now))
            for ((part, outcome) in built) {
                // A deferred part's row belongs to its own job from here (buildParts left it QUEUED); a kept one is as it was.
                if (outcome.state == PartState.QUEUED || outcome.kept) continue
                dao.upsertPart(
                    CityPartEntity(id, part, outcome.state, outcome.result?.sizeBytes ?: 0, outcome.result?.version, 0, 0, outcome.error, now),
                )
            }
            dao.setUpdatedAt(id, now)
            downloads.endMobileDataFor(id)
            TransferHost.Result.DONE
        } catch (e: CancellationException) {
            // Stopped: the job runs again and carries on. Not a failure, so the row stays as it was.
            if (isStopped) TransferHost.Result.RETRY else throw e
        } catch (e: SourceChanged) {
            // The build was replaced mid-download: start the map again against the new one.
            startMapAgain(building, mapFile)
            TransferHost.Result.RETRY
        } catch (e: SourceGone) {
            // A daily build is deleted after about a week: start the map again against one that's there.
            Log.i(TAG, "Download of $id: ${e.message}; planning again")
            NewestSources.forgetMapBuild()
            startMapAgain(building, mapFile)
            TransferHost.Result.RETRY
        } catch (e: IOException) {
            Log.i(TAG, "Download of $id paused: ${e.message}")
            mapState(id, PartState.QUEUED, error = "Waiting for a connection")
            TransferHost.Result.RETRY
        } catch (e: NotEnoughSpace) {
            mapState(id, PartState.FAILED, error = e.message)
            TransferHost.Result.FAILED
        } catch (e: Exception) {
            Log.w(TAG, "Download of $id failed", e)
            mapState(id, PartState.FAILED, error = e.message ?: "Something went wrong")
            TransferHost.Result.FAILED
        }
    }

    private fun startMapAgain(building: File, mapFile: File) {
        File(building, OfflineFiles.PLAN_FILE).delete()
        File(building, OfflineFiles.PROGRESS_FILE).delete()
        File(building, OfflineFiles.SOURCE_FILE).delete()
        mapFile.delete()
    }

    /**
     * An update that keeps the map ([CityRefresh]): the finished map and the parts not being rebuilt go into the
     * building folder, each kept part with a marker so [buildParts] leaves it (and its row) as it was. False when the
     * finished map is missing.
     */
    private suspend fun seedRefresh(city: CityWithParts, building: File, refresh: CityRefresh): Boolean {
        val id = city.city.id
        val seeded = withContext(Dispatchers.IO) {
            val map = files.mapFile(id)
            if (!CityRefresh.seed(files.cityDir(id), building, map, refresh)) return@withContext false
            File(building, OfflineFiles.SOURCE_FILE).writeText(refresh.mapVersion ?: MapSources.BUILD_VERSION)
            for (part in CityPartBuilders.PARTS) {
                if (refresh.rebuilds(part)) continue
                val row = city.part(part)
                File(building, "${part.name.lowercase()}$KEPT").writeText(
                    Json.encodeToString(SavedResult.serializer(), SavedResult(row?.sizeBytes ?: 0, row?.version)),
                )
            }
            true
        }
        if (seeded) {
            // The map is in: the row moves on to the parts ("Building search").
            val size = File(building, OfflineFiles.MAP_FILE).length()
            mapState(id, PartState.RUNNING, size, size)
        }
        return seeded
    }

    /** Cuts `map.pmtiles` into the building folder from the newest build. False when stopped before it finished. */
    private suspend fun downloadMap(city: CityWithParts, building: File, out: File): Boolean = coroutineScope {
        val id = city.city.id
        val planFile = File(building, OfflineFiles.PLAN_FILE)
        val sourceFile = File(building, OfflineFiles.SOURCE_FILE)
        // The build is chosen once, when the map is planned, and saved first, so a resumed job reads the same one.
        val buildUrl = if (planFile.isFile) {
            MapSources.buildUrl(withContext(Dispatchers.IO) { sourceFile.takeIf { it.isFile }?.readText()?.trim() }?.ifEmpty { null } ?: MapSources.BUILD_VERSION)
        } else {
            val build = NewestSources.mapBuild()
            withContext(Dispatchers.IO) { sourceFile.writeText(build.version) }
            build.url
        }
        val plan = withContext(Dispatchers.IO) {
            if (planFile.isFile) planFile.inputStream().use(ExtractPlan::readFrom)
            else downloads.planFor(city.city.area, city.city.maxZoom, buildUrl).also { p ->
                val tmp = File(building, OfflineFiles.PLAN_FILE + ".tmp")
                tmp.outputStream().use(p::writeTo)
                if (!tmp.renameTo(planFile)) throw IOException("Can't save the download plan")
            }
        }
        val have = if (out.isFile) out.length() else 0L
        val need = plan.totalBytes - have
        host.expectBytes(need)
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
                }
                delay(1_000)
            }
        }
        try {
            val finished = withContext(Dispatchers.IO) {
                ExtractRun(plan, out, File(building, OfflineFiles.PROGRESS_FILE))
                    .run(HttpRangeSource(buildUrl), isStopped = { isStopped }) { done, total -> progress.value = done to total }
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

    /**
     * The driving data for every state the city's area touches (ADR 0008 amendment 2026-12-20): each camera list, and
     * the camera usage files where the state has them, as part of the download, under the download's own network rule.
     * Lists fetched within the day are skipped. A failure never fails the download: it is logged, and the last good
     * copies stay (the Driving data screen shows them as out of date).
     */
    private suspend fun fetchDrivingData(city: CityWithParts) {
        val driving = DrivingData.get(app)
        // A new download turns its states on (CityDownloads.add); make sure that has happened before reading them.
        runCatching { downloads.followCameraStates(driving) }
        val states = DownloadCameras.toFetch(city.city.area, driving.settings.enabledStates.value)
        if (states.isEmpty()) return
        showProgress(city.city.name, "Cameras · " + states.joinToString(", ") { it.code }, 0, 0)
        try {
            driving.cameras.refreshForDownload(states)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Driving data for ${city.city.id} didn't finish", e)
        }
    }

    /** A part's end state. [kept]: an update that left it as it was ([CityRefresh]); its row isn't touched. */
    private class Outcome(val state: PartState, val result: PartResult?, val error: String?, val kept: Boolean = false)

    /**
     * Runs each available part builder, except the parts [refresh] keeps. Null when stopped part-way (the job runs
     * again later).
     */
    private suspend fun buildParts(city: CityWithParts, building: File, mapFile: File, refresh: CityRefresh?): Map<CityPart, Outcome>? {
        val id = city.city.id
        val out = LinkedHashMap<CityPart, Outcome>()
        for (builder in CityPartBuilders.all()) {
            val part = builder.part
            val kept = File(building, "${part.name.lowercase()}$KEPT")
            if (refresh != null && kept.isFile) {
                val saved = runCatching { Json.decodeFromString<SavedResult>(kept.readText()) }.getOrNull()
                val row = city.part(part)
                out[part] = Outcome(row?.state ?: PartState.NOT_STARTED, saved?.takeIf { row?.state == PartState.READY }?.let { PartResult(it.sizeBytes, it.version) }, null, kept = true)
                continue
            }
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
    private fun writeManifest(city: CityWithParts, building: File, mapBytes: Long, mapVersion: String, built: Map<CityPart, Outcome>): Int {
        val previous = runCatching {
            json.decodeFromString<Manifest>(File(files.cityDir(city.city.id), OfflineFiles.MANIFEST_FILE).readText()).version
        }.getOrDefault(0)
        val c = city.city
        val sizes = mapOf("map" to mapBytes) + built.mapNotNull { (part, o) -> o.result?.let { part.name.lowercase() to it.sizeBytes } }
        val sources = mapOf("protomaps" to mapVersion) +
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

    private fun showProgress(name: String, text: String, done: Long, total: Long) =
        host.progress("Downloading $name", text, done, total)

    private class NotEnoughSpace(message: String) : Exception(message)

    companion object {
        /** The download notification's channel, shared with the route files job (data/offline/routes). */
        internal const val CHANNEL_ID = "city-downloads"
        private const val MAP_DONE = "map.done"
        private const val DRIVING_DONE = "driving.done"

        /** Beside a part an update kept ([CityRefresh]): its size and version, for the manifest. */
        private const val KEPT = ".kept"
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
