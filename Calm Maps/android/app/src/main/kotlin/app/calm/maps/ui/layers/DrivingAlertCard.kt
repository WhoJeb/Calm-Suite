package app.calm.maps.ui.layers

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.driving.Licence
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.driving.DrivingDataSnapshot
import app.calm.maps.ui.components.Tag
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a Driving marker's card says, line by line. */
data class AlertCardText(
    val title: String,
    val place: String,
    val limit: String,
    val source: String,
    val updated: String,
)

/** The name of each kind of Alert on its card. */
fun alertTypeName(type: AlertType): String = when (type) {
    AlertType.FIXED -> "Fixed speed camera"
    AlertType.RED_LIGHT -> "Red-light camera"
    AlertType.RED_LIGHT_SPEED -> "Red-light and speed camera"
    AlertType.POINT_TO_POINT_ZONE -> "Point-to-point camera"
    AlertType.MOBILE_APPROVED_SITE -> "Mobile camera site"
    AlertType.MOBILE_SCHEDULED -> "Mobile camera, scheduled"
    AlertType.TRAILER_SITE -> "Camera trailer site"
    AlertType.PHONE_DETECTION_CAMERA -> "Phone and seatbelt camera"
    AlertType.CRASH -> "Crash"
    AlertType.ROADWORKS -> "Roadworks"
    AlertType.FLOOD -> "Flooding"
    AlertType.FIRE -> "Fire"
    AlertType.CLOSURE -> "Road closed"
    AlertType.RBT_MARKER -> "RBT you marked"
}

/** OpenStreetMap's credit, as its licence asks, on the card of a camera read from it. */
private const val OSM_CREDIT = "© OpenStreetMap contributors, ODbL"

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/**
 * The card for a tapped marker: type, limit, source and last updated (and for an RBT marker, how long ago and when
 * it fades out). Pure, for tests.
 */
fun alertCardText(alert: Alert, now: Instant, zone: ZoneId): AlertCardText {
    val title = alertTypeName(alert.type) + if (alert.schoolZone) " · school zone" else ""
    val limit = alert.limitKmh?.let { "Limit $it km/h" } ?: "Limit not in the list; check the signs"
    if (alert.source == AlertSource.YOU) {
        val seen = alert.validity.from ?: alert.fetchedAt
        val until = alert.validity.until
        return AlertCardText(
            title = title,
            place = "Marked ${agoText(Duration.between(seen, now))}",
            limit = until?.let { "Fades out by ${TIME.format(it.atZone(zone)).lowercase(Locale.ENGLISH)}" }.orEmpty(),
            source = "Yours, kept on this phone only",
            updated = "",
        )
    }
    val state = alert.source.state
    // A camera read from OpenStreetMap (SA's fixed cameras) is credited to OpenStreetMap, not the state's own lists.
    val credit = if (alert.licence == Licence.ODBL) OSM_CREDIT
    else state?.let { CameraFeeds.forState(it).credit }?.takeIf { it.isNotEmpty() } ?: alert.licence.name
    return AlertCardText(
        title = title,
        place = alert.label,
        limit = limit,
        source = listOfNotNull(state?.code, credit).joinToString(" · "),
        updated = "List updated ${DATE.format(alert.fetchedAt.atZone(zone))}",
    )
}

/** "just now", "25 min ago", "2 h 5 min ago". */
private fun agoText(d: Duration): String {
    val minutes = d.toMinutes().coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes % 60 == 0L -> "${minutes / 60} h ago"
        else -> "${minutes / 60} h ${minutes % 60} min ago"
    }
}

/**
 * Shows a small card when a Driving marker on the map is tapped; a tap elsewhere on the map closes it. Drawn by Home
 * over the map, under the status bar.
 */
@Composable
fun DrivingAlertCardHost(map: MapController) {
    val context = LocalContext.current
    val driving = remember { DrivingData.get(context) }
    val snapshot by driving.cameras.data.collectAsState(initial = DrivingDataSnapshot.EMPTY)
    val markers by driving.rbtMarkers.markers.collectAsState()
    var tapped by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(map) {
        map.events.collect { event ->
            tapped = (event as? MapEvent.AlertTap)?.alertId
        }
    }
    val alert = tapped?.let { id -> markers.firstOrNull { it.id == id } ?: snapshot.alerts.firstOrNull { it.id == id } } ?: return
    val top = max(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp, 104.dp)
    Box(Modifier.fillMaxSize()) {
        AlertCard(
            alertCardText(alert, Instant.now(), ZoneId.systemDefault()),
            rbt = alert.type == AlertType.RBT_MARKER,
            onClose = { tapped = null },
            onRemove = { driving.rbtMarkers.remove(alert.id); tapped = null },
            modifier = Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, top = top),
        )
    }
}

@Composable
private fun AlertCard(text: AlertCardText, rbt: Boolean, onClose: () -> Unit, onRemove: () -> Unit, modifier: Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.fillMaxWidth().floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (rbt) Tile(MoreIcons.Flag, fill = ListColours.Violet.copy(alpha = 0.18f), tint = ListColours.Violet)
        else Tile(MoreIcons.Camera, fill = c.accent.copy(alpha = 0.16f), tint = c.accentIcon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text.title, style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
            if (text.place.isNotEmpty()) Text(text.place, style = M.type.small.copy(fontSize = 13.sp, lineHeight = 17.sp, color = c.ink), maxLines = 2)
            if (text.limit.isNotEmpty()) Text(text.limit, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp))
            Text(text.source, style = M.type.fine.copy(fontSize = 11.sp, lineHeight = 14.sp), modifier = Modifier.padding(top = 2.dp))
            if (text.updated.isNotEmpty()) Text(text.updated, style = M.type.fine.copy(fontSize = 11.sp, lineHeight = 14.sp))
            if (rbt) {
                Tag("Remove", fill = c.surface2, ink = c.ink, modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onRemove))
            }
        }
        Box(
            Modifier.size(30.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MoreIcons.Close, "Close", tint = c.ink, modifier = Modifier.size(15.dp))
        }
    }
}
