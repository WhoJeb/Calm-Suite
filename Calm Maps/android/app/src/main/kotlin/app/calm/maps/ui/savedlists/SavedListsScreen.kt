package app.calm.maps.ui.savedlists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.trips.SavedTrip
import app.calm.maps.data.trips.TripRepository
import android.content.Context
import android.content.Intent
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.data.places.Removal
import app.calm.maps.data.places.SavedList
import app.calm.maps.data.places.MockupSeed
import app.calm.maps.data.places.withPlaces
import app.calm.maps.data.settings.LayerSettings
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.UndoSnackbar
import app.calm.maps.ui.components.rememberUndoState
import app.calm.maps.ui.placecard.launch
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.launch

/** Mockup 08's sheet starts 232dp down the 892dp phone, leaving a strip of map for the open list's pins. */
private const val HALF_FRACTION = (892f - 232f) / 892f

/**
 * What a long-press on a saved place offers. [REMOVE] takes it out of the open list only; [DELETE] removes the place
 * from everywhere (ADR 0006 amendment 2026-12-20).
 */
enum class PlaceAction(private val label: String) {
    RENAME("Rename"), MOVE("Move to another list"), REMOVE("Remove from this list"), DELETE("Delete place");

    /** The menu's words; a place in no list is added to one rather than moved. */
    fun label(inList: Boolean): String = if (this == MOVE && !inList) "Add to a list" else label

    companion object {
        val IN_LIST = listOf(RENAME, MOVE, REMOVE, DELETE)
        val IN_NO_LIST = listOf(RENAME, MOVE, DELETE)
    }
}

/** What a list's ⋮ menu offers besides Hide or Show on map and Make a trip. */
enum class ListAction(val label: String) { RENAME("Rename"), LOOK("Colour and icon"), SHARE("Share"), DELETE("Delete list") }

/** A list being edited from its ⋮ menu: which list, the form's draft, and whether the name field takes the keyboard. */
private data class ListEdit(val listId: String, val draft: NewListDraft, val focusName: Boolean)

/**
 * Mockup screen 08 ("08 · Saved lists"): every list with its colour, icon and count. Tapping a list opens it in
 * place to show its places (address line and the user's note) and narrows the map strip above to just its pins;
 * the ⋮ menu shows or hides a list on the map without deleting it. Tapping a place (or its pin) opens its place
 * card; a long-press renames it, moves it to other lists or deletes it. "New list" makes a list (name, colour, icon).
 *
 * Not in the mockup: the ⋮ menu's "Make a trip" opens the route preview with the list's places as stops, in the
 * list's order; saved trips are listed under "Trips" after the lists, and open on the route preview.
 *
 * Looking after lists (ADR 0006 amendment 2026-12-20): Home and Work sit at the top and saved places in no list
 * under "Other saved places"; the ⋮ menu also renames, recolours, shares and deletes a list; a place's long-press
 * removes it from the open list or deletes it. Every removal shows the Undo snackbar.
 */
