package app.calm.maps.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.BottomScrim
import app.calm.maps.ui.components.SearchBar
import app.calm.maps.ui.components.SquareButton
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * Mockup screen 01 ("01 · Home"; 09 in the light palette): the shared map full screen behind soft scrims, the
 * layers and locate buttons on the right, and the search bar at the bottom where the thumb is.
 *
 * TODO(mockup 01): Home / Work / Coffee / Fuel pill chips above the search bar (typical times, not traffic); the
 * suburb-and-weather pill chip top-left; the profile button top-right; locate centring on the user (needs location).
 */
@Composable
fun HomeScreen(navigator: Navigator) {
    val map = LocalMapController.current
    LaunchedEffect(Unit) { map.setInsets(MapInsets.NONE) }

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        BottomScrim(Modifier.align(Alignment.BottomCenter), height = 240.dp)

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                Modifier.align(Alignment.End).padding(end = 2.dp, bottom = 64.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SquareButton(CalmIcons.Layers, "Layers", onClick = { navigator.open(Screen.Layers) })
                SquareButton(CalmIcons.Locate, "Show my location", onClick = { /* TODO(location) */ }, fab = true, tint = M.colors.teal)
            }
            // The map data's attribution (OpenFreeMap requires it); MapLibre's own is off, under the scrims.
            Text(
                "OpenFreeMap · © OpenMapTiles · © OpenStreetMap",
                style = M.type.fine,
                modifier = Modifier.align(Alignment.End).padding(end = 6.dp),
            )
            SearchBar(
                onClick = { navigator.open(Screen.Search()) },
                onSavedLists = { navigator.open(Screen.SavedLists) },
            )
        }
    }
}
