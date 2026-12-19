package app.calm.maps.data.offline

/**
 * Matches what the registry says against the jobs JobScheduler holds, when the app starts and when the downloads
 * screen opens ([DownloadJobs.reconcile]).
 *
 * A download can say it's waiting or running with no job behind it: the app was updated from the WorkManager version,
 * or the user stopped it (Task Manager's Stop, or Force stop, both of which drop the app's jobs and say nothing to
 * it). The first is scheduled again; the second is left for the user, as a stopped row with Try again, since they
 * chose to stop it. A plain job (scheduled while the app was in the background) is made user-initiated once the app
 * is on screen, which only then Android allows.
 */
object JobReconcile {
    enum class Pending { NONE, REGULAR, USER_INITIATED }

    enum class Action { NOTHING, SCHEDULE, MARK_STOPPED }

    fun decide(wantsJob: Boolean, pending: Pending, lastExitUserStopped: Boolean, onScreen: Boolean): Action = when {
        !wantsJob -> Action.NOTHING
        pending == Pending.USER_INITIATED -> Action.NOTHING
        pending == Pending.REGULAR -> if (onScreen) Action.SCHEDULE else Action.NOTHING
        lastExitUserStopped -> Action.MARK_STOPPED
        else -> Action.SCHEDULE
    }

    /** A city download's job runs from the map part's QUEUED until the swap marks it READY. */
    fun cityWantsJob(mapState: PartState?): Boolean = mapState == PartState.QUEUED || mapState == PartState.RUNNING

    /** What a stopped download says on its row. */
    const val STOPPED = "Stopped before it finished"
}
