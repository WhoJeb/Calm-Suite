package app.calm.maps.data.offline.routes

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.await
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.CityBuildJob
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartBuilder
import app.calm.maps.data.offline.DownloadPlans
import app.calm.maps.data.offline.PartDeferred
import app.calm.maps.data.offline.PartResult
import app.calm.maps.data.routing.OfflineRouters
import app.calm.maps.data.routing.ValhallaNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * A city download's route files (ADR 0005 decisions 1, 2.5 and 6): the route areas on disk ([files], [areas]), the
 * phone's routers over them ([routers]) and the job that builds them ([RouteFilesWorker]).
 */
class RouteFiles private constructor(context: Context) {
    private val app = context.applicationContext
    val files = RouteAreaFiles(app.noBackupFilesDir)
    val areas = RouteAreas(files)
    val routers = OfflineRouters(app)

    /**
     * Queues the route build for a city: on Wi-Fi and while charging ([DownloadPlans.routes], ADR 0005 decision 2), in
     * the background, with the download notification when Android allows it. A build already queued or running for it
     * is kept. [anyConditions] ("Build routes now", and the debug trigger) needs just a connection
     * ([DownloadPlans.routesNow]) and replaces a build that was waiting for Wi-Fi and charging; it carries on from that
     * build's done markers.
     */
    fun enqueue(
        cityId: String, name: String, area: Bbox, osmUrl: String = OsmSearchBuilder.bbbikeUrl(name), anyConditions: Boolean = false,
    ) {
        val policy = if (anyConditions) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(app).enqueueUniqueWork(workName(cityId), policy, request(cityId, name, area, osmUrl, anyConditions))
    }

    /**
     * Queues the next run of a build that stopped itself to stay under Android's 10-minute job limit
     * ([RouteBuildPlan.RUN_BUDGET_MS]): appended to the running one, so it starts once this run ends, under the same
     * conditions, and carries on at the first unfinished step.
     */
    suspend fun continueBuild(cityId: String, name: String, area: Bbox, osmUrl: String, anyConditions: Boolean) {
        WorkManager.getInstance(app)
            .enqueueUniqueWork(workName(cityId), ExistingWorkPolicy.APPEND_OR_REPLACE, request(cityId, name, area, osmUrl, anyConditions))
            .await()
    }

    private fun request(cityId: String, name: String, area: Bbox, osmUrl: String, anyConditions: Boolean): OneTimeWorkRequest {
        val plan = if (anyConditions) DownloadPlans.routesNow() else DownloadPlans.routes()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (plan.network == DownloadPlans.Network.UNMETERED) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresCharging(plan.charging)
            .setRequiresStorageNotLow(plan.storageNotLow)
            .build()
        return OneTimeWorkRequestBuilder<RouteFilesWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(
                    RouteFilesWorker.KEY_CITY to cityId, RouteFilesWorker.KEY_NAME to name, RouteFilesWorker.KEY_URL to osmUrl,
                    RouteFilesWorker.KEY_BBOX to doubleArrayOf(area.west, area.south, area.east, area.north),
                    RouteFilesWorker.KEY_ANY_CONDITIONS to anyConditions,
                ),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .addTag(TAG)
            .build()
    }

    /** A city download was deleted: stop its route build and remove its route files. */
    suspend fun onCityDeleted(cityId: String) {
        WorkManager.getInstance(app).cancelUniqueWork(workName(cityId))
        routers.forget(cityId)
        withContext(Dispatchers.IO) { files.delete(cityId) }
        areas.reload()
    }

    /** A route area's files were replaced: close its router and read the list again. */
    fun onAreaChanged(areaId: String) {
        routers.forget(areaId)
        areas.reload()
    }

    companion object {
        const val TAG = "city-routes"
        fun workName(cityId: String) = "city-routes-$cityId"

        @Volatile private var shared: RouteFiles? = null

        fun get(context: Context): RouteFiles = shared ?: synchronized(this) {
            shared ?: RouteFiles(context.applicationContext).also { shared = it }
        }
    }
}

/**
 * The ROUTES part of a city download (ADR 0005 decision 2.5). Building route files needs charging as well as Wi-Fi,
 * which the map and search don't, so this part runs as its own job ([RouteFilesWorker]): here it's queued, and the
 * part shows as waiting until that job picks it up. The download's map and search are usable meanwhile.
 */
class RouteFilesPart(private val routeFiles: RouteFiles) : CityPartBuilder {
    override val part: CityPart = CityPart.ROUTES

    /** Only on phones the native router runs on (arm64). */
    override val isAvailable: Boolean get() = ValhallaNative.isAvailable

    override suspend fun build(job: CityBuildJob): PartResult {
        routeFiles.enqueue(job.cityId, job.name, job.area)
        throw PartDeferred(WAITING)
    }

    companion object {
        /** The ROUTES row's note while the build waits for its conditions ("Routes build on Wi-Fi while charging"). */
        const val WAITING = "Waiting for Wi-Fi and charging"

        /** The ROUTES row's note once the user chose "Build routes now", kept between the build's runs. */
        const val BUILDING_NOW = "Building now"
    }
}
