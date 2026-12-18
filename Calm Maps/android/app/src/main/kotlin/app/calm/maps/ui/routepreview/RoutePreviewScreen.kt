package app.calm.maps.ui.routepreview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.M

/**
 * Mockup screen 05 ("05 · Route preview"): the route choices for a trip before setting off.
 *
 * TODO(mockup 05): options led by time, then distance and main road, with "+1"-style extra minutes (typical
 * times, ADR 0004); times floating on the map; route lines via `MapController.setRoutes`; Avoid tolls / Avoid
 * motorways chips (remembered); travel mode and "add a stop" at the top; route choices per ADR 0007.
 */
@Composable
fun RoutePreviewScreen(state: Screen.RoutePreview, navigator: Navigator) {
    val map = LocalMapController.current
    val sheet = rememberSheetState(SheetHeight.HALF, SheetHeight.entries.toSet())
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setRoutes(emptyList()) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(state.trip.destination?.name ?: "Route", style = M.type.title)
            PrimaryButton("Start", onClick = { navigator.replace(Screen.Navigation(state.trip)) })
            Text("TODO: mockup screen 05", style = M.type.fine)
        }
    }
}
