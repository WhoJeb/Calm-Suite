package app.calm.maps.ui.layers

import app.calm.maps.ui.theme.CalmIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.core.driving.HotspotWindow
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.HomeState
import app.calm.maps.core.geo.HomeStateSource
import app.calm.maps.data.driving.DrivingDataSnapshot
import app.calm.maps.data.driving.StateDrivingStatus
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.Tag
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.theme.M
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** [items] with the home state's first and the rest in their usual order (Polish 9); unchanged with no home state. */
fun <T> homeFirst(items: List<T>, home: AuState?, stateOf: (T) -> AuState): List<T> =
    if (home == null) items else items.sortedBy { if (stateOf(it) == home) 0 else 1 }

/** The home state row's title: "Home state: South Australia", or "Home state: not known yet". */
fun homeStateTitle(home: HomeState?): String = "Home state: ${home?.state?.fullName ?: "not known yet"}"

/** Under the home state row: where it came from, in plain words. */
fun homeStateSource(home: HomeState?): String = when (home?.source) {
    null -> "Set Home, or tap Change"
    HomeStateSource.CHOSEN -> "Your choice"
    HomeStateSource.HOME_PLACE -> "From Home's address"
    HomeStateSource.PHONE -> "From where the phone was"
    HomeStateSource.DOWNLOADS -> "From your downloaded cities"
}

/** "VIC, NSW · updated 19 Dec 2026", "VIC · out of date", or "VIC · not downloaded yet": the Layers row's summary. */
fun drivingDataSummary(snapshot: DrivingDataSnapshot, zone: ZoneId, home: AuState? = null): String {
    val on = homeFirst(snapshot.states.filter { it.enabled }, home) { it.state }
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
 * lists have no street-and-suburb sites (the row's own description shows instead). Where usage data is known (SA) it
 * counts the sites used in the hotspot [window] ("312 mobile sites used in the last 12 months"), and says that sites
 * from approved-only lists ([zoomedInOnly] of [shown]) show only when zoomed in.
 */
fun hotspotCountLine(
    shown: Int,
    needDownload: Int,
    usedShown: Int = 0,
    zoomedInOnly: Int = 0,
    window: HotspotWindow? = null,
): String? {
    if (shown <= 0 && needDownload <= 0 && window == null) return null
    val parts = buildList {
        when {
            window != null -> {
                add("${sites(usedShown)} used in the last ${window.words}")
                if (zoomedInOnly > 0) add("${count(zoomedInOnly)} approved, shown zoomed in")
            }
            zoomedInOnly > 0 && zoomedInOnly == shown -> add("${sites(shown)} shown when zoomed in")
            else -> add("${sites(shown)} shown")
        }
        if (needDownload > 0) add("${count(needDownload)} need${if (needDownload == 1) "s" else ""} a city download")
    }
    return parts.joinToString(" · ")
}

/** Under a state whose mobile list is approved sites only (VIC, NSW, QLD, ACT). */
const val APPROVED_ONLY_LINE = "Approved sites only; shown when zoomed in"

/** The window setting's title: "Hotspots: cameras used in the last 12 months". */
fun hotspotWindowTitle(window: HotspotWindow): String = "Hotspots: cameras used in the last ${window.words}"

/** Under a state with usage data: "1,173 SA sites used in the last 12 months · data up to 30 Nov 2026". */
fun hotspotUsageLine(stateCode: String, sitesUsed: Int, window: HotspotWindow, latestDay: LocalDate?): String =
    if (latestDay == null) {
        "Where cameras were used downloads on Wi-Fi; until then $stateCode's approved sites show when zoomed in"
    } else {
        "${count(sitesUsed)} $stateCode site${if (sitesUsed == 1) "" else "s"} used in the last ${window.words} · data up to ${DAY.format(latestDay)}"
    }

/** Why the window ends at the newest data rather than today. */
fun hotspotWindowNote(latestDay: LocalDate): String =
    "Counted back from ${SHORT_DAY.format(latestDay)}, the newest data, not from today: fines are published weeks after each month ends."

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
    hotspotWindow: HotspotWindow = HotspotWindow.DEFAULT,
    onHotspotWindow: (HotspotWindow) -> Unit = {},
    showAllApproved: Boolean = false,
    onShowAllApproved: (Boolean) -> Unit = {},
    cameraChime: Boolean = true,
    onCameraChime: (Boolean) -> Unit = {},
    spokenCameraAlerts: Boolean = false,
    onSpokenCameraAlerts: (Boolean) -> Unit = {},
    homeState: HomeState? = null,
    onChooseHomeState: (AuState?) -> Unit = {},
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
            HomeStateRow(homeState, onChooseHomeState)
            unmatchedLine(snapshot.needDownloadCount, snapshot.notFoundCount)?.let {
                Text(it, style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp, color = c.ink),
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, bottom = 6.dp))
            }
            MobileAlertsRow(mobileSiteAlerts, onMobileSiteAlerts)
            SwitchRow(
                title = "Chime for cameras",
                sub = if (cameraChime) "A soft chime when a camera chip appears" else "Camera chips show without a sound",
                on = cameraChime,
                onChange = onCameraChime,
            )
            SwitchRow(
                title = "Say cameras out loud",
                sub = if (spokenCameraAlerts) "The voice says \u201cCamera ahead, 60\u201d" else "The voice stays quiet about cameras",
                on = spokenCameraAlerts,
                onChange = onSpokenCameraAlerts,
            )
            HotspotWindowRow(snapshot, hotspotWindow, onHotspotWindow)
            ShowAllApprovedRow(showAllApproved, onShowAllApproved)
            for (status in homeFirst(snapshot.states, homeState?.state) { it.state }) {
                StateRow(status, zone, onStateEnabled, onUpdateNow)
            }
            Spacer(Modifier.height(40.dp + navBottom))
        }
    }
}