@Composable
fun SavedListsScreen(state: Screen.SavedLists, navigator: Navigator) {
    val map = LocalMapController.current
    val context = LocalContext.current
    val repository = LocalAppContainer.current.savedPlaces
    val settings = remember { LayerSettings.get(context) }
    val scope = rememberCoroutineScope()
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
    var visible by remember { mutableStateOf(0.dp) }
    // A list chip on Home opens the screen with its list open.
    var openId by rememberSaveable { mutableStateOf(state.openList) }

    val lists by repository.lists.collectAsState(initial = emptyList())
    val places by repository.places.collectAsState(initial = emptyList())
    val choices by settings.choices.collectAsState()
    val home by repository.home.collectAsState(initial = null)
    val work by repository.work.collectAsState(initial = null)
    val all = remember(lists, places) { withPlaces(lists, places) }
    val tripRepository = remember { TripRepository.get(context) }
    val trips by tripRepository.saved.collectAsState(initial = emptyList())
    var newList by remember { mutableStateOf<NewListDraft?>(null) }
    var editing by remember { mutableStateOf<Pair<Place, PlaceAction>?>(null) }
    var picker by remember { mutableStateOf<ListPickerState?>(null) }
    var listEdit by remember { mutableStateOf<ListEdit?>(null) }
    val undo = rememberUndoState()
    SavedPinTaps { navigator.open(Screen.PlaceCard(it)) }
    // A list deleted while open (or not loaded yet) is simply closed.
    val open = openId?.takeIf { id -> lists.any { it.id == id } }
    val homeId = home?.id?.toString()
    val workId = work?.id?.toString()
    val others = remember(places, homeId, workId) { otherSavedPlaces(places, homeId, workId) }

    // The map strip: only the open list's pins, framed; otherwise the lists as the layers sheet has them. Keyed on
    // the places too, so a place in no list redraws (or goes) when it changes, not only when a list does.
    LaunchedEffect(open, all, places, choices.savedPins, choices.pinStyle, homeId, workId) {
        map.showSavedLists(all, choices.savedPins, only = open, places = places, homeId = homeId, workId = workId, style = choices.pinStyle)
    }
    LaunchedEffect(open, all.isNotEmpty()) {
        all.firstOrNull { it.list.id == open }?.let { item -> map.fitBounds(item.places.map { it.point }) }
    }
    /** Shows the Undo snackbar for [removal], if it took anything. */
    fun offerUndo(removal: Removal, text: String) {
        if (!removal.isEmpty) undo.show(text) { scope.launch { repository.restore(removal) } }
    }
    val latestAll by rememberUpdatedState(all)
    val latestSavedPins by rememberUpdatedState(choices.savedPins)
    val latestPlaces by rememberUpdatedState(places)
    val latestHome by rememberUpdatedState(home?.id?.toString())
    val latestWork by rememberUpdatedState(work?.id?.toString())
    val latestStyle by rememberUpdatedState(choices.pinStyle)
    DisposableEffect(Unit) {
        onDispose {
            map.setInsets(MapInsets.NONE)
            map.showSavedLists(latestAll, latestSavedPins, places = latestPlaces, homeId = latestHome, workId = latestWork, style = latestStyle)
        }
    }

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        CalmBottomSheet(
            sheet,
            halfFraction = HALF_FRACTION,
            onVisibleHeight = { visible = it; map.setInsets(MapInsets(bottom = it.value)) },
        ) {
            SavedListsContent(
                lists = all,
                openId = open,
                visibleHeight = visible,
                home = home,
                work = work,
                others = others,
                onList = { id -> openId = if (openId == id) null else id },
                onPlace = { navigator.open(Screen.PlaceCard(it)) },
                onShownOnMap = { id, shown -> scope.launch { repository.setShownOnMap(id, shown) } },
                onNewList = { newList = NewListDraft.next(lists) },
                trips = trips,
                onTrip = { navigator.open(Screen.RoutePreview(it.trip)) },
                onDeleteTrip = { trip -> scope.launch { tripRepository.delete(trip.id) } },
                // No "best order" (ADR 0007 decision 3): the stops go in the list's order, to be dragged as wanted.
                onMakeTrip = { item -> navigator.open(Screen.RoutePreview(Trip.fromPlaces(item.places, name = item.list.name))) },
                onPlaceAction = { place, action, list ->
                    val id = place.id
                    when (action) {
                        PlaceAction.REMOVE -> if (id != null && list != null) scope.launch {
                            offerUndo(repository.removeFromList(id, list.id), UndoText.removed(list.name))
                        }
                        PlaceAction.DELETE -> if (id != null) scope.launch {
                            offerUndo(repository.delete(id), UndoText.deletedPlace(placeTitle(place)))
                        }
                        PlaceAction.RENAME, PlaceAction.MOVE -> {
                            editing = place to action
                            picker = ListPickerState.of(place, home?.id == place.id, work?.id == place.id)
                        }
                    }
                },
                onListAction = { item, action ->
                    when (action) {
                        ListAction.RENAME -> listEdit = ListEdit(item.list.id, NewListDraft.of(item.list), focusName = true)
                        ListAction.LOOK -> listEdit = ListEdit(item.list.id, NewListDraft.of(item.list), focusName = false)
                        ListAction.SHARE -> shareList(context, item)
                        ListAction.DELETE -> scope.launch {
                            if (openId == item.list.id) openId = null
                            offerUndo(repository.deleteList(item.list.id), UndoText.deletedList(item.list.name))
                        }
                    }
                },
            )
        }
        newList?.let { draft ->
            ListFormSheet(
                title = "New list",
                draft = draft,
                onDraft = { newList = it },
                onCreate = {
                    scope.launch {
                        val list = repository.addList(draft.name, draft.colour, draft.icon)
                        newList = null
                        openId = list.id
                    }
                },
                onDismiss = { newList = null },
            )
        }
        listEdit?.let { edit ->
            ListFormSheet(
                title = "Edit list",
                draft = edit.draft,
                onDraft = { listEdit = edit.copy(draft = it) },
                onCreate = {
                    scope.launch {
                        repository.editList(edit.listId, edit.draft.name, edit.draft.colour, edit.draft.icon)
                        listEdit = null
                    }
                },
                onDismiss = { listEdit = null },
                createLabel = "Save",
                createIcon = CalmIcons.Check,
                focusName = edit.focusName,
            )
        }
        val edit = editing
        val pick = picker
        if (edit != null && pick != null) {
            val (place, action) = edit
            SaveToListSheet(
                place = place,
                title = place.label ?: place.name ?: place.address.street ?: "Pin",
                state = pick,
                onState = { picker = it },
                onSaved = { editing = null; picker = null },
                onDismiss = { editing = null; picker = null },
                focusLabel = action == PlaceAction.RENAME,
            )
        }
        UndoSnackbar(undo, Modifier.align(Alignment.BottomCenter))
    }
}

