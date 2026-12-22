package app.calm.maps.ui.savedlists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.calm.maps.core.place.Place
import app.calm.maps.data.places.withPlaces
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.map.LocalMapController

/** While on screen, a tap on a saved list's pin hands its place to [onPlace] (which opens its place card). */
@Composable
fun SavedPinTaps(onPlace: (Place) -> Unit) {
    val map = LocalMapController.current
    val repository = LocalAppContainer.current.savedPlaces
    val lists by repository.lists.collectAsState(initial = emptyList())
    val places by repository.places.collectAsState(initial = emptyList())
    val all = remember(lists, places) { withPlaces(lists, places) }
    val latest by rememberUpdatedState(all)
    val latestPlaces by rememberUpdatedState(places)
    val open by rememberUpdatedState(onPlace)
    LaunchedEffect(map) { map.events.collect { event -> savedPlaceAt(event, latest, latestPlaces)?.let(open) } }
}
