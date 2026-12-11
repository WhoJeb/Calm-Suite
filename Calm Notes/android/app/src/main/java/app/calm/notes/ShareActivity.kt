package app.calm.notes

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.calm.notes.core.Capture
import app.calm.notes.ui.OpenRequest
import app.calm.notes.ui.Requests
import kotlinx.coroutines.launch

/**
 * The share-sheet target ("Share → Calm Notes"): text, links and pictures.
 * It copies what was shared (pictures into the asset cache, while this app
 * still has permission to read them), hands it to quick capture in the main
 * activity, and closes. Nothing leaves the phone until the next sync.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = (application as CalmApp).repository
        val i = intent
        lifecycleScope.launch {
            val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: ""
            val subject = i.getStringExtra(Intent.EXTRA_SUBJECT)
            val uris: List<Uri> = when (i.action) {
                Intent.ACTION_SEND -> listOfNotNull(stream(i))
                Intent.ACTION_SEND_MULTIPLE -> streams(i)
                else -> emptyList()
            }
            val images = uris.filter { (contentResolver.getType(it) ?: "").startsWith("image/") }.mapNotNull { repo.importImage(it) }
            Requests.pending.value = OpenRequest.Share(text, subject, images.map { it as Capture.Image })
            startActivity(Intent(this@ShareActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }

    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)

    private fun streams(i: Intent): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()
}