/** Shares [item] as plain text through Android's share sheet: nothing is uploaded ([listShareText]). */
private fun shareList(context: Context, item: ListWithPlaces) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, item.list.name)
        .putExtra(Intent.EXTRA_TEXT, listShareText(item.list.name, item.places))
    context.launch(Intent.createChooser(send, null))
}

/** Saved lists' "New list", or a list's Rename and Colour and icon: the [NewListForm] on its own sheet over the lists. */
@Composable
private fun ListFormSheet(
    title: String,
    draft: NewListDraft,
    onDraft: (NewListDraft) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
    createLabel: String = "Make list",
    createIcon: ImageVector = CalmIcons.Plus,
    focusName: Boolean = true,
) {
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        CalmBottomSheet(sheet) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) {
                    Text("SAVED", style = M.type.eyebrow)
                    Text(title, style = M.type.title, modifier = Modifier.padding(top = 4.dp))
                }
                NewListForm(draft, onDraft, onCreate, onDismiss, createLabel = createLabel, createIcon = createIcon, focusName = focusName)
            }
        }
    }
}

/** The sheet's contents below the handle, scrolling within the part of the sheet on screen. */
@Composable
fun SavedListsContent(
    lists: List<ListWithPlaces>,
    openId: String?,
    visibleHeight: Dp,
    onList: (String) -> Unit,
    onPlace: (Place) -> Unit,
    onShownOnMap: (String, Boolean) -> Unit,
    onNewList: () -> Unit,
    home: Place? = null,
    work: Place? = null,
    others: List<Place> = emptyList(),
    /** A long-press choice on a place; the list is the open list it was chosen in, null outside a list. */
    onPlaceAction: (Place, PlaceAction, SavedList?) -> Unit = { _, _, _ -> },
    onListAction: (ListWithPlaces, ListAction) -> Unit = { _, _ -> },
    trips: List<SavedTrip> = emptyList(),
    onTrip: (SavedTrip) -> Unit = {},
    onDeleteTrip: (SavedTrip) -> Unit = {},
    onMakeTrip: (ListWithPlaces) -> Unit = {},
) {
    val homeId = home?.id
    val workId = work?.id
    val warning = { place: Place -> roleWarning(isHome = homeId != null && place.id == homeId, isWork = workId != null && place.id == workId) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(
        Modifier.fillMaxWidth().height((visibleHeight - HANDLE_HEIGHT).coerceAtLeast(0.dp)).verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            Column {
                Text("SAVED", style = M.type.eyebrow)
                Text("Your lists", style = M.type.title, modifier = Modifier.padding(top = 4.dp))
            }
            NewListChip(onNewList)
        }
        home?.let { RoleRow(it, CalmIcons.Home, M.colors.accent.copy(alpha = 0.16f), M.colors.accentIcon, "Home") { onPlace(it) } }
        work?.let { RoleRow(it, CalmIcons.Brief, ListColours.Green.copy(alpha = 0.18f), ListColours.Green, "Work") { onPlace(it) } }
        if (lists.isEmpty()) {
            Text(
                "No lists yet. Make one here, or tap Save on any place.",
                style = smallLine.copy(fontSize = 14.sp, lineHeight = 19.sp, color = M.colors.ink2),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        var afterOpen = false
        for (item in lists) {
            if (item.list.id == openId) {
                OpenList(
                    item, onToggle = { onList(item.list.id) }, onPlace = onPlace, onShownOnMap = onShownOnMap,
                    onPlaceAction = { place, action -> onPlaceAction(place, action, item.list) }, onMakeTrip = { onMakeTrip(item) },
                    onListAction = { onListAction(item, it) }, warning = warning,
                )
                afterOpen = true
            } else {
                ListRow(item, Modifier.padding(top = if (afterOpen) 4.dp else 0.dp)) { onList(item.list.id) }
                afterOpen = false
            }
        }
        if (others.isNotEmpty()) {
            Text("OTHER SAVED PLACES", style = M.type.eyebrow, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp))
            for (place in others) {
                PlaceRow(
                    place, OWN_PLACE_PIN, onClick = { onPlace(place) }, onAction = { onPlaceAction(place, it, null) },
                    actions = PlaceAction.IN_NO_LIST, deleteWarning = warning(place), inList = false,
                )
            }
        }
        if (trips.isNotEmpty()) {
            Text("TRIPS", style = M.type.eyebrow, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 4.dp))
            for (trip in trips) TripRow(trip, onClick = { onTrip(trip) }, onDelete = { onDeleteTrip(trip) })
        }
        Spacer(Modifier.height(24.dp + navBottom))
    }
}

