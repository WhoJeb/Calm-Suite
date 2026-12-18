package app.calm.maps.ui.placecard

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
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.theme.M

/**
 * Mockup screen 03 ("03 · Place card"): a half-height sheet for one place.
 *
 * TODO(mockup 03): full address and open-now line in teal (`ResultLineFormatter`, `OpeningHours`); the drive time
 * on the Directions button (typical time, no live traffic); Save, Share (`ShareLink`), Call and Web outlined
 * buttons; "Suggest a fix".
 */
@Composable
fun PlaceCardScreen(state: Screen.PlaceCard, navigator: Navigator) {
    val map = LocalMapController.current
    val peach = M.colors.accent
    val sheet = rememberSheetState(SheetHeight.HALF, SheetHeight.entries.toSet())
    LaunchedEffect(state.place) {
        map.setPins(PinGroups.SELECTED, listOf(MapPin("selected", state.place.point, peach)))
        map.moveTo(state.place.point)
    }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.SELECTED, emptyList()) } }

    CalmBottomSheet(sheet, onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(state.place.label ?: state.place.name ?: state.place.address.street ?: "Place", style = M.type.title)
            PrimaryButton("Directions", onClick = { navigator.open(Screen.RoutePreview(Trip(listOf(Stop(state.place))))) })
            Text("TODO: mockup screen 03", style = M.type.fine)
        }
    }
}
