package app.calm.maps.ui.placecard

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.core.links.ShareLink
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Emphasis
import app.calm.maps.core.search.Segment
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.parking.ParkedCar
import app.calm.maps.data.search.LocalLocationProvider
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Hairline
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.SheetState
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.savedlists.ListPickerState
import app.calm.maps.ui.savedlists.SavedPinTaps
import app.calm.maps.ui.savedlists.SaveToListSheet
import app.calm.maps.ui.savedlists.isSaved
import app.calm.maps.ui.search.belowStatusBar

import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import kotlinx.coroutines.flow.flowOf

/**
 * Mockup screen 03 ("03 · Place card"): a half-height sheet for one place, with the place in view above it as the
 * selected pin (peach, with its halo).
 *
 * Opening the card stores the place as used (a recent; ADR 0006 decision 1). Directions (the one peach button)
 * opens the route preview for a trip to the place. Save opens the list picker (lists, Home, Work, a name and a note).
 * Share sends `ShareLink`'s text; Call and Web hand off to the phone. "Suggest a fix" opens [ReportProblemSheet], which
 * posts an anonymous OpenStreetMap note. The drive time on Directions waits for routing
 * (TODO(routing): a typical time, never live traffic). "Wrong spot? Move the pin" (ADR 0006 decision 7) is not
 * drawn yet.
 */
@Composable
fun PlaceCardScreen(state: Screen.PlaceCard, navigator: Navigator) {
    // The parked car has its own card (CarCard.kt); it is never stored as a place.
    if (ParkedCar.isCar(state.place)) {
        CarCardScreen(state.place, navigator)
        return
    }
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val repository = container.savedPlaces
    val location = LocalLocationProvider.current
    val context = LocalContext.current
    val peach = M.colors.accent

    // The card shows the stored place once it is stored, and follows it as it is saved, renamed or moved.
    var storedId by remember(state.place) { mutableStateOf(state.place.id) }
    LaunchedEffect(state.place) { storedId = repository.recordUse(state.place).id }
    val live by remember(storedId) { storedId?.let(repository::place) ?: flowOf(null) }.collectAsState(initial = null)
    val place = live ?: state.place
    val home by repository.home.collectAsState(initial = null)
    val work by repository.work.collectAsState(initial = null)
    val isHome = home != null && home?.id == place.id
    val isWork = work != null && work?.id == place.id

    // Distances are from the user when known, else from where the map was before it moved to the place.
    val origin = remember { location.lastKnown() ?: map.camera.value.target }
    val ui = remember(place) { PlaceCardUi.of(place, origin, container.clock.instant()) }
    val sheet = rememberSheetState(SheetHeight.HALF, SheetHeight.entries.toSet())

    // The selected pin straight away; the camera once the sheet has said how much of the map it covers, so the place
    // lands in the middle of the map above the sheet rather than under it.
    var insetsSet by remember { mutableStateOf(false) }
    LaunchedEffect(state.place.point) { map.setPins(PinGroups.SELECTED, listOf(MapPin("selected", state.place.point, peach))) }
    LaunchedEffect(state.place.point, insetsSet) {
        if (insetsSet) map.moveTo(state.place.point, zoom = maxOf(map.camera.value.zoom, PLACE_ZOOM))
    }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.SELECTED, emptyList()) } }
    // Another saved pin tapped while the card is open: its card replaces this one.
    SavedPinTaps { tapped -> if (tapped.id != place.id) navigator.replace(Screen.PlaceCard(tapped)) }

    var picker by remember { mutableStateOf<ListPickerState?>(null) }
    var reporting by rememberSaveable { mutableStateOf(false) }

    PlaceCard(
        ui = ui,
        sheet = sheet,
        saved = isSaved(place, isHome, isWork),
        onBack = { navigator.back() },
        onClose = { navigator.home() },
        onDirections = { navigator.open(Screen.RoutePreview(Trip(listOf(Stop(place))))) },
        onSave = { picker = ListPickerState.of(place, isHome, isWork) },
        onShare = { share(context, place, ui.title) },
        onCall = { ui.phone?.let { context.launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + it.filter { c -> c.isDigit() || c == '+' }))) } },
        onWeb = { ui.website?.let { context.launch(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } },
        onSuggestFix = { reporting = true },
        onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)); insetsSet = true },
    )
    picker?.let { current ->
        SaveToListSheet(
            place = place,
            title = ui.title,
            state = current,
            onState = { picker = it },
            onSaved = { saved -> storedId = saved.id; picker = null },
            onDismiss = { picker = null },
        )
    }
    if (reporting) ReportProblemSheet(place, ui.title, onDismiss = { reporting = false })
}

/** How close the map comes in on a place when its card opens (it never zooms out). */
private const val PLACE_ZOOM = 15.5

/** The place card over the map: back button, top scrim and the sheet. Stateless, for previews. */
@Composable
internal fun PlaceCard(
    ui: PlaceCardUi,
    sheet: SheetState,
    saved: Boolean = false,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onDirections: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCall: () -> Unit,
    onWeb: () -> Unit,
    onSuggestFix: () -> Unit,
    onVisibleHeight: (androidx.compose.ui.unit.Dp) -> Unit = {},
) {
    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        BackButton(onBack, Modifier.belowStatusBar(12.dp).padding(start = 16.dp))
        CalmBottomSheet(sheet, onVisibleHeight = onVisibleHeight) {
            PlaceCardContent(ui, saved, onClose, onDirections, onSave, onShare, onCall, onWeb, onSuggestFix)
        }
    }
}

