package app.calm.maps.data.driving

import android.content.Context
import androidx.startup.Initializer
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkManagerInitializer
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import app.calm.maps.data.index.AndroidSql
import app.calm.maps.data.offline.CityDownloads
import app.calm.maps.data.settings.HomeStates
import java.io.File
import java.time.Clock
import java.util.concurrent.TimeUnit

/**
 * The process-wide driving data: camera lists, which states are on, and RBT markers.
 * TODO(AppContainer): own these there once the shell takes repositories; screens and the worker reach them through
 * here until then (as [app.calm.maps.data.settings.LayerSettings.get] does).
 */
class DrivingData private constructor(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.filesDir, "driving")

    val settings: DrivingSettings = SharedPreferencesDrivingSettings(
        context.getSharedPreferences("calm_maps_driving", Context.MODE_PRIVATE),
    )

    val cameras = CameraListRepository(
        store = CameraListStore(dir),
        http = UrlConnectionFeedHttp(),
        settings = settings,
        clock = Clock.systemDefaultZone(),
        scope = scope,
        matcher = StreetSiteMatcher(
            cityFiles = StreetSiteMatcher.citySearchFiles(context.noBackupFilesDir),
            opener = AndroidSql,
            cacheDir = File(dir, "street-matches"),
        ),
        unmetered = { onUnmeteredNetwork(context) },
        // SA's yearly camera offence reports are about 10 MB zipped; data.sa.gov.au is sent only this User-Agent.
        usageHttp = UrlConnectionFeedHttp(maxBytes = 40L * 1024 * 1024, readTimeoutMs = 120_000, userAgent = "CalmMaps/0.1 (Android)"),
        // OpenStreetMap's Overpass API (SA's fixed cameras): the same plain User-Agent as Driver mode's circuit search,
        // and longer than the query's own 90 s limit to wait, since the free service queues requests when busy.
        overpassHttp = UrlConnectionFeedHttp(maxBytes = 10L * 1024 * 1024, readTimeoutMs = 120_000, userAgent = "CalmMaps/0.1 (Android)"),
    )

    val rbtMarkers = RbtMarkerRepository(File(dir, "rbt-markers.json"), Clock.systemDefaultZone())

    init {
        scope.launch { cameras.load() }
        // A city download finishing, updating or going away changes which streets there are: match the sites again.
        scope.launch {
            CityDownloads.get(context).cities
                .map { cameras.citiesStamp() }
                .distinctUntilChanged()
                .collect { cameras.rematch() }
        }
        // Downloads made before cameras came with them (or while the app was closed) bring their states' lists now.
        scope.launch { runCatching { CityDownloads.get(context).followCameraStates(this@DrivingData) } }
        // The home state's cameras come on once it is known (ADR 0008 amendment 2026-12-20 (4)); none are turned off.
        scope.launch {
            HomeStates.get(context).current.map { it?.state }.distinctUntilChanged().collect { home ->
                if (settings.enableForHomeState(home) != null) cameras.refreshDue()
            }
        }
    }

    /** Turns a state's lists on or off; turning one on fetches it now if it's due. */
    fun setStateEnabled(state: app.calm.maps.core.geo.AuState, enabled: Boolean) {
        settings.setStateEnabled(state, enabled)
        if (enabled) scope.launch { cameras.refreshDue() }
    }

    /** A city download needs [state]'s cameras: on, and fetched now if it has never been (`DownloadCameras`). */
    fun enableForDownload(state: app.calm.maps.core.geo.AuState) {
        val wasOn = state in settings.enabledStates.value
        settings.enableForDownload(state)
        if (!wasOn) scope.launch { cameras.refreshDue() }
    }

    /** The last download needing [state] went; off only if a download turned it on. */
    fun disableForDownload(state: app.calm.maps.core.geo.AuState) = settings.disableForDownload(state)

    companion object {
        @Volatile private var shared: DrivingData? = null

        /** Wi-Fi or another network Android doesn't meter: camera usage files (about 25 MB a month) wait for one. */
        private fun onUnmeteredNetwork(context: Context): Boolean {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        fun get(context: Context): DrivingData = shared ?: synchronized(this) {
            shared ?: DrivingData(context.applicationContext).also { shared = it }
        }
    }
}

/**
 * The once-a-day check (ADR 0008 point 2): fetches whatever enabled state's lists are due, and on Wi-Fi the monthly
 * camera usage files (SA). Failures are recorded as stale, not retried.
 */
class CameraRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        DrivingData.get(applicationContext).cameras.refreshDue()
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "calm-maps-camera-lists"
    }
}

/**
 * Schedules [CameraRefreshWorker] daily, on any network, at app start (androidx.startup, from the manifest).
 * KEEP: an existing schedule stays as it is; the first run happens as soon as the phone is online.
 */
class DrivingDataInitializer : Initializer<Unit> {
    override fun create(context: Context) {
        val request = PeriodicWorkRequestBuilder<CameraRefreshWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(CameraRefreshWorker.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = listOf(WorkManagerInitializer::class.java)
}