/**
 * A saved trip, in the list rows' style (not in mockup 08): a peach tile with the directions icon, the trip's name
 * and its stops. Tapping opens it on the route preview; a long-press offers Delete.
 */
@Composable
private fun TripRow(trip: SavedTrip, onClick: () -> Unit, onDelete: () -> Unit) {
    val c = M.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = { menu = true }, onLongClickLabel = "Delete")
                .padding(horizontal = 20.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(42.dp).background(c.accent, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(CalmIcons.Directions, null, tint = c.accentInk, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(trip.name, style = listTitle.copy(color = c.ink), maxLines = 1)
                Text(tripLine(trip.trip), style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
            }
            Icon(CalmIcons.Chevron, "Open", tint = c.ink2, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
            DropdownMenuItem(
                text = { Text("Delete", style = M.type.chip.copy(color = ListColours.Rose)) },
                onClick = { menu = false; onDelete() },
            )
        }
    }
}

/** "3 stops · Servo, Work, Mum's": how many stops, then their names in order ("Your location" left out). */
internal fun tripLine(trip: Trip): String {
    val stops = trip.stops.filterNot { it.isHere }
    val count = if (stops.size == 1) "1 stop" else "${stops.size} stops"
    val names = stops.mapNotNull { it.name ?: it.place?.address?.street }.joinToString(", ")
    return if (names.isEmpty()) count else "$count \u00B7 $names"
}

/** `.chip` with a peach edge: "+ New list". */
@Composable
private fun NewListChip(onClick: () -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    Row(
        Modifier.height(36.dp).border(1.dp, c.accentIcon, shape).clip(shape).clickable(onClick = onClick).padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(CalmIcons.Plus, null, tint = c.accentIcon, modifier = Modifier.size(18.dp))
        Text("New list", style = M.type.chip.copy(fontSize = 13.sp, color = c.accentIcon), maxLines = 1)
    }
}

/** Home or Work at the top of the Saved screen: its tile (as in the list picker), the role, and where it is. */
@Composable
private fun RoleRow(place: Place, icon: ImageVector, fill: Color, tint: Color, role: String, onClick: () -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(42.dp).background(fill, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(role, style = listTitle.copy(color = c.ink), maxLines = 1)
            val line = listOfNotNull(place.label?.takeIf { it != role } ?: place.name, placeLine(place).ifBlank { null }).joinToString(" · ")
            if (line.isNotEmpty()) Text(line, style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
        }
        Icon(CalmIcons.Chevron, "Open", tint = c.ink2, modifier = Modifier.size(18.dp))
    }
}

/** `.list-row`: the list's tile in its colour, name, count, and a chevron. */
@Composable
private fun ListRow(item: ListWithPlaces, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = M.colors
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ListTile(item)
        ListText(item, open = false, Modifier.weight(1f))
        Icon(CalmIcons.Chevron, "Open", tint = c.ink2, modifier = Modifier.size(18.dp))
    }
}

