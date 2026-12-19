package app.calm.maps.ui.layers

import app.calm.maps.ui.theme.CalmIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.driving.DrivingDataSnapshot
import app.calm.maps.data.driving.StateDrivingStatus
import app.calm.maps.ui.components.Tag
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.theme.M
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "VIC, NSW · updated 19 Dec 2026", "VIC · out of date", or "VIC · not downloaded yet": the Layers row's summary. */
fun drivingDataSummary(snapshot: DrivingDataSnapshot, zone: ZoneId): String {
    val on = snapshot.states.filter { it.enabled }
    if (on.isEmpty()) return "No states turned on"
    val codes = on.joinToString(", ") { it.state.code }
    val latest = on.mapNotNull { it.lastUpdated }.maxOrNull()
    return when {
        on.any { it.updating } -> "$codes · updating…"
        on.any { it.stale } -> "$codes · out of date"
        latest == null -> "$codes · not downloaded yet"
        else -> "$codes · updated ${DAY.format(latest.atZone(zone))}"
    }
}

/** The status line under a state: when its lists were updated, or why they weren't. */
fun stateStatusLine(status: StateDrivingStatus, zone: ZoneId): String {
    if (status.source.feeds.isEmpty()) return "No list the phone can read"
    val updated = status.lastUpdated?.let { "Updated ${DAY.format(it.atZone(zone))}" } ?: "Not downloaded yet"
    val counts = if (status.alertCount > 0) " · ${String.format(java.util.Locale.ENGLISH, "%,d", status.alertCount)} sites" else ""
    return when {
        status.updating -> "Updating…"
        status.stale -> "$updated · ${status.error ?: "last update failed"}"
        else -> updated + counts
    }
}

private fun count(n: Int) = String.format(java.util.Locale.ENGLISH, "%,d", n)
private fun sites(n: Int) = "${count(n)} mobile site${if (n == 1) "" else "s"}"

/**
 * The Mobile camera hotspots row in Layers: "1,204 mobile sites shown · 884 need a city download", or null when the
 * lists have no street-and-suburb sites (the row's own description shows instead).
 */
fun hotspotCountLine(shown: Int, needDownload: Int): String? = when {
    shown <= 0 && needDownload <= 0 -> null
    needDownload <= 0 -> "${sites(shown)} shown"
    else -> "${sites(shown)} shown · ${count(needDownload)} need${if (needDownload == 1) "s" else ""} a city download"
}

/**
 * What Driving data says is off the map: "412 mobile sites need a city download to show · 37 aren't on the
 * downloaded map" (a suburb that is downloaded but has no street of that name, or a row with no suburb), or null
 * when every site is drawn.
 */
fun unmatchedLine(needDownload: Int, notFound: Int): String? {
    val parts = buildList {
        if (needDownload > 0) add("${sites(needDownload)} need${if (needDownload == 1) "s" else ""} a city download to show")
        if (notFound > 0) {
            val verb = if (notFound == 1) "isn't" else "aren't"
            add(if (isEmpty()) "${sites(notFound)} $verb on the downloaded map" else "${count(notFound)} $verb on the downloaded map")
        }
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

/**
 * "Driving data", reached from the Layers sheet: per state, whether its camera lists are downloaded and shown,
 * when they were last updated, whether they're out of date, Update now, and the source and licence. Not in the
 * mockups; drawn in the Layers sheet's style.
 */
@Composable
fun DrivingDataContent(
    snapshot: DrivingDataSnapshot,
    visibleHeight: Dp,
    onBack: () -> Unit,
    onStateEnabled: (AuState, Boolean) -> Unit,
    onUpdateNow: (AuState) -> Unit,
    mobileSiteAlerts: Boolean = true,
    onMobileSiteAlerts: (Boolean) -> Unit = {},
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val c = M.colors
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxWidth().height((visibleHeight - 15.dp).coerceAtLeast(0.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(CalmIcons.Chevron, "Back to layers", tint = c.ink, modifier = Modifier.size(18.dp).rotate(180f))
                }
                Column {
                    Text("LAYERS", style = M.type.eyebrow)
                    Text("Driving data", style = M.type.title.copy(fontSize = 24.sp, lineHeight = 27.sp))
                }
            }
            Text(
                "Camera lists the states publish, downloaded by this phone and checked once a day. Turn on the states " +
                    "you drive in. If a download fails, the last good copy stays and is marked out of date.",
                style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 6.dp),
            )
            unmatchedLine(snapshot.needDownloadCount, snapshot.notFoundCount)?.let {
                Text(it, style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp, color = c.ink),
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 6.dp))
            }
            MobileAlertsRow(mobileSiteAlerts, onMobileSiteAlerts)
            for (status in snapshot.states) {
                StateRow(status, zone, onStateEnabled, onUpdateNow)
            }
            Spacer(Modifier.height(40.dp + navBottom))
        }
    }
}

/** The user's switch for whether mobile camera sites raise the "Camera 400 m" chip while driving. */
@Composable
private fun MobileAlertsRow(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Alert for mobile cameras", style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
            Text(
                if (on) "Mobile sites on your route raise the camera chip, like fixed cameras"
                else "Mobile sites show on the map only; fixed cameras still alert",
                style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Toggle(on = on, onChange = onChange)
    }
}

@Composable
private fun StateRow(
    status: StateDrivingStatus,
    zone: ZoneId,
    onStateEnabled: (AuState, Boolean) -> Unit,
    onUpdateNow: (AuState) -> Unit,
) {
    val c = M.colors
    val readable = status.source.feeds.isNotEmpty()
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(status.state.fullName, style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
                    if (status.stale && status.enabled) Tag("Out of date", fill = c.accent.copy(alpha = 0.16f), ink = c.accentIcon)
                    if (status.source.personalUseOnly) Tag("Personal use")
                }
                Text(stateStatusLine(status, zone), style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                    modifier = Modifier.padding(top = 2.dp))
            }
            if (readable && status.enabled) {
                val shape = RoundedCornerShape(15.dp)
                Box(
                    Modifier.height(30.dp).border(1.dp, c.hairline, shape).clip(shape)
                        .clickable(enabled = !status.updating) { onUpdateNow(status.state) }.padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (status.updating) "Updating" else "Update now", style = M.type.chip.copy(fontSize = 12.5.sp))
                }
            }
            Toggle(on = status.enabled && readable, onChange = { onStateEnabled(status.state, it) }, enabled = readable)
        }
        val lines = listOfNotNull(
            status.source.credit.takeIf { it.isNotEmpty() }?.let { "Source: $it" },
            status.source.feeds.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name },
            status.source.note.takeIf { it.isNotEmpty() },
        )
        for (line in lines) {
            Text(line, style = M.type.fine.copy(fontSize = 11.sp, lineHeight = 14.sp), modifier = Modifier.padding(top = 3.dp))
        }
    }
}
