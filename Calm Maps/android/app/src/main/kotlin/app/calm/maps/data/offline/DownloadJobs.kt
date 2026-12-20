package app.calm.maps.data.offline

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import app.calm.maps.data.offline.DownloadPlans.Network
import app.calm.maps.data.offline.DownloadPlans.Plan
import app.calm.maps.data.offline.DownloadPlans.Scheduler

/**
 * Schedules the downloads the user starts ([DownloadPlans]) on JobScheduler, for [DownloadJobService]: first as a
 * user-initiated data transfer job, which Android only takes while the app is on screen; if it won't, as a plain job
 * with the same conditions. Jobs live in their own namespace ([DownloadJobService.NAMESPACE]), apart from
 * WorkManager's, and are persisted across restarts.
 *
 * Scheduling a job again with the same id replaces it (stopping it if it runs): that's how mobile data changes and
 * Update reach a download, and how [reconcile]-style callers turn a plain job into a user-initiated one.
 */
class DownloadJobs(context: Context) {
    private val app = context.applicationContext
    private val scheduler: JobScheduler =
        app.getSystemService(JobScheduler::class.java).forNamespace(DownloadJobService.NAMESPACE)

    /** Schedules a city download's job; says which kind Android took. */
    fun scheduleCity(cityId: String, mobileData: Boolean, requestedAt: Long): Scheduler =
        schedule(DownloadPlans.cityJobId(cityId), DownloadPlans.city(mobileData), PersistableBundle().apply {
            putString(DownloadJobService.KEY_KIND, DownloadJobService.KIND_CITY)
            putString(DownloadJobService.KEY_CITY, cityId)
            putLong(DownloadJobService.KEY_REQUESTED_AT, requestedAt)
        })

    /** Schedules the home state's addresses job ([stateCode]'s, for its size); says which kind Android took. */
    fun scheduleHomeAddresses(mobileData: Boolean, stateCode: String?): Scheduler =
        schedule(DownloadPlans.HOME_ADDRESSES_JOB_ID, DownloadPlans.homeAddresses(mobileData, stateCode), PersistableBundle().apply {
            putString(DownloadJobService.KEY_KIND, DownloadJobService.KIND_HOME_ADDRESSES)
        })

    fun cancelCity(cityId: String) = scheduler.cancel(DownloadPlans.cityJobId(cityId))

    fun cancelHomeAddresses() = scheduler.cancel(DownloadPlans.HOME_ADDRESSES_JOB_ID)

    /** What JobScheduler holds for a city download (waiting or running). */
    fun pendingCity(cityId: String): JobReconcile.Pending = pending(DownloadPlans.cityJobId(cityId))

    fun pendingHomeAddresses(): JobReconcile.Pending = pending(DownloadPlans.HOME_ADDRESSES_JOB_ID)

    private fun pending(jobId: Int): JobReconcile.Pending {
        val job = scheduler.getPendingJob(jobId) ?: return JobReconcile.Pending.NONE
        return if (job.isUserInitiated) JobReconcile.Pending.USER_INITIATED else JobReconcile.Pending.REGULAR
    }

    private fun schedule(jobId: Int, plan: Plan, extras: PersistableBundle): Scheduler {
        val asked = try {
            scheduler.schedule(jobInfo(jobId, plan, extras))
        } catch (e: RuntimeException) {
            // SecurityException without RUN_USER_INITIATED_JOBS; IllegalArgumentException for a constraint Android
            // won't take on a user-initiated job. Either way the plain job below still runs the download.
            Log.w(TAG, "No user-initiated job for $jobId: ${e.message}")
            JobScheduler.RESULT_FAILURE
        }
        if (asked == JobScheduler.RESULT_SUCCESS) return plan.scheduler
        val fallback = DownloadPlans.fallback(plan)
        Log.i(TAG, "Job $jobId runs as a plain job (the app isn't on screen)")
        // Refused too (too many jobs): the row stays waiting, and the next reconcile tries again.
        if (scheduler.schedule(jobInfo(jobId, fallback, extras)) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "JobScheduler refused job $jobId")
        return fallback.scheduler
    }

    private fun jobInfo(jobId: Int, plan: Plan, extras: PersistableBundle): JobInfo =
        JobInfo.Builder(jobId, ComponentName(app, DownloadJobService::class.java))
            .setUserInitiated(plan.scheduler == Scheduler.USER_INITIATED_JOB)
            .setRequiredNetworkType(if (plan.network == Network.UNMETERED) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .setRequiresStorageNotLow(plan.storageNotLow)
            .setRequiresCharging(plan.charging)
            .setEstimatedNetworkBytes(plan.estimatedDownloadBytes ?: JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), 0L)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setPersisted(true)
            .setExtras(extras)
            .build()

    /**
     * Whether the app's last process ended because the user stopped it: Task Manager's Stop or Force stop, which both
     * drop its jobs without telling it ([JobReconcile]).
     */
    fun lastExitUserStopped(): Boolean = runCatching {
        val last = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()
        last?.reason == ApplicationExitInfo.REASON_USER_REQUESTED
    }.getOrDefault(false)

    private companion object {
        const val TAG = "DownloadJobs"
    }
}
