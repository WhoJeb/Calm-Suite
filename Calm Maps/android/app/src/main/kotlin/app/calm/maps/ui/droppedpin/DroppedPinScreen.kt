package app.calm.maps.ui.droppedpin

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calm.maps.core.links.ShareLink
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.search.LocalLocationProvider
import app.calm.maps.data.search.NearestAddress
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.SheetDefaults
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.SheetState
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.placecard.BackButton
import app.calm.maps.ui.placecard.OutlinedAction
import app.calm.maps.ui.placecard.SheetCloseButton
import app.calm.maps.ui.placecard.SmallPrimaryAction
import app.calm.maps.ui.placecard.launch
import app.calm.maps.ui.savedlists.ListPickerState
import app.calm.maps.ui.savedlists.SaveToListSheet
import app.calm.maps.ui.search.belowStatusBar
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mockup screen 04 ("04 · Dropped pin"): a long-press drops a peach pin, the map centres on it above a short card,
 * and the card names the nearest address straight away ("Near 14 Church St") with the suburb and the distance.
 *
 * The pin can be dragged: a touch target over it moves the pin and the address follows as it goes; letting go
 * re-centres on the new spot. Tapping the coordinates copies them. Directions opens the route preview to the pin
 * (and stores it, ADR 0006 decision 1); Share sends `ShareLink`'s text; Save opens the list picker and then the
 * saved place's card.
 *
 * The reverse lookup runs through [PlaceSearch.nearestAddress]: own places first, then (once the pin is still)
 * Photon's reverse lookup when online.
 */
@Composable
fun DroppedPinScreen(state: Screen.DroppedPin, navigator: Navigator) {
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val location = LocalLocationProvider.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val peach = M.colors.accent
    val engine = remember { PlaceSearch(container.search, container.localSearch, container.onlineSearch) }
    // Distances are from the user when known, else from where the map was when the pin dropped.
    val origin = remember { location.lastKnown() ?: map.camera.value.target }
    var pin by remember(state.point) { mutableStateOf(state.point) }
    var dragging by remember { mutableStateOf(false) }
    val nearest by produceState<NearestAddress?>(null, pin, dragging) {
        value = engine.nearestAddress(pin)
        // Online only once the pin is still, and after a moment, so a drag doesn't send a request per frame.
        if (value == null && !dragging) {
            delay(REVERSE_DEBOUNCE_MS)
            value = engine.nearestAddress(pin, useOnline = true)
        }
    }
    var picker by remember { mutableStateOf<ListPickerState?>(null) }
    val camera by map.camera.collectAsStateWithLifecycle()
    var sheetHeight by remember { mutableStateOf(SheetDefaults.PeekHeight) }
    val sheet = rememberSheetState(SheetHeight.PEEK, setOf(SheetHeight.PEEK, SheetHeight.HALF))

    LaunchedEffect(pin) { map.setPins(PinGroups.DROPPED, listOf(MapPin("dropped", pin, peach))) }
    LaunchedEffect(state.point) { map.moveTo(state.point) }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.DROPPED, emptyList()) } }

    val ui = DroppedPinUi.of(pin, nearest, origin)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The pin on screen: the padded centre (the map above the sheet) plus the pin's offset from the camera.
        val centreX = maxWidth / 2
        val centreY = (maxHeight - sheetHeight) / 2
        val (dx, dy) = PinProjection.offsetOf(pin, camera)
        val pinAt = DpOffset(centreX + dx.dp, centreY + dy.dp)
        val onScreen = pinAt.y > 0.dp && pinAt.y < maxHeight - sheetHeight && pinAt.x > 0.dp && pinAt.x < maxWidth

        DroppedPin(
            ui = ui,
            sheet = sheet,
            pinAt = pinAt.takeIf { onScreen },
            showHint = !dragging,
            dragHandle = {
                PinDragHandle(
                    camera = camera,
                    centre = DpOffset(centreX, centreY),
                    pinAt = pinAt,
                    onDragStart = { dragging = true },
                    onDrag = { pin = it },
                    onDragEnd = {
                        dragging = false
                        navigator.replace(Screen.DroppedPin(pin))
                    },
                )
            },
            onBack = { navigator.back() },
            onClose = { navigator.back() },
            onDirections = {
                scope.launch {
                    val stored = container.savedPlaces.recordUse(DroppedPinUi.placeFor(pin, nearest))
                    navigator.open(Screen.RoutePreview(Trip(listOf(Stop(stored)))))
                }
            },
            onSave = { picker = ListPickerState() },
            onShare = {
                val text = ShareLink.build(pin, ui.title.takeIf { nearest != null }).text
                context.launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
            },
            onCopy = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Coordinates", ui.clipText))) } },
            onVisibleHeight = {
                sheetHeight = it
                map.setInsets(MapInsets(bottom = it.value))
            },
        )
    }
    picker?.let { current ->
        SaveToListSheet(
            place = DroppedPinUi.placeFor(pin, nearest),
            title = ui.title,
            state = current,
            onState = { picker = it },
            // Saved: the pin is a place now, so its card takes over (the selected pin replaces the dropped one).
            onSaved = { saved -> picker = null; navigator.replace(Screen.PlaceCard(saved)) },
            onDismiss = { picker = null },
        )
    }
}

