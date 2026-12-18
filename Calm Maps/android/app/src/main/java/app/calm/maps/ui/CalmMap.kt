package app.calm.maps.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView

/** Where the map opens until location exists: Newtown, Sydney (the suburb in the mockups). */
private val START = LatLng(-33.8978, 151.1794)

/**
 * A MapLibre [MapView] in Compose, driven by the screen's lifecycle. MapLibre's logo and
 * attribution button are off; the screen draws the attribution itself above its scrims.
 */
@Composable
fun CalmMap(styleUrl: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                map.uiSettings.isLogoEnabled = false
                map.uiSettings.isAttributionEnabled = false
                map.cameraPosition = CameraPosition.Builder().target(START).zoom(14.0).build()
                map.setStyle(styleUrl)
            }
        }
    }
    DisposableEffect(lifecycle, mapView) {
        val driver = MapViewLifecycle(mapView)
        val observer = LifecycleEventObserver { _, event -> driver.moveTo(event.targetState) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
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
