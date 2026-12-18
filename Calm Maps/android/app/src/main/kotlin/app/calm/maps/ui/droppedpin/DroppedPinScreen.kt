package app.calm.maps.ui.droppedpin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.theme.M
import java.util.Locale

/**
 * Mockup screen 04 ("04 · Dropped pin"): a long-press drops a peach pin and a short card names the spot.
 *
 * TODO(mockup 04): "Near 14 Church St"-style address, suburb and distance (reverse lookup in the search layers,
 * `ResultLineFormatter.distanceAndDirection`); a draggable pin that saves an address fix; tap the coordinates to
 * copy them; Directions, Save and Share buttons.
 */
@Composable
fun DroppedPinScreen(state: Screen.DroppedPin, navigator: Navigator) {
    val map = LocalMapController.current
    val peach = M.colors.accent
    val sheet = rememberSheetState(SheetHeight.PEEK, setOf(SheetHeight.PEEK, SheetHeight.HALF))
    LaunchedEffect(state.point) { map.setPins(PinGroups.DROPPED, listOf(MapPin("dropped", state.point, peach))) }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.DROPPED, emptyList()) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Dropped pin", style = M.type.title)
            Text(String.format(Locale.ROOT, "%.6f, %.6f", state.point.lat, state.point.lng), style = M.type.small)
            Text("TODO: mockup screen 04", style = M.type.fine)
        }
    }
}