@Composable
private fun PlaceCardContent(
    ui: PlaceCardUi,
    saved: Boolean,
    onClose: () -> Unit,
    onDirections: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onCall: () -> Unit,
    onWeb: () -> Unit,
    onSuggestFix: () -> Unit,
) {
    val c = M.colors
    var hoursOpen by rememberSaveable { mutableStateOf(false) }
    // No inner scrolling: it would take drags from the sheet (TODO(sheets) in BottomSheet.kt); the card fits at half.
    Column(Modifier.fillMaxWidth()) {
        // Name block: eyebrow, title, full address, open-now line; close button on the right.
        Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(ui.eyebrow.uppercase(), style = M.type.eyebrow, maxLines = 1)
                Text(ui.title, style = M.type.title, modifier = Modifier.padding(top = 5.dp))
                ui.address?.let { Text(it, style = textStyle(14.5f, FontWeight.Normal, c.ink), modifier = Modifier.padding(top = 6.dp)) }
                if (ui.status.isNotEmpty()) {
                    Text(statusText(ui.status, c), style = textStyle(13.5f, FontWeight.Normal, c.ink2), modifier = Modifier.padding(top = 4.dp))
                }
            }
            SheetCloseButton(onClose)
        }
        // Directions, then Save / Share / Call / Web.
        PrimaryButton("Directions", onDirections, Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), icon = CalmIcons.Directions) {
            ui.driveTime?.let { Text("\u00B7 $it", style = M.type.button.copy(fontWeight = FontWeight.SemiBold, color = c.accentInk.copy(alpha = 0.7f))) }
        }
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedAction(if (saved) "Saved" else "Save", CalmIcons.Bookmark, onSave, Modifier.weight(1f))
            OutlinedAction("Share", CalmIcons.Share, onShare, Modifier.weight(1f))
            if (ui.phone != null) OutlinedAction("Call", CalmIcons.Phone, onCall, Modifier.weight(1f))
            if (ui.website != null) OutlinedAction("Web", CalmIcons.Globe, onWeb, Modifier.weight(1f))
        }
        Hairline(Modifier.padding(top = 18.dp, bottom = 4.dp))
        // Details: hours, access, where the data is from.
        Column(Modifier.padding(horizontal = 22.dp)) {
            if (ui.hoursToday != null) {
                DetailRow(CalmIcons.Clock, Modifier.clickable { hoursOpen = !hoursOpen }) {
                    Column(Modifier.weight(1f)) {
                        Text(ui.hoursToday, style = textStyle(14.5f, FontWeight.SemiBold, c.ink))
                        val more = if (hoursOpen) ui.hoursWeek else listOfNotNull(ui.hoursOther)
                        for (line in more) Text(line, style = textStyle(12.5f, FontWeight.Normal, c.ink2))
                    }
                    Icon(CalmIcons.ChevronDown, if (hoursOpen) "Fewer hours" else "All hours", tint = c.ink2,
                        modifier = Modifier.size(18.dp).rotate(if (hoursOpen) 180f else 0f))
                }
            }
            ui.access?.let { access ->
                DetailRow(CalmIcons.Access, top = if (ui.hoursToday != null) 4 else 12) {
                    Text(access, style = textStyle(14.5f, FontWeight.SemiBold, c.ink))
                }
            }
            DetailRow(CalmIcons.Edit, top = if (ui.hoursToday != null || ui.access != null) 4 else 12) {
                Text(
                    buildAnnotatedString {
                        append(ui.sourceLine)
                        if (ui.canSuggestFix) {
                            append(" \u00B7 ")
                            withStyle(SpanStyle(color = c.accent, fontWeight = FontWeight.SemiBold)) { append("Suggest a fix") }
                        }
                    },
                    style = textStyle(13f, FontWeight.Normal, c.ink2),
                    modifier = if (ui.canSuggestFix) Modifier.clickable(onClick = onSuggestFix) else Modifier,
                )
            }
        }
    }
}

/** `.lrow`: a muted 22dp icon, then the row's text; 12dp above and below (4dp above after the first). */
@Composable
private fun DetailRow(icon: ImageVector, modifier: Modifier = Modifier, top: Int = 12, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(top = top.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = M.colors.ink2, modifier = Modifier.size(22.dp))
        content()
    }
}

private fun textStyle(size: Float, weight: FontWeight, color: androidx.compose.ui.graphics.Color) =
    TextStyle(fontFamily = Inter.text, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.25f).sp, color = color)

/** `Open now` in teal at 700 (mockup 03), the rest muted. */
private fun statusText(segments: List<Segment>, c: MeridianColors) = buildAnnotatedString {
    for (s in segments) {
        if (s.emphasis == Emphasis.OPEN_NOW) withStyle(SpanStyle(color = c.teal, fontWeight = FontWeight.Bold)) { append(s.text) }
        else append(s.text)
    }
}

/** Shares the place as `ShareLink`'s text (name, then a link anyone can open). */
private fun share(context: Context, place: Place, title: String) {
    val link = ShareLink.build(place.point, title)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.text)
    context.launch(Intent.createChooser(send, null))
}

internal fun Context.launch(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Nothing on the phone handles it (no dialler on a tablet, no browser); nothing to do.
    }
}
