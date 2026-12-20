package app.calm.maps.ui.components

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.calm.maps.data.location.PlatformLocationSource

/**
 * An "Allow" button's action: the same system location prompt the locate button shows. Once location has been
 * refused twice Android stops showing the prompt and answers "no" at once; then the app's own settings page opens
 * instead, where the user can allow it. [onAnswer] gets whether location is allowed now.
 */
@Composable
fun rememberAllowLocation(onAnswer: (allowed: Boolean) -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val answer by rememberUpdatedState(onAnswer)
    var askedAt by remember { mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val allowed = result.values.any { it }
        if (!allowed && SystemClock.elapsedRealtime() - askedAt < NO_PROMPT_MILLIS) {
            val settings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settings) }
        }
        answer(allowed)
    }
    return {
        askedAt = SystemClock.elapsedRealtime()
        launcher.launch(PlatformLocationSource.PERMISSIONS)
    }
}

/** An answer this quick means no prompt was shown: nobody reads and taps a dialog in half a second. */
private const val NO_PROMPT_MILLIS = 500L
