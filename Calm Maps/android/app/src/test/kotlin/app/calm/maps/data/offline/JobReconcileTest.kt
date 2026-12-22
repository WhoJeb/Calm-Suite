package app.calm.maps.data.offline

import app.calm.maps.data.offline.JobReconcile.Action
import app.calm.maps.data.offline.JobReconcile.Pending
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What happens to a download that says it's waiting or running when the app opens: its job may be there, gone, or a
 * plain job that could become a user-initiated one now the app is on screen.
 */
class JobReconcileTest {
    private fun decide(wants: Boolean = true, pending: Pending = Pending.NONE, userStopped: Boolean = false, onScreen: Boolean = false) =
        JobReconcile.decide(wantsJob = wants, pending = pending, lastExitUserStopped = userStopped, onScreen = onScreen)

    @Test
    fun `a download whose user-initiated job is still there is left alone`() {
        assertEquals(Action.NOTHING, decide(pending = Pending.USER_INITIATED))
        assertEquals(Action.NOTHING, decide(pending = Pending.USER_INITIATED, onScreen = true))
    }

    @Test
    fun `a download whose job has gone is scheduled again (an update from the WorkManager version, a lost job)`() {
        assertEquals(Action.SCHEDULE, decide())
    }

    @Test
    fun `a job gone because the user stopped the app (Task Manager or Force stop) shows as stopped, for Try again`() {
        assertEquals(Action.MARK_STOPPED, decide(userStopped = true))
    }

    @Test
    fun `a plain job becomes user-initiated once the app is on screen, and not before`() {
        assertEquals(Action.SCHEDULE, decide(pending = Pending.REGULAR, onScreen = true))
        assertEquals(Action.NOTHING, decide(pending = Pending.REGULAR, onScreen = false))
    }

    @Test
    fun `finished, failed and never-started downloads need no job`() {
        assertEquals(Action.NOTHING, decide(wants = false))
        assertEquals(Action.NOTHING, decide(wants = false, userStopped = true))
    }

    @Test
    fun `a city wants its job while its map part waits or runs`() {
        for (state in PartState.entries) {
            val expected = state == PartState.QUEUED || state == PartState.RUNNING
            assertEquals(state.name, expected, JobReconcile.cityWantsJob(state))
        }
        assertEquals(false, JobReconcile.cityWantsJob(null))
    }
}
