package app.calm.maps.ui.home

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Home is now 12 Smith St · Undo": search's pick mode sets Home, then goes back to Home, which shows this once in
 * its snackbar. [undo] gives the role back to the place that had it (or to none).
 */
class PickedNotice(val text: String, val undo: suspend () -> Unit)

/** The one notice waiting for Home to show it; Home takes it ([take]) as it shows it. */
object PickedNotices {
    private val waiting = MutableStateFlow<PickedNotice?>(null)
    val pending: StateFlow<PickedNotice?> = waiting.asStateFlow()

    fun post(notice: PickedNotice) {
        waiting.value = notice
    }

    fun take(notice: PickedNotice) {
        waiting.compareAndSet(notice, null)
    }
}

/**
 * Whether the "Hold Home for its card" hint is still to show: once, until Home or Work is tapped or held, or the
 * hint is closed (ADR 0006 amendment 2026-12-20 (2)). Kept in the app's preferences.
 */
class HoldHint private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(!prefs.getBoolean(KEY_DONE, false))
    val pending: StateFlow<Boolean> = state.asStateFlow()

    fun done() {
        if (!state.value) return
        state.value = false
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    companion object {
        private const val PREFS = "home_chips"
        private const val KEY_DONE = "hold_hint_done"

        @Volatile private var shared: HoldHint? = null

        fun get(context: Context): HoldHint = shared ?: synchronized(this) {
            shared ?: HoldHint(context.applicationContext).also { shared = it }
        }
    }
}
