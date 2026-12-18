package app.calm.maps.ui.savedlists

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
 * Mockup screen 08 ("08 · Saved lists"): the user's lists and the places in them.
 *
 * TODO(mockup 08): each list with its own colour and icon (`ListColours`), used by its pins on the map
 * (`MapController.setPins(PinGroups.list(id), …)`); places with address line and the user's note; a map strip
 * showing only the open list's pins; hide a list without deleting it. Needs the saved-list repository.
 */
@Composable
fun SavedListsScreen(navigator: Navigator) {
    val map = LocalMapController.current
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Saved lists", style = M.type.title)
            Text("TODO: mockup screen 08", style = M.type.fine)
        }
    }
}
