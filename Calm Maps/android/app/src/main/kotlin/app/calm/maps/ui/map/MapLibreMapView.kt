package app.calm.maps.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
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
 * button are off; the screens draw the attribution themselves above their scrims.
 */
@Composable
fun MapLibreMapView(controller: MapLibreController, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            getMapAsync(controller::attach)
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
