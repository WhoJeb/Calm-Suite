package app.calm.maps.data.offline

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import app.calm.maps.CalmMapsApplication
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.offline.ExtractPlan
import app.calm.maps.core.offline.HttpRangeSource
import app.calm.maps.core.offline.OfflineMap
import app.calm.maps.core.offline.PmtilesExtract
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.offline.routes.RouteFiles
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.settings.HomeStates
import app.calm.maps.ui.map.MapSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.util.Locale
import java.util.UUID

/** What a download would take, worked out from the map build's directories before anything is fetched. */
data class DownloadEstimate(val area: Bbox, val mapBytes: Long, val tiles: Long, val freeBytes: Long) {
    /** Room for the map plus a margin, so the phone isn't filled to the brim. */
    val fits: Boolean get() = freeBytes - mapBytes > SPACE_MARGIN

    companion object {
        const val SPACE_MARGIN = 200L * 1024 * 1024
    }
}

/**
 * City downloads (GLOSSARY "City download", ADR 0005): the registry in Room, the files on disk ([OfflineFiles]) and
 * the job that downloads one ([CityDownloadRun] in [DownloadJobService], a user-initiated data transfer job scheduled
 * from the tap: [DownloadJobs], [DownloadPlans]). Screens and the map reach it through [get].
 *
 * Downloads run on Wi-Fi only unless the user allows mobile data ([setMobileDataAllowed]). ADR 0005 also asks for
 * charging; that is for the route files, which build in a WorkManager job of their own, so the map, search and
 * addresses don't wait for it.
 */
class CityDownloads private constructor(context: Context) {
    private val app = context.applicationContext
    private val dao: CityDownloadsDao = (app as CalmMapsApplication).container.database.cityDownloads()
    private val clock: Clock = Clock.systemDefaultZone()
    private val prefs = app.getSharedPreferences("calm_maps_downloads", Context.MODE_PRIVATE)
    val files = OfflineFiles(app.noBackupFilesDir)

    /** Every download with its parts, oldest first. */
    val cities: Flow<List<CityWithParts>> = dao.observeCities()

    /** The finished map files, for the map to draw from (ADR 0005 decision 4). */
    val readyMaps: Flow<List<OfflineMap>> = cities.map { list ->
        list.mapNotNull { c ->
            val map = c.part(CityPart.MAP)
            val file = files.mapFile(c.city.id)
            if ((map?.sizeBytes ?: 0) > 0 && file != null) OfflineMap(c.city.id, c.city.area, file.absolutePath, c.city.updatedAt) else null
        }
    }.flowOn(Dispatchers.IO) // it lists folders

    private val cameraLock = Mutex()
    private val jobLock = Mutex()
    private val jobs = DownloadJobs(app)

    private val mobileData = MutableStateFlow(prefs.getBoolean(KEY_MOBILE_DATA, false))

    /** Whether downloads may use mobile data; off by default (Wi-Fi only). */
    val mobileDataAllowed: StateFlow<Boolean> = mobileData.asStateFlow()

