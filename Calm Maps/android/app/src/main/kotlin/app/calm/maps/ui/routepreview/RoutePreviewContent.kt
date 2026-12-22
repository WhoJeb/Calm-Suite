package app.calm.maps.ui.routepreview

import androidx.compose.foundation.background
import app.calm.maps.ui.theme.CalmShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.data.routing.RouteChoice
import app.calm.maps.data.routing.formatMinutes
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.OutlinedButton
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.components.SheetState
import app.calm.maps.ui.components.Tag
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.drivermode.PaceNotesButton
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Mockup 05's sheet top sits at 500 of the 892dp phone. */
internal const val ROUTE_SHEET_FRACTION = 392f / 892f

/**
 * Mockup 05 drawn from plain state, so previews and the screen share it. Sizes, colours and type are the mockup's CSS
 * (`#s-route`): the stops card, the travel-mode chips, and the sheet with the route rows, avoid chips, Later and Start.
 */
@Composable
internal fun RoutePreviewContent(
    stops: List<StopRow>,
    mode: TravelMode,
    modeMinutes: Map<TravelMode, Int>,
    avoid: Set<Avoid>,
    choices: List<RouteChoice>,
    selected: Int,
    departAt: LocalDateTime?,
    loading: Boolean,
    error: String?,
    is24h: Boolean,
    sheet: SheetState,
    actions: RoutePreviewActions,
    save: SaveState? = null,
    offline: Boolean = false,
    /** Pace notes on or off, for a drive; null hides the switch. */
    paceNotes: Boolean? = null,
    /** Why there's no route yet (no fix, location off), with Allow and "Choose a start"; null once it can be routed. */
    startNote: StartNote? = null,
    onSheetHeight: (Dp) -> Unit = {},
    onTopHeight: (Dp) -> Unit = {},
) {
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        TopScrim(height = 240.dp)

        // The stops card and the mode chips (`.float` at top 46, left and right 12).
        Column(
            Modifier.fillMaxWidth()
                .onSizeChanged { onTopHeight(with(density) { it.height.toDp() }) }
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 6.dp),
        ) {
            StopsCard(stops, actions)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((m, icon) in listOf(TravelMode.DRIVING to RoutePreviewIcons.Car, TravelMode.WALKING to RoutePreviewIcons.Walk, TravelMode.CYCLING to RoutePreviewIcons.Bike)) {
                    ModeChip(icon, modeMinutes[m]?.let(::formatMinutes) ?: "–", on = m == mode, onClick = { actions.onMode(m) })
                }
                ModeChip(RoutePreviewIcons.Plus, "Stop", on = false, onClick = actions.onAddStop)
            }
        }

        CalmBottomSheet(sheet, halfFraction = ROUTE_SHEET_FRACTION, onVisibleHeight = onSheetHeight) {
            RouteSheet(mode, avoid, choices, selected, departAt, loading, error, is24h, save, offline, paceNotes, startNote, actions)
        }
    }
}

// ---------------------------------------------------------------- stops card

private val ROW_HEIGHT = 38.dp

/** Rows with a leg line under the name (trips of several stops; not in the mockup, which has one stop). */
private val LEG_ROW_HEIGHT = 48.dp