/**
 * "Home state: South Australia · Change" (ADR 0008 amendment 2026-12-20 (4)): which state's addresses the app offers
 * and whose cameras come on first. Change shows the states as chips, plus "Work it out" to go back to the automatic
 * order (ADR 0005 amendment 2026-12-20 (2)).
 */
@Composable
private fun HomeStateRow(home: HomeState?, onChoose: (AuState?) -> Unit) {
    val c = M.colors
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(homeStateTitle(home), style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
                Text(homeStateSource(home), style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp), modifier = Modifier.padding(top = 2.dp))
            }
            val shape = RoundedCornerShape(15.dp)
            Box(
                Modifier.height(30.dp).border(1.dp, c.hairline, shape).clip(shape).clickable { open = !open }.padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (open) "Done" else "Change", style = M.type.chip.copy(fontSize = 12.5.sp))
            }
        }
        if (open) {
            val chosen = home?.state?.takeIf { home.source == HomeStateSource.CHOSEN }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Chip("Work it out", style = if (chosen == null) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onChoose(null) })
                for (state in AuState.entries) {
                    Chip(state.code, style = if (state == chosen) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onChoose(state) })
                }
            }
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

/** A plain setting: a bold title, a line saying what it does now, and a switch. */
@Composable
private fun SwitchRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
            Text(sub, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp), modifier = Modifier.padding(top = 2.dp))
        }
        Toggle(on = on, onChange = onChange)
    }
}

/**
 * "Hotspots: cameras used in the last …": the window chips, from 5 days to 24 months, and what they give where usage is
 * known. Changing it re-filters the cached data at once; nothing is downloaded.
 */
@Composable
private fun HotspotWindowRow(snapshot: DrivingDataSnapshot, window: HotspotWindow, onChange: (HotspotWindow) -> Unit) {
    val c = M.colors
    val withUsage = snapshot.states.filter { it.enabled && it.usage != null }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp)) {
        Text(
            hotspotWindowTitle(window),
            style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink),
            modifier = Modifier.padding(horizontal = 22.dp),
        )
        val lines = withUsage.map { s -> hotspotUsageLine(s.state.code, s.usage!!.sitesUsed, window, s.usage.latestDay) }
            .ifEmpty { listOf("Applies where a state says where cameras were used (SA). Elsewhere approved sites show when zoomed in.") }
        for (line in lines) {
            Text(line, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp), modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 2.dp))
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            for (option in HotspotWindow.entries) {
                Chip(option.chip, style = if (option == window) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onChange(option) })
            }
        }
        withUsage.mapNotNull { it.usage?.latestDay }.maxOrNull()?.let { latest ->
            Text(hotspotWindowNote(latest), style = M.type.fine.copy(fontSize = 11.sp, lineHeight = 14.sp),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 7.dp))
        }
    }
}

/** Brings back every approved site where usage is known, drawn faint; they never alert. */
@Composable
private fun ShowAllApprovedRow(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Show all approved sites", style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink))
            Text(
                if (on) "Sites not used in the window are drawn faint; they never alert"
                else "Only sites used in the window are shaded and alert",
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
        val hotspots = when {
            status.usage != null -> hotspotUsageLine(status.state.code, status.usage.sitesUsed, status.usage.window, status.usage.latestDay) +
                (status.usage.error?.takeIf { status.usage.stale }?.let { " · $it" } ?: "")
            status.approvedOnlyMobile -> APPROVED_ONLY_LINE
            else -> null
        }
        if (hotspots != null && readable) {
            Text(hotspots, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp), modifier = Modifier.padding(top = 3.dp))
        }
        val lines = listOfNotNull(
            status.source.credit.takeIf { it.isNotEmpty() }?.let { "Source: $it" },
            (status.source.feeds.map { it.name } + listOfNotNull(status.source.usage?.name)).takeIf { it.isNotEmpty() }?.joinToString(", "),
            status.source.note.takeIf { it.isNotEmpty() },
        )
        for (line in lines) {
            Text(line, style = M.type.fine.copy(fontSize = 11.sp, lineHeight = 14.sp), modifier = Modifier.padding(top = 3.dp))
        }
    }
}
