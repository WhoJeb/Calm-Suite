package app.calm.maps.ui.layers

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.RBT_MARKER_LIFETIME
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.driving.DrivingDataSnapshot
import app.calm.maps.data.settings.LayerSettings
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapLayer
import kotlinx.coroutines.delay

/** Which Driving layer draws an Alert of [type] (ADR 0008 point 4); null for kinds no layer draws. */
fun drivingLayerFor(type: AlertType): MapLayer? = when (type) {
    AlertType.FIXED, AlertType.RED_LIGHT, AlertType.RED_LIGHT_SPEED, AlertType.POINT_TO_POINT_ZONE,
    AlertType.PHONE_DETECTION_CAMERA -> MapLayer.SPEED_CAMERAS
    AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE -> MapLayer.MOBILE_CAMERA_HOTSPOTS
    AlertType.CRASH, AlertType.ROADWORKS, AlertType.FLOOD, AlertType.FIRE, AlertType.CLOSURE -> MapLayer.ROAD_HAZARDS
    AlertType.RBT_MARKER -> MapLayer.RBT_MARKERS
}

/** [alerts] split into what each Driving layer draws; every Driving layer gets a list, empty or not. */
fun alertsByLayer(alerts: List<Alert>): Map<MapLayer, List<Alert>> {
    val grouped = alerts.groupBy { drivingLayerFor(it.type) }
    return DRIVING_LAYERS.associateWith { grouped[it].orEmpty() }
}

/** The layers that take Alerts (rain radar doesn't). */
val DRIVING_LAYERS: List<MapLayer> =
    listOf(MapLayer.SPEED_CAMERAS, MapLayer.MOBILE_CAMERA_HOTSPOTS, MapLayer.ROAD_HAZARDS, MapLayer.RBT_MARKERS)

/** How often RBT markers are drawn again, so their fade keeps up with the clock. */
private const val RBT_FADE_REFRESH_MS = 3 * 60_000L

/**
 * Puts the enabled states' camera Alerts and the user's RBT markers into the Driving layers. Each layer's switch
 * ([ApplyLayerChoices]) decides whether it shows. Road hazards stay empty: no free, key-less feed yet.
 */
@Composable
fun ApplyDrivingLayers(map: MapController) {
    val context = LocalContext.current
    val driving = remember { DrivingData.get(context) }
    val snapshot by driving.cameras.data.collectAsState(initial = DrivingDataSnapshot.EMPTY)
    val markers by driving.rbtMarkers.markers.collectAsState()

    LaunchedEffect(map, snapshot.alerts) {
        val byLayer = alertsByLayer(snapshot.alerts)
        for (layer in DRIVING_LAYERS - MapLayer.RBT_MARKERS) map.setLayerAlerts(layer, byLayer.getValue(layer))
    }
    LaunchedEffect(map, markers) {
        while (true) {
            driving.rbtMarkers.prune()
            map.setLayerAlerts(MapLayer.RBT_MARKERS, driving.rbtMarkers.markers.value)
            delay(RBT_FADE_REFRESH_MS)
        }
    }
}

/**
 * The Home button's action: one tap drops "RBT seen here" at the phone's recent location, or at the map's centre
 * when there's no recent fix, and turns the "My RBT markers" layer on so it shows. No typing, nothing to confirm.
 */
@Composable
fun rememberMarkRbtAction(map: MapController): () -> Unit {
    val context = LocalContext.current
    val location = LocalAppContainer.current.location
    return remember(map) {
        {
            val driving = DrivingData.get(context)
            val at = location.lastKnown()?.position ?: map.camera.value.target
            driving.rbtMarkers.add(at)
            val layers = LayerSettings.get(context)
            if (!layers.choices.value.isOn(MapLayer.RBT_MARKERS)) {
                layers.setLayer(MapLayer.RBT_MARKERS, true)
                map.setLayerVisible(MapLayer.RBT_MARKERS, true)
            }
            Toast.makeText(context, "RBT marked here · fades over ${RBT_MARKER_LIFETIME.toHours()} hours", Toast.LENGTH_SHORT).show()
        }
    }
}