/** How long a still pin waits before asking Photon what is there. */
private const val REVERSE_DEBOUNCE_MS = 300L

/** A 56dp invisible touch target over the pin that drags it. */
@Composable
private fun PinDragHandle(
    camera: app.calm.maps.ui.map.CameraState,
    centre: DpOffset,
    pinAt: DpOffset,
    onDragStart: () -> Unit,
    onDrag: (app.calm.maps.core.geo.LatLng) -> Unit,
    onDragEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val cam by rememberUpdatedState(camera)
    val mid by rememberUpdatedState(centre)
    val start by rememberUpdatedState(pinAt)
    // pointerInput(Unit) outlives recompositions: read the latest callbacks, not the first ones.
    val started by rememberUpdatedState(onDragStart)
    val moved by rememberUpdatedState(onDrag)
    val ended by rememberUpdatedState(onDragEnd)
    val size = 56.dp
    Box(
        Modifier
            .offset { with(density) { androidx.compose.ui.unit.IntOffset((pinAt.x - size / 2).roundToPx(), (pinAt.y - size / 2).roundToPx()) } }
            .size(size)
            .pointerInput(Unit) {
                var at = DpOffset.Zero
                detectDragGestures(
                    onDragStart = { at = start; started() },
                    onDragEnd = { ended() },
                    onDragCancel = { ended() },
                    onDrag = { change, amount ->
                        change.consume()
                        at = DpOffset(at.x + amount.x.toDp(), at.y + amount.y.toDp())
                        PinProjection.pointAt((at.x - mid.x).value, (at.y - mid.y).value, cam)?.let { moved(it) }
                    },
                )
            },
    )
}

/**
 * The dropped-pin screen over the map: back button, top scrim, the "Drag the pin" hint above the pin, the drag
 * handle, and the short card. Stateless, for previews. [pinAt] is the pin's spot on screen (null when off it).
 */
@Composable
internal fun DroppedPin(
    ui: DroppedPinUi,
    sheet: SheetState,
    pinAt: DpOffset?,
    showHint: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onDirections: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    dragHandle: @Composable () -> Unit = {},
    onVisibleHeight: (Dp) -> Unit = {},
) {
    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        if (pinAt != null) {
            dragHandle()
            // Mockup 04: the hint's top edge is 112dp above the pin's point, centred across the screen.
            if (showHint) DragHint(Modifier.fillMaxWidth().offset(y = pinAt.y - 112.dp))
        }
        BackButton(onBack, Modifier.belowStatusBar(12.dp).padding(start = 16.dp))
        CalmBottomSheet(sheet, onVisibleHeight = onVisibleHeight) {
            DroppedPinCard(ui, onClose, onDirections, onSave, onShare, onCopy)
        }
    }
}

@Composable
private fun DroppedPinCard(
    ui: DroppedPinUi,
    onClose: () -> Unit,
    onDirections: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
) {
    val c = M.colors
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("DROPPED PIN", style = M.type.eyebrow.copy(color = c.accent))
                Text(ui.title, style = M.type.title.copy(fontSize = 26.sp, lineHeight = 29.sp), maxLines = 2, modifier = Modifier.padding(top = 5.dp))
                if (ui.subtitle.isNotEmpty()) {
                    Text(
                        ui.subtitle, style = TextStyle(fontFamily = Inter.text, fontSize = 14.sp, lineHeight = 17.sp, color = c.ink2),
                        maxLines = 1, modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
            SheetCloseButton(onClose)
        }
        CoordinateChip(ui.coordinates, onCopy, Modifier.padding(start = 22.dp, top = 10.dp))
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallPrimaryAction("Directions", CalmIcons.Directions, onDirections, Modifier.weight(1.5f))
            OutlinedAction("Save", CalmIcons.Bookmark, onSave, Modifier.weight(1f), height = 48.dp)
            OutlinedAction("Share", CalmIcons.Share, onShare, Modifier.weight(1f), height = 48.dp)
        }
    }
}

/**
 * Mockup 04's `.chip.soft` at 30dp and 12.5sp with tabular figures and a muted copy icon; tap to copy. Controls'
 * `Chip` is 34dp and 13sp with the icon in ink.
 */
@Composable
private fun CoordinateChip(text: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    Row(
        modifier.height(30.dp).background(c.surface2, shape).border(1.dp, c.hairline, shape).clip(shape).clickable(onClick = onCopy)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(CalmIcons.Copy, "Copy coordinates", tint = c.ink2, modifier = Modifier.size(15.dp))
        Text(
            text,
            style = TextStyle(
                fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, lineHeight = 15.sp,
                color = c.ink, fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
        )
    }
}

/**
 * "Drag the pin to fine-tune": a `.pillchip` in reverse (ink fill, ground-coloured text, no border), 34dp, 13sp,
 * with the 15dp move icon. Controls' `PillChip` only comes in surface colours.
 */
@Composable
private fun DragHint(modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(18.dp)
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Row(
            Modifier.height(34.dp).floatShadow(shape, c.shadow).background(c.ink, shape).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(CalmIcons.Move, null, tint = c.background, modifier = Modifier.size(15.dp))
            Text(
                "Drag the pin to fine-tune",
                style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp, color = c.background),
                maxLines = 1,
            )
        }
    }
}