@Composable
private fun StopsCard(stops: List<StopRow>, actions: RoutePreviewActions) {
    val c = M.colors
    val shape = CalmShape(24.dp)
    Row(
        Modifier.fillMaxWidth().floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // `.btn-round` with no border or fill.
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = actions.onBack), contentAlignment = Alignment.Center) {
            Icon(RoutePreviewIcons.Back, "Back", tint = c.ink, modifier = Modifier.size(22.dp))
        }
        StopList(stops, actions, Modifier.weight(1f))
        Box(
            Modifier.size(38.dp).clip(CircleShape).background(c.surface2).clickable(onClick = actions.onReverse),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RoutePreviewIcons.Swap, "Reverse the trip", tint = c.ink, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * The stops, start first. Long-press a row and drag it to reorder; with three or more, each stop can be removed. On a
 * trip of several stops each row also says how far the stop is from the one before, and how long it takes.
 */
@Composable
private fun StopList(stops: List<StopRow>, actions: RoutePreviewActions, modifier: Modifier) {
    val c = M.colors
    val rowHeight = if (stops.any { it.legLine != null }) LEG_ROW_HEIGHT else ROW_HEIGHT
    val pitch = with(LocalDensity.current) { (rowHeight + 1.dp).toPx() }
    var dragging by remember { mutableIntStateOf(-1) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val currentStops by rememberUpdatedState(stops)
    val onMove by rememberUpdatedState(actions.onMoveStop)
    Column(modifier) {
        stops.forEachIndexed { i, stop ->
            if (i > 0) Box(Modifier.padding(start = 22.dp).fillMaxWidth().height(1.dp).background(c.hairline))
            val isDragged = i == dragging
            Row(
                Modifier.fillMaxWidth().height(rowHeight)
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) dragY else 0f }
                    .then(if (isDragged) Modifier.background(c.surface2, CalmShape(10.dp)) else Modifier)
                    .pointerInput(i, stops.size) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragging = i; dragY = 0f },
                            onDrag = { change, amount -> change.consume(); dragY += amount.y },
                            onDragEnd = {
                                val to = (i + (dragY / pitch).roundToInt()).coerceIn(0, currentStops.lastIndex)
                                dragging = -1
                                dragY = 0f
                                if (to != i) onMove(i, to)
                            },
                            onDragCancel = { dragging = -1; dragY = 0f },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StopMarker(stop, last = i == stops.lastIndex)
                Column(Modifier.weight(1f)) {
                    Text(
                        stop.name,
                        style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = c.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    stop.legLine?.let { leg ->
                        Text(
                            leg,
                            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 15.sp, color = c.ink2),
                            maxLines = 1,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                }
                if (stops.size > 2 && !stop.here) {
                    Box(Modifier.size(28.dp).clip(CircleShape).clickable { actions.onRemoveStop(i) }, contentAlignment = Alignment.Center) {
                        Icon(RoutePreviewIcons.Close, "Remove ${stop.name}", tint = c.ink2, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StopMarker(stop: StopRow, last: Boolean) {
    val c = M.colors
    when {
        // `.dot` in teal with `box-shadow: 0 0 0 3px rgba(157,220,222,.25)`.
        stop.here -> Box(
            Modifier.size(10.dp)
                .drawBehind { drawCircle(c.teal.copy(alpha = 0.25f), radius = size.minDimension / 2 + 3.dp.toPx()) }
                .background(c.teal, CircleShape),
        )
        // `.i.xs` pin in peach, nudged 2dp left.
        last -> Icon(RoutePreviewIcons.Pin, null, tint = c.accent, modifier = Modifier.offset(x = (-2).dp).size(15.dp))
        // Not in the mockup (it has one stop): a hollow dot for stops along the way.
        else -> Box(Modifier.size(10.dp).border(2.dp, c.ink2, CircleShape))
    }
}

/** `.chip` with a `.i.s` (18dp) icon: peach when on, else surface with the float shadow. */
@Composable
private fun ModeChip(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(17.dp)
    val ink = if (on) c.accentInk else c.ink
    Row(
        Modifier.height(34.dp).floatShadow(shape, c.shadow).background(if (on) c.accent else c.surface, shape)
            .border(1.dp, if (on) c.accent else c.hairline, shape).clip(shape).clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(18.dp))
        Text(label, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ink), maxLines = 1)
    }
}

// ---------------------------------------------------------------- sheet

/** Not in the mockup: no route yet, and why. A line of text, then Allow and "Choose a start" where they apply. */
@Composable
private fun StartNoteRows(note: StartNote, actions: RoutePreviewActions) {
    val c = M.colors
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 6.dp)) {
        Text(note.text, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 18.sp, color = c.ink))
        if (note.allow || note.choose) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (note.allow) OutlinedButton("Allow", actions.onAllowLocation, icon = CalmIcons.Locate)
                if (note.choose) OutlinedButton("Choose a start", actions.onChooseStart, icon = CalmIcons.Search)
            }
        }
    }
}

@Composable
private fun RouteSheet(
    mode: TravelMode,
    avoid: Set<Avoid>,
    choices: List<RouteChoice>,
    selected: Int,
    departAt: LocalDateTime?,
    loading: Boolean,
    error: String?,
    is24h: Boolean,
    save: SaveState?,
    offline: Boolean,
    paceNotes: Boolean?,
    startNote: StartNote?,
    actions: RoutePreviewActions,
) {
    val c = M.colors
    val time = remember(is24h) { DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm") }
    val muted13 = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 13.sp, color = c.ink2)

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when {
                startNote != null -> startNote.label
                loading && choices.isEmpty() -> "Finding routes"
                choices.size == 1 -> "1 route"
                else -> "${choices.size} routes"
            }
            // `.label`, with the search screen's note style after it when the route came from the phone itself.
            val labelStyle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.14.em, color = c.ink2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label.uppercase(), style = labelStyle, maxLines = 1)
                if (offline && choices.isNotEmpty()) {
                    Text(
                        " · offline route",
                        style = labelStyle.copy(letterSpacing = 0.06.em, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                }
            }
        }
        // A row of their own that scrolls: three chips don't fit beside the count.
        if (mode == TravelMode.DRIVING) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AvoidChip(RoutePreviewIcons.RightTurn, "Avoid right turns", Avoid.RIGHT_TURNS in avoid) { actions.onToggleAvoid(Avoid.RIGHT_TURNS) }
                AvoidChip(RoutePreviewIcons.Toll, "Avoid tolls", Avoid.TOLLS in avoid) { actions.onToggleAvoid(Avoid.TOLLS) }
                AvoidChip(RoutePreviewIcons.Motorway, "Avoid motorways", Avoid.MOTORWAYS in avoid) { actions.onToggleAvoid(Avoid.MOTORWAYS) }
            }
        }

        if (startNote != null) StartNoteRows(startNote, actions)
        if (error != null && choices.isEmpty() && !loading) {
            Text(
                buildAnnotatedString {
                    append(error)
                    withStyle(SpanStyle(color = c.ink2)) { append("  Tap to try again.") }
                },
                style = muted13.copy(color = c.ink),
                modifier = Modifier.fillMaxWidth().clickable(onClick = actions.onRetry).padding(horizontal = 28.dp, vertical = 16.dp),
            )
        }
        choices.forEachIndexed { i, choice ->
            val modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = if (i == 0) 6.dp else 0.dp)
            if (i == selected) {
                SelectedRow(choice, time, muted13, modifier) { actions.onSelect(i) }
            } else {
                OtherRow(choice, time, muted13, divider = i < choices.lastIndex && i + 1 != selected, modifier) { actions.onSelect(i) }
            }
        }

        if (save != null && choices.isNotEmpty()) SaveTripRow(save, actions.onSave)

        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // `.btn-out` at 54dp: Later, or the departure time once one is set.
            val outline = CalmShape(27.dp)
            Row(
                Modifier.height(54.dp).border(1.dp, c.hairline, outline).clip(outline).clickable(onClick = actions.onLater)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(RoutePreviewIcons.Clock, null, tint = c.accent, modifier = Modifier.size(18.dp))
                Text(
                    departAt?.let { "Leave ${it.format(time)}" } ?: "Later",
                    style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, color = c.ink),
                    maxLines = 1,
                )
            }
            // Pace notes, round like Later (mockup 13).
            if (paceNotes != null) PaceNotesButton(paceNotes, actions.onPaceNotes, size = 54.dp, corner = 27.dp, floating = false)
            // `.btn-primary` at 54dp, 17sp.
            val pill = CalmShape(27.dp)
            val ready = choices.isNotEmpty()
            Row(
                Modifier.weight(1f).height(54.dp).alpha(if (ready) 1f else 0.5f).background(c.accent, pill).clip(pill)
                    .combinedClickable(enabled = ready, onClick = actions.onStart, onLongClick = actions.onStartDemo),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
            ) {
                Icon(RoutePreviewIcons.Locate, null, tint = c.accentInk, modifier = Modifier.size(22.dp))
                Text(
                    "Start",
                    style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, letterSpacing = (-0.01).em, color = c.accentInk),
                )
            }
        }
    }
}

