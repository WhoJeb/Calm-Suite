package app.calm.notes

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.calm.notes.ui.CalmRoot
import app.calm.notes.ui.OpenRequest
import app.calm.notes.ui.Requests

/**
 * The one activity. Shortcuts and the widget start it with an action:
 * ACTION_TODAY opens today's note, ACTION_CAPTURE opens quick capture, and
 * EXTRA_PAGE opens a page. (Sharing into the app goes through ShareActivity.)
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
            navigationBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
        )
        val repo = (application as CalmApp).repository
        // Sync at launch and on every return to the app.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { repo.syncSoon() }
        })
        setContent { CalmRoot(repo) }
        // Not again after a rotation, nor when reopened from recents.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        Requests.pending.value = when {
            intent == null -> return
            intent.action == ACTION_TODAY -> OpenRequest.Today
            intent.action == ACTION_CAPTURE -> OpenRequest.QuickCapture
            intent.getStringExtra(EXTRA_PAGE) != null -> OpenRequest.Page(intent.getStringExtra(EXTRA_PAGE)!!)
            else -> return
        }
    }

    companion object {
        const val ACTION_TODAY = "app.calm.notes.TODAY"
        const val ACTION_CAPTURE = "app.calm.notes.CAPTURE"
        const val EXTRA_PAGE = "app.calm.notes.PAGE"
    }
}
