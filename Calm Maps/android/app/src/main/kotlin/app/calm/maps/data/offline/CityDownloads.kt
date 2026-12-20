package app.calm.maps.data.offline

import android.content.Context
import android.util.Log
import androidx.work.WorkManager
import app.calm.maps.CalmMapsApplication
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.offline.CityUpdate
import app.calm.maps.core.offline.ExtractPlan
import app.calm.maps.core.offline.HttpRangeSource
import app.calm.maps.core.offline.OfflineMap
import app.calm.maps.core.offline.PmtilesExtract
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.HomeAddresses
import app.calm.maps.data.index.gnaf.GnafStates
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.routes.RouteFiles
import app.calm.maps.data.offline.routes.RouteFilesPart
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.settings.HomeStates
import app.calm.maps.ui.map.MapSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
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

/** What Update did (ADR 0005 amendment 2026-12-20 (2)), for the row's note. */
sealed interface UpdateOutcome {
    /** A newer map is downloading, or an unfinished download carried on: the row shows its progress. */
    data object Started : UpdateOutcome

    /**
     * No map build 30 days newer ([CityUpdate.MAP_MIN_GAP_DAYS]): nothing downloaded for the map. [refreshing] are the parts being rebuilt from a newer source,
     * [camerasChecked] whether the camera lists were checked here, and [checkedOnline] false when Protomaps' build list
     * couldn't be read (so "newest" is only the pinned build).
     */
    data class NoNewerMap(val refreshing: Set<CityUpdate.Part>, val camerasChecked: Boolean, val checkedOnline: Boolean) : UpdateOutcome
}

