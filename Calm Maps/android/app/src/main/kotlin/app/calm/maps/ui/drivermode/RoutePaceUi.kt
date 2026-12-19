package app.calm.maps.ui.drivermode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.core.drivermode.ShownCall
import app.calm.maps.drivermode.DriverModeText
import app.calm.maps.drivermode.RoutePacing
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M

/**
 * Pace notes on a road route (ADR 0009 amendment 2026-12-19; mockup "13 · Pace notes on a route"): the switch the
 * route preview and the navigation screen show, the pill under the turn card with the next call, and the one-time
 * road note.
 */

/** Whether pace notes are on, and the switch that turns them on and off (showing the road note the first time). */
class PaceSwitch internal constructor(val on: Boolean, val toggle: () -> Unit)

/**
 * The pace notes switch for a screen: on the first switch-on ever, the road note shows (once; it doesn't block).
 * [onSwitchedOn] runs after each switch-on, note or not.
 */
@Composable
fun rememberPaceSwitch(onSwitchedOn: () -> Unit = {}): PaceSwitch {
    val context = LocalContext.current
    val on by RoutePacing.on.collectAsState()
    var noting by remember { mutableStateOf(false) }
    if (noting) {
        RoadPaceNoteDialog {
            RoutePacing.markRoadNoteSeen(context)
            noting = false
        }
    }
    return PaceSwitch(on) {
        val next = !RoutePacing.on.value
        RoutePacing.set(next)
        if (next) {
            if (!RoutePacing.roadNoteSeen(context)) noting = true
            onSwitchedOn()
        }
    }
}

/** The switch as a button: the wheel, peach when on. Floating on the map it has a shadow; in a sheet, [floating] off. */
@Composable
fun PaceNotesButton(on: Boolean, onClick: () -> Unit, size: Dp = 50.dp, corner: Dp = 16.dp, floating: Boolean = true, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(corner)
    Box(
        modifier.size(size).then(if (floating) Modifier.floatShadow(shape, c.shadow) else Modifier).background(if (on) c.accent else c.surface, shape)
            .border(1.dp, if (on) c.accent else c.hairline, shape).clip(shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(DriverModeIcons.Wheel, if (on) "Pace notes off" else "Pace notes on", tint = if (on) c.accentInk else c.ink, modifier = Modifier.size(22.dp))
    }
}

/** Under the turn card while pace notes are on: the next call, how far, and the one after it. */
@Composable
fun PaceCallPill(next: List<ShownCall>, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(19.dp)
    Row(
        modifier.height(38.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(DriverModeIcons.Wheel, null, tint = c.accentIcon, modifier = Modifier.size(18.dp))
        // The call comes first and keeps its words; the one after gives way when space is short.
        val first = next.firstOrNull()
        if (first == null) {
            Text("Pace notes on", style = pillText(c.ink), maxLines = 1)
            return@Row
        }
        Text(first.text, style = pillText(c.ink).copy(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(DriverModeText.distance(first.distanceMetres), style = pillText(c.ink2), maxLines = 1)
        next.getOrNull(1)?.let { then ->
            Text("\u00B7 then ${then.text}", style = pillText(c.ink2), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
    }
}

/** The one-time note for pace notes on public roads: they describe the road, not a safe speed. */
@Composable
fun RoadPaceNoteDialog(onOk: () -> Unit) {
    val c = M.colors
    AlertDialog(
        onDismissRequest = onOk,
        containerColor = c.surface,
        icon = { Icon(DriverModeIcons.Wheel, null, tint = c.accentIcon, modifier = Modifier.size(26.dp)) },
        title = {
            Text("Pace notes on the road", style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = c.ink))
        },
        text = {
            Text(
                "Calls describe the road's shape, not a safe speed. Keep to the limits; the speed ring and camera alerts carry on as usual.",
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp, color = c.ink2),
            )
        },
        confirmButton = {
            TextButton(onClick = onOk) { Text("Got it", style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = c.accent)) }
        },
    )
}

private fun pillText(colour: androidx.compose.ui.graphics.Color) =
    TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = colour)