/**
 * Not in the mockup (it has one stop): under the one route of a trip of several stops, "Save trip" in peach, like
 * search's "Show all" link; once saved, "Saved as Sunday run" with a check.
 */
@Composable
private fun SaveTripRow(save: SaveState, onSave: () -> Unit) {
    val c = M.colors
    val saved = save.savedAs
    Row(
        Modifier.fillMaxWidth().clickable(enabled = saved == null, onClick = onSave).padding(horizontal = 28.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (saved == null) RoutePreviewIcons.Plus else RoutePreviewIcons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(
            if (saved == null) "Save trip" else "Saved as $saved",
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 17.sp, color = if (saved == null) c.accent else c.ink2),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Save trip: a name, offered from the stops ("To Mum's via Servo"). Not in the mockup. */
@Composable
internal fun SaveTripDialog(name: String, onName: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    val c = M.colors
    val buttonText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    val shape = CalmShape(16.dp)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text("Save trip", style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = c.ink))
        },
        text = {
            BasicTextField(
                value = name,
                onValueChange = onName,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave() }),
                modifier = Modifier.fillMaxWidth().background(c.surface2, shape).border(1.dp, c.accent, shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = onSave, enabled = name.isNotBlank()) { Text("Save", style = buttonText.copy(color = c.accent)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", style = buttonText.copy(color = c.ink2)) }
        },
    )
}

/** `.chip` at 30dp, 12sp: off is outlined with a peach icon; on is peach with a check. */
@Composable
private fun AvoidChip(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(15.dp)
    val ink = if (on) c.accentInk else c.ink
    Row(
        Modifier.height(30.dp).background(if (on) c.accent else Color.Transparent, shape).border(1.dp, if (on) c.accent else c.hairline, shape)
            .clip(shape).clickable(onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(if (on) RoutePreviewIcons.Check else icon, null, tint = if (on) ink else c.accent, modifier = Modifier.size(15.dp))
        Text(label, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = ink), maxLines = 1)
    }
}

/** The chosen route: peach outline on a 7% peach wash, the time large, "Arrive" and the time on the right. */
@Composable
private fun SelectedRow(choice: RouteChoice, time: DateTimeFormatter, muted: TextStyle, modifier: Modifier, onClick: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(18.dp)
    Row(
        modifier.fillMaxWidth().background(c.accent.copy(alpha = 0.07f), shape).border(1.5.dp, c.accent, shape).clip(shape)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // `align-items: baseline`: the tag sits on the time's baseline.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    formatMinutes(choice.minutes),
                    style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = (-0.03).em, color = c.ink),
                    modifier = Modifier.alignByBaseline(),
                )
                if (choice.fastest) Tag("Fastest", Modifier.alignByBaseline(), fill = c.accent, ink = c.accentInk)
            }
            Text(detailLine(choice, boldVia = true), style = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("Arrive", style = muted)
            Text(
                choice.arrival.format(time),
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = c.ink),
            )
        }
    }
}