/**
 * City downloads (GLOSSARY "City download", ADR 0005): the registry in Room, the files on disk ([OfflineFiles]) and
 * the job that downloads one ([CityDownloadRun] in [DownloadJobService], a user-initiated data transfer job scheduled
 * from the tap: [DownloadJobs], [DownloadPlans]). Screens and the map reach it through [get].
 *
 * Downloads run on Wi-Fi only unless the user allows mobile data, for all ([setMobileDataAllowed]) or for one
 * download ([useMobileDataFor]). ADR 0005 also asks for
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

    private val mobileDataOne = MutableStateFlow(prefs.getStringSet(KEY_MOBILE_DATA_CITIES, null).orEmpty().toSet())

    /** The downloads allowed mobile data on their own ("Use mobile data for this one"), until each finishes. */
    val mobileDataCities: StateFlow<Set<String>> = mobileDataOne.asStateFlow()

    /** The last few plans, so a download started from an estimate doesn't read the build's directories twice. */
    private val plans = object : LinkedHashMap<String, ExtractPlan>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ExtractPlan>?) = size > 3
    }

    /**
     * Plans the map for [area] from the newest build (directories only, about 1 MB read) and says how big it will be.
     * Needs a connection.
     */
    suspend fun estimate(area: Bbox, maxZoom: Int = MAX_ZOOM): DownloadEstimate {
        val build = NewestSources.mapBuild()
        return withContext(Dispatchers.IO) {
            val plan = planFor(area, maxZoom, build.url)
            DownloadEstimate(area, plan.totalBytes, plan.addressedTiles, files.freeBytes())
        }
    }

    /** A saved plan for this area and build if one was just made, else a new one. Blocking: call off the main thread. */
    internal fun planFor(area: Bbox, maxZoom: Int, buildUrl: String): ExtractPlan {
        val key = planKey(area, maxZoom, buildUrl)
        synchronized(plans) { plans[key] }?.let { return it }
        val plan = PmtilesExtract.plan(HttpRangeSource(buildUrl), area, maxZoom)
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

    /**
     * Update and Try again (ADR 0005 amendment 2026-12-20 (2)). An unfinished download carries on. A finished one is
     * checked first ([CityUpdate]): a map build at least 30 days newer downloads a fresh copy (the current one keeps working until the
     * new one is in place); otherwise the map stays, only parts with a newer source are rebuilt ([CityRefresh]), and
     * the camera lists are checked.
     */
    suspend fun update(id: String): UpdateOutcome {
        val city = dao.city(id) ?: return UpdateOutcome.Started
        val map = city.part(CityPart.MAP) ?: return UpdateOutcome.Started
        val finished = withContext(Dispatchers.IO) { !files.buildingDir(id).exists() && files.mapFile(id) != null }
        if (map.state != PartState.READY || !finished) {
            requeue(map)
            return UpdateOutcome.Started
        }
        val build = NewestSources.mapBuild()
        return when (val decision = CityUpdate.decide(updateCheck(city, build.version))) {
            is CityUpdate.Decision.NewMap -> {
                Log.i(TAG, "$id: map ${map.version} → ${decision.build}")
                requeue(map)
                UpdateOutcome.Started
            }
            is CityUpdate.Decision.Refresh -> {
                Log.i(TAG, "$id: map ${map.version} is up to date; refreshing ${decision.parts}")
                // Search and addresses rebuild in the city's own job; route files in theirs, on Wi-Fi while charging,
                // with the old ones working meanwhile.
                val inJob = decision.parts - CityUpdate.Part.ROUTES
                if (inJob.isNotEmpty()) {
                    withContext(Dispatchers.IO) { CityRefresh.write(files.buildingDir(id), CityRefresh(map.version, inJob.map { it.name })) }
                    requeue(map)
                }
                if (CityUpdate.Part.ROUTES in decision.parts) RouteFiles.get(app).enqueue(id, city.city.name, city.city.area)
                // The city's job fetches the camera lists itself.
                val cameras = inJob.isEmpty() && refreshCameras(city)
                UpdateOutcome.NoNewerMap(decision.parts, cameras, build.checked)
            }
        }
    }

    /** Marks the map waiting and schedules its job, unless a user-initiated one is already waiting or running. */
    private suspend fun requeue(map: CityPartEntity) {
        dao.upsertPart(map.copy(state = PartState.QUEUED, doneBytes = 0, totalBytes = 0, error = null, updatedAt = clock.millis()))
        // A job already waiting or running for it carries on; one that went (stopped, failed) is scheduled again, and a
        // plain one becomes user-initiated now that the user asked.
        if (jobs.pendingCity(map.cityId) != JobReconcile.Pending.USER_INITIATED) enqueue(map.cityId)
    }

    /**
     * Each part's version against its source's newest, asked at once (a few seconds at most): the map against
     * [newestMap]; search and routes against BBBike's extract date; addresses, in a state other than the home state,
     * against the newest G-NAF release. Routes already waiting or building are left to that build.
     */
    private suspend fun updateCheck(city: CityWithParts, newestMap: String): CityUpdate.Check = coroutineScope {
        val available = CityPartBuilders.all().filter { it.isAvailable }.map { it.part }.toSet()
        val centre = city.city.area.center
        val state = GnafStates.at(centre.lat, centre.lng)
        val addressesApply = CityPart.ADDRESSES in available && state != null && state != HomeAddresses.get(app).stateCode
        val routes = city.part(CityPart.ROUTES)
        val routesApply = CityPart.ROUTES in available && (routes == null || routes.state == PartState.READY || routes.state == PartState.FAILED)
        val extract = async {
            if (CityPart.SEARCH in available || routesApply) NewestSources.fileDate(OsmSearchBuilder.bbbikeUrl(city.city.name)) else null
        }
        val release = async { if (addressesApply) GnafAddressesBuilder.latestRelease().version else null }
        fun have(part: CityPart) = city.part(part)?.takeIf { it.state == PartState.READY }?.version
        val parts = buildMap {
            if (CityPart.SEARCH in available) put(CityUpdate.Part.SEARCH, CityUpdate.Source(have(CityPart.SEARCH), extract.await()))
            if (addressesApply) put(CityUpdate.Part.ADDRESSES, CityUpdate.Source(have(CityPart.ADDRESSES), release.await()))
            if (routesApply) put(CityUpdate.Part.ROUTES, CityUpdate.Source(have(CityPart.ROUTES), extract.await()))
        }
        CityUpdate.Check(CityUpdate.Source(city.part(CityPart.MAP)?.version, newestMap), parts)
    }

    /** The camera lists of the states the city touches, as a download fetches them. True when there were some to check. */
    private suspend fun refreshCameras(city: CityWithParts): Boolean {
        val driving = DrivingData.get(app)
        return try {
            runCatching { followCameraStates(driving) }
            val states = DownloadCameras.toFetch(city.city.area, driving.settings.enabledStates.value)
            if (states.isEmpty()) return false
            driving.cameras.refreshForDownload(states)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Camera lists for ${city.city.id} didn't refresh", e)
            false
        }
    }

    /**
     * "Build routes now": the city's route files build at once, on any connection and without charging, in runs that
     * fit under Android's job limit ([DownloadPlans.routesNow]).
     */
    suspend fun buildRoutesNow(id: String) {
        val city = dao.city(id) ?: return
        RouteFiles.get(app).enqueue(id, city.city.name, city.city.area, anyConditions = true)
        city.part(CityPart.ROUTES)?.let {
            dao.upsertPart(it.copy(state = PartState.QUEUED, error = RouteFilesPart.BUILDING_NOW, updatedAt = clock.millis()))
        }
    }

    /** "Use mobile data for this one": this download may use any connection until it finishes. */
    suspend fun useMobileDataFor(id: String) {
        setMobileDataFor(id, true)
        enqueue(id) // replaces the waiting job with one under the new rule
    }

    /** The download finished or went: its own mobile data allowance ends. */
    internal fun endMobileDataFor(id: String) = setMobileDataFor(id, false)

    private fun setMobileDataFor(id: String, on: Boolean) {
        val now = if (on) mobileDataOne.value + id else mobileDataOne.value - id
        if (now == mobileDataOne.value) return
        mobileDataOne.value = now
        prefs.edit().putStringSet(KEY_MOBILE_DATA_CITIES, now).apply()
    }

    /** Stops any download in progress and removes the city's files and rows. */
    suspend fun delete(id: String) {
        jobs.cancelCity(id)
        withContext(Dispatchers.IO) { files.delete(id) }
        RouteFiles.get(app).onCityDeleted(id)
        dao.deleteCity(id)
        endMobileDataFor(id)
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
        jobs.scheduleCity(id, mobileData.value || id in mobileDataOne.value, clock.millis())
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
        private const val KEY_MOBILE_DATA_CITIES = "mobile_data_cities"
        private const val KEY_CAMERA_STATES = "camera_states"

        /** The home state's addresses' WorkManager job before [DownloadJobService]. */
        private const val OLD_HOME_ADDRESSES_WORK = "home-addresses"

        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun planKey(area: Bbox, maxZoom: Int, buildUrl: String) = "${area.west},${area.south},${area.east},${area.north},$maxZoom,$buildUrl"

        @Volatile private var shared: CityDownloads? = null

        fun get(context: Context): CityDownloads = shared ?: synchronized(this) {
            shared ?: CityDownloads(context.applicationContext).also {
                shared = it
                it.onProcessStart()
            }
        }
    }
}
