package app.calm.maps.ui.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.places.withPlaces
import app.calm.maps.data.settings.LayerSettings
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapLayer
import app.calm.maps.ui.savedlists.showSavedLists

/**
 * Keeps the shared map in step with the stored layer choices: the base map, every layer, the saved lists'
 * pins, what the Driving layers draw (camera lists, RBT markers) and the rain radar's frames. Home draws this (it is the first screen, so
 * the stored choices reach the map at launch), and so does the
 * layers sheet while it is open.
 */
@Composable
fun ApplyLayerChoices(map: MapController, settings: LayerSettings, places: SavedPlacesRepository) {
    val choices by settings.choices.collectAsState()
    val lists by places.lists.collectAsState(initial = null)
    val all by places.places.collectAsState(initial = null)

    LaunchedEffect(map, choices.baseMap) { map.setBaseMap(choices.baseMap) }
    LaunchedEffect(map, choices.layers) {
        for (layer in MapLayer.entries) map.setLayerVisible(layer, choices.isOn(layer) && layer in LayersSheet.WORKING)
    }
    ApplyRainRadar(map, choices.isOn(MapLayer.RAIN_RADAR))
    val withPlaces = remember(lists, all) { lists?.let { l -> all?.let { withPlaces(l, it) } } }
    // Home and Work are roles, not lists: they (and places saved in no list) draw as the user's own pins. Keyed on
    // every saved place too, so a place in no list redraws or goes when it changes, not only when a list does.
    val home by places.home.collectAsState(initial = null)
    val work by places.work.collectAsState(initial = null)
    LaunchedEffect(map, withPlaces, all, choices.savedPins, choices.pinStyle, home, work) {
        withPlaces?.let {
            map.showSavedLists(
                it, choices.savedPins, places = all.orEmpty(), homeId = home?.id?.toString(), workId = work?.id?.toString(),
                style = choices.pinStyle,
            )
        }
    }
    ApplyDrivingLayers(map)
}
