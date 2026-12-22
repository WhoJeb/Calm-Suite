package app.calm.maps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.links.HttpShortLinks
import app.calm.maps.links.IncomingLinks
import app.calm.maps.ui.CalmMapsApp
import app.calm.maps.ui.MapsViewModel
import app.calm.maps.ui.theme.CalmTheme
import kotlinx.coroutines.launch

/**
 * The one activity: the app shell over the shared map. It also opens what other apps hand it (map links, `geo:`
 * links, shared text; see the manifest), on a cold start and while running (single top).
 */
class MainActivity : ComponentActivity() {
    /** The same view model the app shell uses (activity-scoped), so a link can open a screen on its back stack. */
    private val viewModel: MapsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
            navigationBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
        )
        val container = (application as CalmMapsApplication).container
        setContent { CalmTheme { CalmMapsApp(container, viewModel) } }
        // Not again after a rotation: the screen it opened is already on the back stack.
        if (savedInstanceState == null) open(intent)
    }

    override fun onStart() {
        super.onStart()
        // On screen: a download whose job was lost (an update, a stop) is scheduled again, and a plain job is made
        // user-initiated (no 10-minute limit), which Android only allows while the app is visible (ADR 0005).
        val ctx = applicationContext
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val downloads = app.calm.maps.data.offline.CityDownloads.get(ctx)
                // The home state follows Home, the phone's fixes and the downloads while the app runs (ADR 0005
                // amendment 2026-12-20 (2)); started once, from here, so background jobs only read the stored one.
                app.calm.maps.data.settings.HomeStates.start(ctx, (ctx as CalmMapsApplication).container.location)
                downloads.reconcileJobs(onScreen = true)
                app.calm.maps.data.index.HomeAddresses.get(ctx).reconcileJob(downloads.mobileDataAllowed.value, onScreen = true)
            }.onFailure { android.util.Log.w("DownloadJobs", "Couldn't check download jobs", it) }
        }
        // Camera lists that are due (or a feed never fetched, such as one added by an update) come in on opening the
        // app, not only with the daily job. Nothing is fetched when everything is current.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { app.calm.maps.data.driving.DrivingData.get(ctx).cameras.refreshDue() }
                .onFailure { android.util.Log.w("DrivingData", "Couldn't check camera lists", it) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent?) {
        intent ?: return
        val text = IncomingLinks.text(
            action = intent.action,
            data = intent.dataString,
            type = intent.type,
            extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            extraSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
        ) ?: return
        val container = (application as CalmMapsApplication).container
        val search = PlaceSearch(container.search, container.localSearch, container.onlineSearch)
        lifecycleScope.launch {
            val screen = IncomingLinks.screenFor(
                text,
                expand = HttpShortLinks.expander(USER_AGENT),
                addressAt = { point ->
                    search.nearestAddress(point, PlaceSearch.AT_ADDRESS_METRES, useOnline = true)?.place?.address
                },
            ) ?: return@launch
            viewModel.open(screen)
        }
    }

    private companion object {
        /** Names the app and nothing else (ADR 0006 decision 9: short links are followed without cookies). */
        const val USER_AGENT = "CalmMaps/${BuildConfig.VERSION_NAME}"
    }
}
