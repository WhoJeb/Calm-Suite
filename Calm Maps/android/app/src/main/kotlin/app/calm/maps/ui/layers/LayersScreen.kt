package app.calm.maps.ui.layers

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
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.M

/**
 * Mockup screen 07 ("07 · Layers"): base map and layers, switched on and off.
 *
 * TODO(mockup 07): two big base map thumbnails (Simple, Satellite) → `MapController.setBaseMap`; plain on/off
 * switches ([app.calm.maps.ui.components.Toggle]) → `MapController.setLayerVisible`; rain radar with its slider
 * greyed out and tagged Later; saved lists shown or hidden one at a time; the Driving group (speed cameras, mobile
 * camera hotspots, road hazards, RBT markers); a fade at the bottom of the scrolling sheet. Persist the choices.
 */
@Composable
fun LayersScreen(navigator: Navigator) {
    val map = LocalMapController.current
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Layers", style = M.type.title)
            Text("TODO: mockup screen 07", style = M.type.fine)
        }
    }
}