/** The open list: its row and places on a raised panel (surface2, 18dp corners, 10dp in from the sheet's edges). */
@Composable
private fun OpenList(
    item: ListWithPlaces,
    onToggle: () -> Unit,
    onPlace: (Place) -> Unit,
    onShownOnMap: (String, Boolean) -> Unit,
    onPlaceAction: (Place, PlaceAction) -> Unit,
    onMakeTrip: () -> Unit,
    onListAction: (ListAction) -> Unit,
    warning: (Place) -> String?,
) {
    val c = M.colors
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 10.dp).fillMaxWidth().background(c.surface2, RoundedCornerShape(18.dp))) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)).clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ListTile(item)
            ListText(item, open = true, Modifier.weight(1f))
            Box {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { menu = true }, contentAlignment = Alignment.Center) {
                    Icon(CalmIcons.Dots, "List options", tint = c.ink2, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
                    val shown = item.list.shownOnMap
                    DropdownMenuItem(
                        text = { Text(if (shown) "Hide on map" else "Show on map", style = M.type.chip) },
                        onClick = { menu = false; onShownOnMap(item.list.id, !shown) },
                    )
                    if (item.places.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Make a trip", style = M.type.chip) },
                            onClick = { menu = false; onMakeTrip() },
                        )
                    }
                    for (action in ListAction.entries) {
                        // Nothing to share in an empty list.
                        if (action == ListAction.SHARE && item.places.isEmpty()) continue
                        DropdownMenuItem(
                            text = { Text(action.label, style = M.type.chip.copy(color = if (action == ListAction.DELETE) ListColours.Rose else c.ink)) },
                            onClick = { menu = false; onListAction(action) },
                        )
                    }
                }
            }
            Icon(CalmIcons.ChevronDown, "Close list", tint = c.ink, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.padding(top = 2.dp, bottom = 8.dp)) {
            for (place in item.places) {
                PlaceRow(
                    place, item.list.colour.color, onClick = { onPlace(place) }, onAction = { onPlaceAction(place, it) },
                    actions = PlaceAction.IN_LIST, deleteWarning = warning(place), inList = true,
                )
            }
            if (item.places.isEmpty()) {
                Text(
                    "Nothing here yet. Tap Save on a place to add it.",
                    style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 24.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** `.tile` filled with the list's colour, its icon in white. */
@Composable
private fun ListTile(item: ListWithPlaces) {
    val shape = RoundedCornerShape(13.dp)
    Box(Modifier.size(42.dp).background(item.list.colour.color, shape), contentAlignment = Alignment.Center) {
        Icon(item.list.icon.vector, null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ListText(item: ListWithPlaces, open: Boolean, modifier: Modifier) {
    val c = M.colors
    Column(modifier) {
        Text(item.list.name, style = listTitle.copy(color = c.ink), maxLines = 1)
        Text(countLine(item, open), style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
    }
}

/** "12 places", "8 places · showing on map" (open), "14 places · hidden on map". */
internal fun countLine(item: ListWithPlaces, open: Boolean): String {
    val count = if (item.count == 1) "1 place" else "${item.count} places"
    return when {
        !item.list.shownOnMap -> "$count · hidden on map"
        open -> "$count · showing on map"
        else -> count
    }
}

/** "Cafe · 12 Smith St, Newtown": category, then house number and street, then suburb. */
internal fun placeLine(place: Place): String {
    val a = place.address
    val street = listOfNotNull(a.houseNumber, a.street).joinToString(" ").ifBlank { null }
    val address = listOfNotNull(street, a.locality).joinToString(", ")
    val category = place.category?.let { Categories.displayName(it) ?: it.replace('_', ' ').replaceFirstChar(Char::uppercase) }
    return listOfNotNull(category, address.ifBlank { null }).joinToString(" · ")
}

/**
 * `.pinrow`: a dot in the list's colour on a faint line, the place's name, its line, and the user's note. A
 * long-press offers [actions]; "Delete place" carries [deleteWarning] when deleting would un-set Home or Work.
 */
@Composable
private fun PlaceRow(
    place: Place,
    colour: Color,
    onClick: () -> Unit,
    onAction: (PlaceAction) -> Unit,
    actions: List<PlaceAction>,
    deleteWarning: String?,
    inList: Boolean,
) {
    val c = M.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth()
                .drawBehind {
                    // `.pinrow::before`: a 2dp line 41dp in, in the list's colour at 25%.
                    drawRect(colour.copy(alpha = 0.25f), topLeft = Offset(41.dp.toPx(), 0f), size = Size(2.dp.toPx(), size.height))
                }
                .combinedClickable(onClick = onClick, onLongClick = { menu = true }, onLongClickLabel = if (inList) "Rename, remove or delete" else "Rename or delete")
                .padding(start = 24.dp, end = 20.dp, top = 9.dp, bottom = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // `.pd`: 16dp with a 3dp ring in the panel's colour.
            Box(Modifier.padding(top = 2.dp).size(16.dp).background(c.surface2, CircleShape).padding(3.dp).background(colour, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(placeTitle(place), style = pinTitle.copy(color = c.ink), maxLines = 1)
                Text(placeLine(place), style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(top = 1.dp), maxLines = 1)
                place.note?.let { note ->
                    Row(
                        Modifier.padding(top = 6.dp).background(c.surface2, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(CalmIcons.Note, null, tint = c.ink2, modifier = Modifier.padding(top = 1.dp).size(15.dp))
                        Text(note, style = noteText.copy(color = c.ink))
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface) {
            for (action in actions) {
                val delete = action == PlaceAction.DELETE
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(action.label(inList), style = M.type.chip.copy(color = if (delete) ListColours.Rose else c.ink))
                            if (delete && deleteWarning != null) {
                                Text(deleteWarning, style = smallLine.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    },
                    onClick = { menu = false; onAction(action) },
                )
            }
        }
    }
}

private val HANDLE_HEIGHT = 15.dp

private val listTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = (-0.01).em)
private val pinTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 18.sp)
private val smallLine = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 15.sp)
private val noteText = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 16.9.sp)

@Composable
private fun SavedListsPreview(c: MeridianColors) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            TopScrim(Modifier.align(Alignment.TopCenter))
            val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
            CalmBottomSheet(sheet, halfFraction = HALF_FRACTION) {
                SavedListsContent(
                    lists = withPlaces(MockupSeed.lists, MockupSeed.places),
                    openId = MockupSeed.WANT_TO_GO,
                    visibleHeight = 660.dp,
                    onList = {}, onPlace = {}, onShownOnMap = { _, _ -> }, onNewList = {},
                )
            }
        }
    }
}

@Preview(name = "08 Saved lists, dark", widthDp = 412, heightDp = 892)
@Composable
private fun SavedListsDarkPreview() = SavedListsPreview(MeridianNight)

@Preview(name = "08 Saved lists, light", widthDp = 412, heightDp = 892)
@Composable
private fun SavedListsLightPreview() = SavedListsPreview(MeridianDay)
