package app.calm.calendar

import android.content.Intent
import android.os.Bundle
import android.util.Log
import app.calm.calendar.data.OpenRequest
import app.calm.calendar.reminders.ReminderScheduler
import java.time.LocalDate
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import app.calm.calendar.ui.CalmRoot
import app.calm.calendar.ui.CalmTheme
import app.calm.calendar.ui.UiPrefs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
            navigationBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
        )
        val repo = (application as CalmApp).repository
        // Sync on start and on every resume.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { repo.syncSoon() }
        })
        val prefs = UiPrefs(this)
        setContent { CalmTheme(prefs.appearance) { CalmRoot(repo, prefs) } }
        // Not after a configuration change (it was handled), nor when relaunched from recents.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handleOpen(intent)
        handleDebug(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpen(intent)
        handleDebug(intent)
    }

    /** A reminder notification was tapped: open that occurrence (see ReminderReceiver). */
    private fun handleOpen(intent: Intent?) {
        val id = intent?.getStringExtra(ReminderScheduler.EXTRA_EVENT)?.takeIf { it.isNotBlank() } ?: return
        val rid = intent.getStringExtra(ReminderScheduler.EXTRA_RECURRENCE)
        val date = intent.getStringExtra(ReminderScheduler.EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        Log.i("CalmCalendar", "open from notification: $id $rid")
        (application as CalmApp).repository.requestOpen(OpenRequest(id, rid, date))
        intent.removeExtra(ReminderScheduler.EXTRA_EVENT)
    }

    /**
     * DEBUG BUILDS ONLY: drive the app from adb while the phone is locked, e.g.
     * `adb shell am start --user 0 -n app.calm.calendar/.MainActivity --es calm_server_url http://127.0.0.1:8787 --es calm_pair CODE`.
     * Extras: calm_server_url, calm_pair, calm_quick_add, calm_edit_from + calm_edit_to (renames a series), calm_sync.
     */
    private fun handleDebug(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent?.extras == null) return
        val repo = (application as CalmApp).repository
        val x = intent.extras!!
        if (x.keySet().none { it.startsWith("calm_") }) return
        lifecycleScope.launch { repo.debugCommand(x.keySet().filter { it.startsWith("calm_") }.associateWith { x.getString(it) ?: "" }) }
        intent.replaceExtras(android.os.Bundle())
    }
}
