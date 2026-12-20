package app.calm.maps.data.offline.routes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.SystemClock
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import app.calm.maps.MainActivity
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.CityDownloadRun
import app.calm.maps.data.offline.CityDownloads
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartEntity
import app.calm.maps.data.offline.PartState
import app.calm.maps.data.routing.ValhallaConfig
import app.calm.maps.data.routing.ValhallaNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset

/**
 * Builds one city's route files on the phone (ADR 0005 decisions 2.5 and 6), on Wi-Fi and while charging:
 * 1. checks there's room (the extract's size on the server, then the extract itself; [RouteSpace]);
 * 2. downloads the city's OpenStreetMap extract (resuming with `Range` from the bytes on disk);
 * 3. runs Valhalla's tile build and the time-of-week speeds in the `:routebuild` process ([RouteBuildClient]), with
 *    a 256 MB tile cache and 4 threads ([ValhallaConfig.forBuild]) and the bundled admin and time-zone tables;
 * 4. packs the tiles into `routes.tar` ([RouteTar]), writes `area.json` and swaps the route area in.
 *
 * **Runs, not one job.** The build is automatic (it waits for Wi-Fi and charging), so it can't be a user-initiated
 * job; it's a plain WorkManager job, which Android stops after about 10 minutes (on Android 16 even with a foreground
 * service, and a job started in the background can't start one at all). So each run does what fits in
 * [RouteBuildPlan.RUN_BUDGET_MS] by the steps' estimates ([RouteBuildPlan.nativeStepsForRun]), then queues the next
 * run ([RouteFiles.continueBuild]) and ends. Every step leaves a done marker in the building folder, Valhalla keeps its
 * working files between its stages, and the download resumes byte by byte, so a run starts at the first unfinished
 * step. If Android stops a run anyway, the step it was in starts over in the next.
 *
 * Progress shows in the download notification when Android lets the run be a foreground worker ("Melbourne: building
 * routes, 3 of 9") and on the downloads screen (the city's ROUTES part). If the build process dies three times
 * running, the part is marked failed.
 */
class RouteFilesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val routeFiles = RouteFiles.get(context)
    private val files = routeFiles.files

    override suspend fun doWork(): Result {
        val cityId = inputData.getString(KEY_CITY) ?: return Result.failure()
        val name = inputData.getString(KEY_NAME) ?: return Result.failure()
        val url = inputData.getString(KEY_URL) ?: OsmSearchBuilder.bbbikeUrl(name)
        val box = inputData.getDoubleArray(KEY_BBOX)?.takeIf { it.size == 4 } ?: return Result.failure()
        val area = Bbox(box[0], box[1], box[2], box[3])
        val registry = registry(cityId)
        if (!ValhallaNative.isAvailable) {
            registry?.failed("Offline routing isn't available on this phone")
            return Result.failure()
        }
        val building = files.buildingDir(cityId).apply { mkdirs() }
        val anyConditions = inputData.getBoolean(KEY_ANY_CONDITIONS, false)
        return try {
            when (build(cityId, name, url, area, building, registry)) {
                Run.FINISHED -> Result.success()
                Run.CONTINUES -> {
                    registry?.waiting(if (anyConditions) RouteFilesPart.BUILDING_NOW else RouteFilesPart.WAITING)
                    routeFiles.continueBuild(cityId, name, area, url, anyConditions)
                    Result.success()
                }
                Run.STOPPED -> Result.retry()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotEnoughSpace) {
            registry?.failed(e.message)
            Result.failure()
        } catch (e: RouteBuildDied) {
            Log.w(TAG, "Route build for $cityId died (attempt ${runAttemptCount + 1})")
            if (runAttemptCount + 1 >= MAX_DEATHS) {
                registry?.failed("Android kept stopping the route build, probably for lack of memory")
                Result.failure()
            } else {
                registry?.waiting("Will try again")
                Result.retry()
            }
        } catch (e: IOException) {
            Log.i(TAG, "Route build for $cityId paused: ${e.message}")
            registry?.waiting("Waiting for a connection")
            Result.retry()
        } catch (e: Exception) {
            Log.w(TAG, "Route build for $cityId failed", e)
            registry?.failed(e.message ?: "The route files couldn't be built")
            Result.failure()
        }
    }

    /** How a run ended: the route files are in, the next run carries on, or Android stopped this one. */
    private enum class Run { FINISHED, CONTINUES, STOPPED }

    private suspend fun build(cityId: String, name: String, url: String, area: Bbox, building: File, registry: Registry?): Run {
        val runStarted = SystemClock.elapsedRealtime()
        val elapsed = { SystemClock.elapsedRealtime() - runStarted }
        var ranThisRun = false
        val steps = RouteBuildPlan.ALL.size
        suspend fun step(s: RouteBuildPlan.Step) {
            val n = RouteBuildPlan.number(s)
            show(name, "$n of $steps · ${s.label}", n - 1, steps)
            registry?.progress(n - 1L, steps.toLong())
        }

        // 1–2. Room for it, then the extract, until this run's time is up.
        val osm = File(building, OSM_FILE)
        val downloaded = File(building, "${RouteBuildPlan.DOWNLOAD.key}.done")
        val lastModified: Long?
        if (!downloaded.isFile) {
            step(RouteBuildPlan.DOWNLOAD)
            val head = withContext(Dispatchers.IO) { head(url) }
            lastModified = head.lastModified
            checkSpace(name, head.bytes ?: 0, building)
            val complete = withContext(Dispatchers.IO) {
                var shown = -1
                OsmSearchBuilder.downloadResuming(
                    url, osm,
                    progress = { f ->
                        // The screen follows the download by the percent (it calls back every 64 kB).
                        val percent = (f * 100).toInt()
                        if (percent != shown) {
                            shown = percent
                            registry?.progressBlocking(percent.toLong(), steps * 100L)
                        }
                    },
                    shouldStop = { isStopped || elapsed() > RouteBuildPlan.RUN_BUDGET_MS },
                )
            }
            if (!complete) return if (isStopped) Run.STOPPED else Run.CONTINUES
            downloaded.writeText(lastModified?.toString() ?: "")
            ranThisRun = true
        } else {
            lastModified = downloaded.readText().toLongOrNull()
        }
        checkSpace(name, osm.length(), building)
        if (isStopped) return Run.STOPPED

        // 3. Valhalla's stages and the speeds, in the build process: the ones that fit in this run.
        val native = RouteBuildPlan.TILE_STEPS + RouteBuildPlan.SPEEDS
        fun done() = (native + RouteBuildPlan.DOWNLOAD).map { it.key }.filter { File(building, "$it.done").isFile }.toSet()
        val thisRun = RouteBuildPlan.nativeStepsForRun(done(), osm.length(), elapsed(), ranThisRun)
        if (thisRun.isNotEmpty()) {
            val (admins, zones) = withContext(Dispatchers.IO) { files.bundledTables(applicationContext, appVersion()) }
            val template = applicationContext.assets.open(ValhallaConfig.TEMPLATE_ASSET).bufferedReader().use { it.readText() }
            val tiles = File(building, TILES_DIR).apply { mkdirs() }
            val spec = RouteBuildSpec(
                config = ValhallaConfig.forBuild(template, tiles.absolutePath, admins.absolutePath, zones.absolutePath),
                inputs = listOf(osm.absolutePath),
                profiles = RouteBuildPlan.speedProfiles(),
                workDir = building.absolutePath,
                steps = thisRun.map { it.key },
            )
            val byKey = native.associateBy { it.key }
            RouteBuildClient(applicationContext).build(spec) { key -> byKey[key]?.let { step(it) } }
            ranThisRun = true
        }
        if (isStopped) return Run.STOPPED
        if (native.any { it.key !in done() }) return Run.CONTINUES

        // 4. Pack, describe, swap in.
        val tiles = File(building, TILES_DIR)
        val tar = File(building, RouteAreaFiles.ROUTES_FILE)
        val packed = File(building, "${RouteBuildPlan.PACK.key}.done")
        if (!packed.isFile) {
            if (!RouteBuildPlan.fitsInRun(RouteBuildPlan.PACK, osm.length(), elapsed(), ranThisRun)) return Run.CONTINUES
            step(RouteBuildPlan.PACK)
            withContext(Dispatchers.IO) { RouteTar.write(RouteTar.tilesIn(tiles), tar) }
            packed.createNewFile()
        }
        val version = (lastModified ?: osm.lastModified()).let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() }
        val manifest = RouteAreaManifest(
            id = cityId, name = name, cities = listOf(cityId), bbox = listOf(area.west, area.south, area.east, area.north),
            builtAt = System.currentTimeMillis(), valhalla = ValhallaNative.VALHALLA_VERSION, osmUrl = url, osmVersion = version,
            routesBytes = tar.length(), osmBytes = osm.length(), buildSeconds = elapsed() / 1000,
        )
        withContext(Dispatchers.IO) {
            // Only the archive and its manifest are kept.
            tiles.deleteRecursively()
            osm.delete()
            building.listFiles { f -> f.name.endsWith(".done") || f.name.endsWith(".part") || f.name.endsWith(".validator") }?.forEach { it.delete() }
            files.writeManifest(building, manifest)
            routeFiles.routers.forget(cityId)
            files.swapIn(cityId)
        }
        routeFiles.onAreaChanged(cityId)
        registry?.ready(manifest.routesBytes, version)
        Log.i(TAG, "Route files for $cityId: ${manifest.routesBytes} bytes (last run ${manifest.buildSeconds} s)")
        return Run.FINISHED
    }

    private fun checkSpace(name: String, osmBytes: Long, building: File) {
        val check = RouteSpace.check(name, osmBytes, files.freeBytes(), alreadyHere = files.sizeOf(building))
        if (check is RouteSpace.Check.TooBig) throw NotEnoughSpace(check.message)
    }

    private class Head(val bytes: Long?, val lastModified: Long?)

    private fun head(url: String): Head {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.requestMethod = "HEAD"
            c.connectTimeout = 30_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", OsmSearchBuilder.USER_AGENT)
            val code = c.responseCode
            if (code !in 200..299) throw IOException("The map data server answered $code")
            Head(c.contentLengthLong.takeIf { it > 0 }, c.lastModified.takeIf { it > 0 })
        } finally {
            c.disconnect()
        }
    }

    private fun appVersion(): Long = runCatching {
        applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).longVersionCode
    }.getOrDefault(0)

    // ---------------------------------------------------------------- the city's ROUTES row

    /** The ROUTES row of a real city download; null for a city that isn't in the registry (the debug build). */
    private suspend fun registry(cityId: String): Registry? {
        val downloads = CityDownloads.get(applicationContext)
        return if (downloads.registry.city(cityId) != null) Registry(downloads, cityId) else null
    }

    private class Registry(private val downloads: CityDownloads, private val cityId: String) {
        private val dao = downloads.registry

        suspend fun progress(done: Long, total: Long) =
            dao.setProgress(cityId, CityPart.ROUTES, PartState.RUNNING, done, total, null, downloads.now())

        fun progressBlocking(done: Long, total: Long) = kotlinx.coroutines.runBlocking { progress(done, total) }

        suspend fun waiting(message: String) = update(PartState.QUEUED, message)

        suspend fun failed(message: String?) = update(PartState.FAILED, message ?: "The route files couldn't be built")

        suspend fun ready(size: Long, version: String) {
            val existing = dao.city(cityId)?.part(CityPart.ROUTES)
            dao.upsertPart(
                (existing ?: CityPartEntity(cityId, CityPart.ROUTES, PartState.READY, 0, null, 0, 0, null, 0))
                    .copy(state = PartState.READY, sizeBytes = size, version = version, doneBytes = size, totalBytes = size, error = null, updatedAt = downloads.now()),
            )
        }

        private suspend fun update(state: PartState, message: String) {
            val existing = dao.city(cityId)?.part(CityPart.ROUTES) ?: return
            dao.upsertPart(existing.copy(state = state, error = message, updatedAt = downloads.now()))
        }
    }

    // ---------------------------------------------------------------- the notification

    private var lastShown: String? = null

    private suspend fun show(name: String, text: String, done: Int, total: Int) {
        if (text == lastShown) return
        lastShown = text
        runCatching { setForeground(foregroundInfo(name, text, done, total)) }
            .onFailure { Log.i(TAG, "No foreground notification: ${it.message}") }
    }

    private fun foregroundInfo(name: String, text: String, done: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        // The same channel as the rest of the download (CityDownloadRun).
        manager.createNotificationChannel(
            NotificationChannel(CityDownloadRun.CHANNEL_ID, "City downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while a city is downloaded for offline use"
            },
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(applicationContext, CityDownloadRun.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("$name: building routes")
            .setContentText(text)
            .setProgress(total, done, false)
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        return ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private class NotEnoughSpace(message: String) : Exception(message)

    companion object {
        const val KEY_CITY = "city"
        const val KEY_NAME = "name"
        const val KEY_URL = "url"
        const val KEY_BBOX = "bbox"
        const val KEY_ANY_CONDITIONS = "anyConditions"
        const val OSM_FILE = "osm-extract.osm.pbf"
        const val TILES_DIR = "tiles"
        private const val MAX_DEATHS = 3
        private const val TAG = "RouteFiles"
    }
}
