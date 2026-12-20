package app.calm.maps.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.calm.maps.data.offline.CityDownloads
import app.calm.maps.ui.theme.LocalMeridian
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView

/** The shell's one controller; [initialCamera] is where the map opens (the last camera, after a recreate). */
@Composable
fun rememberMapLibreController(initialCamera: CameraState): MapLibreController {
    val density = LocalDensity.current.density
    return remember { MapLibreController(density, initialCamera) }
}

/**
 * The one MapLibre [MapView], driven by the activity's lifecycle and attached to [controller]. The app shell
 * draws it once, behind every screen; screens never create a map of their own. MapLibre's logo and attribution
 * button are off; the screens draw the attribution themselves above their scrims ([MapSources.attribution]).
 * The map follows the app's theme: dark Meridian by default, light when the phone is in light mode.
 * Chinese, Japanese and Korean labels are drawn with the phone's own font (the bundled glyphs are Inter only).
 */
@Composable
fun MapLibreMapView(controller: MapLibreController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val styleName = LocalMeridian.current.mapStyle
    SideEffect { controller.setStyleName(styleName) }
    // Downloaded cities draw from their own map files (ADR 0005 decision 4).
    LaunchedEffect(controller) {
        CityDownloads.get(context).readyMaps.collect(controller::setOfflineMaps)
    }
    val mapView = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context).localIdeographFontFamily("sans-serif")
        MapView(context, options).apply {
            onCreate(null)
            getMapAsync { map -> controller.attach(this, map) }
        }
    }
    DisposableEffect(lifecycle, mapView) {
        val driver = MapViewLifecycle(mapView)
        val observer = LifecycleEventObserver { _, event -> driver.moveTo(event.targetState) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.detach()
            driver.moveTo(Lifecycle.State.DESTROYED)
        }
    }
    AndroidView(factory = { mapView }, modifier = modifier)
}

/** Steps a MapView through onStart/onResume/onPause/onStop/onDestroy one state at a time. */
private class MapViewLifecycle(private val view: MapView) {
    private var state = Lifecycle.State.CREATED

    fun moveTo(target: Lifecycle.State) {
        if (state == Lifecycle.State.DESTROYED) return
        while (state < target) state = when (state) {
            Lifecycle.State.CREATED -> { view.onStart(); Lifecycle.State.STARTED }
            Lifecycle.State.STARTED -> { view.onResume(); Lifecycle.State.RESUMED }
            else -> return
        }
        while (state > target) state = when (state) {
            Lifecycle.State.RESUMED -> { view.onPause(); Lifecycle.State.STARTED }
            Lifecycle.State.STARTED -> { view.onStop(); Lifecycle.State.CREATED }
            Lifecycle.State.CREATED -> { view.onDestroy(); Lifecycle.State.DESTROYED }
            else -> return
        }
    }
}
