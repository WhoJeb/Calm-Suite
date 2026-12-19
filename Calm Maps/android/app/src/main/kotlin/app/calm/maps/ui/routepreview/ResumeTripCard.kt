package app.calm.maps.ui.routepreview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.suggestedName
import app.calm.maps.data.trips.TripPlanner
import app.calm.maps.service.ActiveDrive
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M

/**
 * "Resume trip?" on Home: the trip in progress ([TripPlanner]) after backing out by accident, ending a drive early or
 * the app being closed. Resume opens it on the route preview from where you are now; × lets it go. Not in the
 * mockups: a small card under Home's top row, in the floats' style. Hidden while a drive is running.
 */
@Composable
fun ResumeTripPrompt(navigator: Navigator) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val map = LocalMapController.current
    val planner = remember { TripPlanner.get(context) }
    val resumable by planner.resumable.collectAsState()
    val drive by ActiveDrive.drive.collectAsState()
    val active = resumable ?: return
    if (drive != null) return
    ResumeTripCard(
        title = resumeTitle(active),
        onResume = {
            val here = container.location.lastKnown()?.position ?: map.camera.value.target
            navigator.open(Screen.RoutePreview(active.resume(here)))
        },
        onDismiss = { planner.finish() },
    )
}

/** "To Mum's via Servo": the trip's own name if it has one, else one made from the stops still ahead. */
internal fun resumeTitle(active: ActiveTrip): String {
    val plan = active.resume(active.trip.stops.firstOrNull()?.position ?: return "Your trip")
    return plan.name ?: plan.suggestedName()
}

@Composable
internal fun ResumeTripCard(title: String, onResume: () -> Unit, onDismiss: () -> Unit) {
    val c = M.colors
    // Under Home's top row: its floats sit 52dp down (or 12dp under a taller status bar) and are 44dp tall.
    val top = max(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp, 52.dp) + 56.dp
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopCenter).padding(start = 12.dp, end = 12.dp, top = top).fillMaxWidth()
                .floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Resume trip?",
                    style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 18.sp, color = c.ink),
                )
                Text(
                    title,
                    style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 15.sp, color = c.ink2),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            // `.btn-primary`, small.
            val pill = RoundedCornerShape(19.dp)
            Box(
                Modifier.height(38.dp).background(c.accent, pill).clip(pill).clickable(onClick = onResume).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Resume", style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = c.accentInk))
            }
            Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                Icon(RoutePreviewIcons.Close, "Not now", tint = c.ink2, modifier = Modifier.size(18.dp))
            }
        }
    }
}
