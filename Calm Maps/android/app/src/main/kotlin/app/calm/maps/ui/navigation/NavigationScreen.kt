package app.calm.maps.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.M

/**
 * Mockup screen 06 ("06 · Navigating", the key screen). No sheet: the turn card on top, the bottom strip below.
 *
 * TODO(mockup 06): draw only the navigation state the foreground service publishes (ADR 0004 decision 5): the
 * solid peach turn card (street in large type, lane arrows), the joined Then card from `ThenCardRule`, the speed
 * ring (`SpeedRing`) with the alert chip beside it ("Camera 400 m · 60", `nextAlertAhead`), and the bottom strip
 * with arrival time, minutes left and kilometres to go. Camera follows heading and tilts.
 */
@Composable
fun NavigationScreen(state: Screen.Navigation, navigator: Navigator) {
    val map = LocalMapController.current
    DisposableEffect(Unit) {
        // The bottom strip (.navbar) is 118dp tall; the turn card covers roughly the top 200dp.
        map.setInsets(MapInsets(top = 200f, bottom = 118f))
        onDispose { map.setInsets(MapInsets.NONE); map.setRoutes(emptyList()) }
    }
    val c = M.colors
    Box(Modifier.fillMaxSize()) {
        // .turn-main placeholder.
        Box(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
                .height(120.dp).background(c.accent, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp))
                .padding(18.dp),
        ) {
            Text(
                state.trip.destination?.name ?: "Navigating",
                style = M.type.title.copy(color = c.accentInk),
            )
        }
        // .navbar placeholder.
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.surface, shape).border(1.dp, c.hairline, shape)
                .navigationBarsPadding().height(100.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column { Text("TODO: mockup screen 06", style = M.type.fine) }
            Chip("End", onClick = { navigator.home() })
        }
    }
}