    /** The last few plans, so a download started from an estimate doesn't read the build's directories twice. */
    private val plans = object : LinkedHashMap<String, ExtractPlan>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ExtractPlan>?) = size > 3
    }

    /** Plans the map for [area] (directories only, about 1 MB read) and says how big it will be. Needs a connection. */
    suspend fun estimate(area: Bbox, maxZoom: Int = MAX_ZOOM): DownloadEstimate = withContext(Dispatchers.IO) {
        val plan = planFor(area, maxZoom)
        DownloadEstimate(area, plan.totalBytes, plan.addressedTiles, files.freeBytes())
    }

    /** A saved plan for this area if one was just made, else a new one. Blocking: call off the main thread. */
    internal fun planFor(area: Bbox, maxZoom: Int): ExtractPlan {
        val key = planKey(area, maxZoom)
        synchronized(plans) { plans[key] }?.let { return it }
        val plan = PmtilesExtract.plan(HttpRangeSource(MapSources.BUILD_URL), area, maxZoom)
        synchronized(plans) { plans[key] = plan }
        return plan
    }

    /** The download that already holds all of [area], if any: no need to download it again (ADR 0005 decision 4). */
    suspend fun coveredBy(area: Bbox): CityWithParts? =
        dao.allCities().firstOrNull { it.part(CityPart.MAP)?.state == PartState.READY && area in it.city.area }

    /** Registers a new download and starts it. Returns its id. */
    suspend fun add(name: String, area: Bbox, kind: String = KIND_LISTED, maxZoom: Int = MAX_ZOOM): String {
        val id = newId(name)
        val now = clock.millis()
        dao.insertCity(CityDownloadEntity(id, name, kind, area.west, area.south, area.east, area.north, maxZoom, now, 0))
        dao.upsertPart(CityPartEntity(id, CityPart.MAP, PartState.QUEUED, 0, null, 0, 0, null, now))
        for (part in CityPartBuilders.PARTS) dao.upsertPart(CityPartEntity(id, part, PartState.NOT_STARTED, 0, null, 0, 0, null, now))
        enqueue(id)
        runCatching { followCameraStates() }
        return id
    }

    /** Downloads a fresh copy; the current one keeps working until the new one is in place. */
    suspend fun update(id: String) {
        val city = dao.city(id) ?: return
        val map = city.part(CityPart.MAP) ?: return
        dao.upsertPart(map.copy(state = PartState.QUEUED, doneBytes = 0, totalBytes = 0, error = null, updatedAt = clock.millis()))
        // A job already waiting or running for it carries on; one that went (stopped, failed) is scheduled again, and a
        // plain one becomes user-initiated now that the user asked.
        if (jobs.pendingCity(id) != JobReconcile.Pending.USER_INITIATED) enqueue(id)
    }

    /** Stops any download in progress and removes the city's files and rows. */
    suspend fun delete(id: String) {
        jobs.cancelCity(id)
        withContext(Dispatchers.IO) { files.delete(id) }
        RouteFiles.get(app).onCityDeleted(id)
        dao.deleteCity(id)
        runCatching { followCameraStates() }
    }

    /**
     * Camera lists follow the downloads ([DownloadCameras]): a new download turns on the states it touches, and the
     * last download in a state going turns that state off, if a download turned it on and Home isn't there.
     */
    suspend fun followCameraStates(driving: DrivingData = DrivingData.get(app)) = cameraLock.withLock {
        val cities = dao.allCities().associate { it.city.id to it.city.area }
        val homePlace = SavedPlacesRepository.get().home.first()?.point?.let { AreaStates.stateAt(it.lat, it.lng) }
        val keep = setOfNotNull(homePlace, HomeStates.get(app).current.value?.state)
        val change = DownloadCameras.change(cities, readFollowed(), driving.settings.autoStates.value, keep)
        for (state in change.enable) driving.enableForDownload(state)
        for (state in change.disable) driving.disableForDownload(state)
        prefs.edit().putString(KEY_CAMERA_STATES, change.followed.entries.joinToString(";") { (id, states) ->
            "$id=" + states.joinToString(",") { it.code }
        }).apply()
    }

    /** `id=SA;id2=NSW,VIC`: the states each download brought. */
    private fun readFollowed(): Map<String, Set<AuState>> =
        prefs.getString(KEY_CAMERA_STATES, null).orEmpty().split(';').filter { '=' in it }.associate { entry ->
            val (id, codes) = entry.split('=', limit = 2)
            id to codes.split(',').mapNotNull(AuState::fromCode).toSet()
        }

    /** Turns the mobile data override on or off; waiting downloads are queued again with the new rule. */
    suspend fun setMobileDataAllowed(allowed: Boolean) {
        prefs.edit().putBoolean(KEY_MOBILE_DATA, allowed).apply()
        mobileData.value = allowed
        for (c in dao.allCities()) {
            val state = c.part(CityPart.MAP)?.state
            // Replacing a running job stops it; it resumes from its saved progress under the new rule.
            if (state == PartState.QUEUED || state == PartState.RUNNING) enqueue(c.city.id)
        }
    }

    /**
     * Matches the downloads that say they're waiting or running against JobScheduler's jobs ([JobReconcile]): a lost
     * job is scheduled again, one the user stopped (Task Manager, Force stop) shows as stopped with Try again, and a
     * plain job becomes user-initiated when [onScreen]. Runs when the app starts and when the downloads screen opens.
     */
    suspend fun reconcileJobs(onScreen: Boolean) {
        val userStopped = jobs.lastExitUserStopped()
        for (c in dao.allCities()) {
            val map = c.part(CityPart.MAP)
            val action = JobReconcile.decide(JobReconcile.cityWantsJob(map?.state), jobs.pendingCity(c.city.id), userStopped, onScreen)
            when (action) {
                JobReconcile.Action.NOTHING -> Unit
                JobReconcile.Action.SCHEDULE -> enqueue(c.city.id)
                JobReconcile.Action.MARK_STOPPED -> map?.let {
                    dao.upsertPart(it.copy(state = PartState.FAILED, error = JobReconcile.STOPPED, updatedAt = clock.millis()))
                }
            }
            if (action != JobReconcile.Action.NOTHING) Log.i(TAG, "${c.city.id}: $action")
        }
    }

    fun freeBytes(): Long = files.freeBytes()

    /** Schedules the download's job (replacing any), user-initiated if Android takes it now ([DownloadJobs]). */
    private suspend fun enqueue(id: String) = jobLock.withLock {
        jobs.scheduleCity(id, mobileData.value, clock.millis())
    }

    private fun newId(name: String): String {
        val slug = name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifEmpty { "area" }
        return "$slug-${UUID.randomUUID().toString().take(6)}"
    }

    /**
     * Once per process: drops the WorkManager download jobs of earlier versions (their workers are gone; the downloads
     * carry on as [DownloadJobService] jobs from their folders) and reconciles ([reconcileJobs]).
     */
    private fun onProcessStart() {
        processScope.launch {
            runCatching {
                WorkManager.getInstance(app).cancelAllWorkByTag(TAG)
                WorkManager.getInstance(app).cancelUniqueWork(OLD_HOME_ADDRESSES_WORK)
                reconcileJobs(onScreen = false)
            }.onFailure { Log.w(TAG, "Couldn't check the download jobs", it) }
        }
    }

    // The registry, for the download run.
    internal val registry: CityDownloadsDao get() = dao
    internal fun now(): Long = clock.millis()

    companion object {
        /** Protomaps builds stop at zoom 15; MapLibre draws deeper zooms from those tiles. */
        const val MAX_ZOOM = 15
        const val KIND_LISTED = "listed"
        const val KIND_DRAWN = "drawn"
        const val TAG = "city-download"
        private const val KEY_MOBILE_DATA = "mobile_data"
        private const val KEY_CAMERA_STATES = "camera_states"

        /** The home state's addresses' WorkManager job before [DownloadJobService]. */
        private const val OLD_HOME_ADDRESSES_WORK = "home-addresses"

        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun planKey(area: Bbox, maxZoom: Int) = "${area.west},${area.south},${area.east},${area.north},$maxZoom"

        @Volatile private var shared: CityDownloads? = null

        fun get(context: Context): CityDownloads = shared ?: synchronized(this) {
            shared ?: CityDownloads(context.applicationContext).also {
                shared = it
                it.onProcessStart()
            }
        }
    }
}
