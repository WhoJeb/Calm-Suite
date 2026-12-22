package app.calm.maps.data.offline

/**
 * Which scheduler runs each part of a download, and under what conditions (ADR 0005 amendment of 2026-12-19, "Android's
 * 10-minute job limit").
 *
 * Android 16 holds every JobScheduler job to its runtime quota, foreground service or not, so a WorkManager worker
 * that calls `setForeground` is still stopped after about 10 minutes, and a job that starts while the app is in the
 * background can't start a foreground service at all. So:
 * - **What the user starts with a tap** (a city download, Get addresses, Update, Try again) is a **user-initiated data
 *   transfer job** ([Scheduler.USER_INITIATED_JOB], run by [DownloadJobService]): no 10-minute limit (Android
 *   guarantees about 6 hours and allows up to 12), no app standby quota, a notification of its own, and it may start
 *   later in the background once its constraints are met. It can only be scheduled while the app is on screen.
 * - When Android won't take one (the app isn't on screen), the same job runs as a plain one ([fallback]): stopped after
 *   about 10 minutes and run again, picking up from its checkpoints each time.
 * - **What the phone does on its own** (route files, on Wi-Fi while charging) stays with WorkManager
 *   ([Scheduler.WORK_MANAGER]) and splits itself into runs that each fit under the limit ([routes]). So does
 *   "Build routes now" ([routesNow]), which only drops the conditions.
 */
object DownloadPlans {
    enum class Scheduler { USER_INITIATED_JOB, REGULAR_JOB, WORK_MANAGER }

    /** UNMETERED is Wi-Fi (or Ethernet); ANY is any connection that reaches the internet. */
    enum class Network { UNMETERED, ANY }

    data class Plan(
        val scheduler: Scheduler,
        val network: Network,
        val charging: Boolean,
        val storageNotLow: Boolean,
        /** What the job expects to download, for JobScheduler; null when it isn't known yet. */
        val estimatedDownloadBytes: Long? = null,
    )

    /**
     * What a state's addresses read out of the G-NAF zip, for the states measured so far (Victoria, November 2026:
     * 247 MB). Others tell JobScheduler nothing rather than a guess.
     */
    private val HOME_ADDRESSES_DOWNLOAD_BYTES: Map<String, Long> = mapOf("VIC" to 250_000_000L)

    /** The home state's addresses job. City jobs never take it ([cityJobId]). */
    const val HOME_ADDRESSES_JOB_ID = 1

    /**
     * A city download: Wi-Fi unless the user allows mobile data, and room on the phone. Not charging: the map and the
     * search index are light enough (ADR 0005's charging rule is kept for the route files). The size isn't known until
     * the map is planned; the job tells JobScheduler then.
     */
    fun city(mobileData: Boolean) = Plan(Scheduler.USER_INITIATED_JOB, network(mobileData), charging = false, storageNotLow = true)

    /** The home state's addresses, as the downloads screen's Get, Update or Try again asks for them. */
    fun homeAddresses(mobileData: Boolean, stateCode: String?) = Plan(
        Scheduler.USER_INITIATED_JOB, network(mobileData), charging = false, storageNotLow = true,
        estimatedDownloadBytes = stateCode?.let(HOME_ADDRESSES_DOWNLOAD_BYTES::get),
    )

    /** Route files: built when the phone is on Wi-Fi and charging, so never "started by the user" as Android means it. */
    fun routes() = Plan(Scheduler.WORK_MANAGER, Network.UNMETERED, charging = true, storageNotLow = true)

    /**
     * Route files the user asked for with "Build routes now" (ADR 0005 amendment 2026-12-20 (2)): any connection and
     * no charging. Still WorkManager runs that each fit under the limit, because the build is a chain of steps in its
     * own process, not one transfer.
     */
    fun routesNow() = Plan(Scheduler.WORK_MANAGER, Network.ANY, charging = false, storageNotLow = true)

    /** The same work as a plain job, when a user-initiated one can't be scheduled. */
    fun fallback(plan: Plan): Plan = plan.copy(scheduler = Scheduler.REGULAR_JOB)

    /**
     * A city download's job id, from its id: the same on every run, so scheduling it again replaces the job rather than
     * adding a second. Ids live in their own JobScheduler namespace ([DownloadJobService.NAMESPACE]), apart from
     * WorkManager's.
     */
    fun cityJobId(cityId: String): Int = (("city:$cityId").hashCode() and 0x3FFF_FFFF) or 0x4000_0000

    private fun network(mobileData: Boolean) = if (mobileData) Network.ANY else Network.UNMETERED
}
