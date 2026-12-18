package app.calm.maps.ui.search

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
 * Mockup screen 02 ("02 · Search"): a full sheet of results with the search box right above the keyboard.
 *
 * TODO(mockup 02): the editable search box (focused, keyboard up) seeded with [Screen.Search.query]; results from
 * `:core`'s `Search.rank` drawn as `ResultLineFormatter` result lines (two lines for an address, three for a place);
 * the ↖ arrow that copies a result into the box; tapping a result opens [Screen.PlaceCard] and pins it
 * ([app.calm.maps.ui.map.PinGroups.SEARCH]); links and pasted coordinates go through `LinkParser.parse` first.
 */
@Composable
fun SearchScreen(state: Screen.Search, navigator: Navigator) {
    val map = LocalMapController.current
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (state.query.isEmpty()) "Search places or addresses" else state.query, style = M.type.body)
            Text("TODO: mockup screen 02", style = M.type.fine)
        }
    }
}