/** Another route: smaller time with the "+1" extra minutes, a hairline under it. */
@Composable
private fun OtherRow(choice: RouteChoice, time: DateTimeFormatter, muted: TextStyle, divider: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = M.colors
    Column(modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = c.ink)) {
                            append(formatMinutes(choice.minutes))
                        }
                        if (choice.extraMinutes > 0) {
                            append(" ")
                            withStyle(muted.toSpanStyle()) { append("+${choice.extraMinutes}") }
                        }
                    },
                    style = muted,
                )
                Text(detailLine(choice, boldVia = false), style = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            Text(choice.arrival.format(time), style = muted)
        }
        if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(c.hairline))
    }
}

/**
 * "1.2 km · via King St · fewest turns". The mockup's "light traffic" is dropped: Calm Maps shows typical times and
 * never claims to know the traffic (ADR 0004).
 */
@Composable
private fun detailLine(choice: RouteChoice, boldVia: Boolean) = buildAnnotatedString {
    val c = M.colors
    append(choice.distance)
    choice.via?.let { via ->
        append(" · via ")
        if (boldVia) withStyle(SpanStyle(color = c.ink, fontWeight = FontWeight.SemiBold)) { append(via) } else append(via)
    }
    when {
        choice.fewerRightTurns == 1 -> append(" · 1 fewer right turn")
        choice.fewerRightTurns > 1 -> append(" · ${choice.fewerRightTurns} fewer right turns")
        choice.fewestTurns -> append(" · fewest turns")
    }
}

/** Depart at: a time today (or tomorrow, if it has passed), or back to leaving now. Not in the mockup. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DepartAtDialog(
    initial: LocalDateTime,
    is24h: Boolean,
    onLeaveNow: () -> Unit,
    onPick: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = M.colors
    val picker = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = is24h)
    val buttonText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        title = {
            Text("Leave at", style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = c.ink))
        },
        text = { TimePicker(picker) },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(picker.hour, picker.minute)) }) { Text("Set", style = buttonText.copy(color = c.accent)) }
        },
        dismissButton = {
            TextButton(onClick = onLeaveNow) { Text("Leave now", style = buttonText.copy(color = c.ink2)) }
        },
    )
}
