package app.calm.maps.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.place.Place
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.withStart
import app.calm.maps.data.trips.TripPlanner
import app.calm.maps.data.places.PlaceRole
import app.calm.maps.ui.droppedpin.DroppedPinUi
import app.calm.maps.ui.home.PickedNotice
import app.calm.maps.ui.home.PickedNotices
import app.calm.maps.ui.home.pickTitle
import app.calm.maps.ui.home.pickedText
import kotlinx.coroutines.flow.first
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import app.calm.maps.BuildConfig
import app.calm.maps.data.index.DebugIndexBuild
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.SheetDefaults
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.SheetState
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.LocalLocationProvider
import app.calm.maps.data.search.PlaceSearch
import app.calm.maps.data.search.SearchPoints
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.TextRange
import app.calm.maps.core.search.Normalise
import app.calm.maps.core.search.BuiltInAliases
import app.calm.maps.core.search.UserAlias
import app.calm.maps.core.search.VoiceQuery
import app.calm.maps.data.voice.PhoneVoiceInput
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

/**
 * Mockup screen 02 ("02 · Search"): a full sheet of results with the search box right above the keyboard.
 *
 * Every keystroke runs `LinkParser` then `:core`'s `Search` (parse and rank) over the phone's layers (own places,
 * from Room); once typing pauses, Photon is asked too and its answers merged in. Without signal the list says
 * "Offline: showing saved places". Rows are drawn from `ResultLineFormatter`. Tapping a row opens its place card;
 * ↖ copies it into the box; "Show all N results on the map" pins them all ([PinGroups.SEARCH]) and drops the sheet
 * to half height. The empty box lists Home, Work and recents.
 *
 * Distances are from the user when the [LocalLocationProvider] knows where they are, else from the map centre.
 *
 * Opened by the route preview's "+ Stop" ([Screen.Search.pickStop]), it picks a stop instead: tapping a result adds it
 * to the trip being planned ([TripPlanner]) and goes back to the preview, and there is no "Drop a pin instead".
 * "Choose a start" ([Screen.Search.pickStart]) works the same way, but the result takes the place of "Your location".
 *
 * Opened by Home's "Set Home" or "Set Work" ([Screen.Search.pickRole]), it picks that place (ADR 0006 amendment
 * 2026-12-20 (2)): "Choose your Home" above the results, "Use where I am" when there is a fix, and tapping a result
 * makes it Home and goes back to Home, which says so with Undo ([PickedNotices]). No pin, no teaching words.
 *
 * The mic in the box (or Home's, which opens this screen with [Screen.Search.voice]) searches by voice
 * ([VoiceSearch]): what was heard is cleaned up (`VoiceQuery`) and put in the box, so it is searched exactly like
 * typed text.
 */
@Composable
fun SearchScreen(state: Screen.Search, navigator: Navigator) {
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val location = LocalLocationProvider.current
    val repository = container.savedPlaces
    val scope = rememberCoroutineScope()
    val model = remember {
        val points = SearchPoints.of(location.lastKnown(), map.camera.value.target)
        SearchModel(
            engine = PlaceSearch(container.search, container.localSearch, container.onlineSearch),
            scope = scope,
            initialText = state.query,
            origin = points.origin,
            fromMapCentre = points.fromMapCentre,
            now = { container.clock.instant() },
            searchPoint = points.searchPoint,
        )
    }
    // The user's own words join the built-in vocabulary (ADR 0006 decision 4.6), and count from the next search: a
    // word just taught (or deleted) reruns the box's text.
    val aliases by repository.aliases.collectAsState(initial = null)
    LaunchedEffect(aliases) {
        val mine = aliases ?: return@LaunchedEffect
        model.engine = PlaceSearch(Search(mine), container.localSearch, container.onlineSearch)
        model.refresh()
    }
    // "Didn't find it? Tell me what you meant", and the "Your words" list (TeachPanels.kt).
    var teaching by remember { mutableStateOf<TeachStep?>(null) }
    var yourWords by remember { mutableStateOf(false) }
    val home by repository.home.collectAsState(initial = null)
    val work by repository.work.collectAsState(initial = null)
    val recents by repository.recents.collectAsState(initial = emptyList())
    LaunchedEffect(home, work, recents) {
        model.suggestions = suggestionGroups(home, work, recents, model.origin, container.clock.instant())
    }
    val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val peach = M.colors.accent
    var pinned by remember { mutableStateOf<List<Place>>(emptyList()) }
    val planner = remember { TripPlanner.get(context) }

    // Voice search. Names the recogniser may split ("chad stone") are joined back when the app knows them: the
    // Australian words, the user's own words and their saved places.
    var knownWords by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(aliases) { knownWords = knownWords(aliases.orEmpty(), repository.allStored()) }
    val voice = remember {
        VoiceSearch(
            input = PhoneVoiceInput.get(context),
            scope = scope,
            clean = { heard -> VoiceQuery.clean(heard) { it in knownWords } },
            onHeard = { text -> model.field = TextFieldValue(text, TextRange(text.length)) },
        )
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.start() else voice.refused()
    }
    fun startVoice() {
        keyboard?.hide()
        focusManager.clearFocus()
        if (sheet.target != SheetHeight.FULL) sheet.target = SheetHeight.FULL
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) voice.start() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Pick mode: the place becomes Home or Work; Home shows "Home is now 12 Smith St · Undo".
    val pickRole = state.pickRole
    suspend fun pickAs(role: PlaceRole, place: Place) {
        val before = (if (role == PlaceRole.HOME) repository.home else repository.work).first()
        val stored = repository.setHomeOrWork(place, role)
        PickedNotices.post(
            PickedNotice(pickedText(role, stored)) {
                when {
                    before == null -> repository.clearHomeOrWork(role)
                    before.id != stored.id -> repository.setHomeOrWork(before, role)
                }
            },
        )
        navigator.back()
    }
    val latestFix by container.location.latest.collectAsState()
    val here = remember(latestFix) { if (pickRole != null) location.lastKnown() else null }

    fun open(place: Place) {
        if (pickRole != null && teaching == null) {
            scope.launch { pickAs(pickRole, place) }
            return
        }
        (teaching as? TeachStep.PickPlace)?.let { step ->
            // Teaching a word for a particular place: it is stored (so the word has an id to stand for), then taught.
            scope.launch {
                val stored = repository.recordUse(place)
                repository.addAlias(TeachWords.place(step.term, stored, container.clock.instant()))
                teaching = null
                model.field = TextFieldValue(step.term, TextRange(step.term.length))
            }
            return
        }
        if (state.pickStart) {
            // "Choose a start" on the route preview: the trip starts from the place, not from "Your location".
            planner.edit { it.withStart(Stop(place)) }
            navigator.back()
            return
        }
        if (state.pickStop) {
            // "+ Stop" on the route preview: the place joins the trip being planned, and the preview comes back.
            planner.addStop(Stop(place))
            navigator.back()
            return
        }
        // Back from the place card should find the same text in the box.
        navigator.replace(Screen.Search(model.field.text))
        navigator.open(Screen.PlaceCard(place))
    }

    LaunchedEffect(Unit) {
        if (state.voice) {
            startVoice()
        } else {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(sheet) { snapshotFlow { sheet.target }.collect { if (it != SheetHeight.FULL) focusManager.clearFocus() } }
    LaunchedEffect(map) {
        map.events.collect { e ->
            if (e is MapEvent.PinTap && e.group == PinGroups.SEARCH) e.pinId.toIntOrNull()?.let(pinned::getOrNull)?.let(::open)
        }
    }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE); map.setPins(PinGroups.SEARCH, emptyList()) } }

    BackHandler(enabled = voice.active) { voice.cancel() }
    BackHandler(enabled = !voice.active && (teaching != null || yourWords)) {
        val step = teaching
        if (step is TeachStep.PickPlace) model.field = TextFieldValue(step.term, TextRange(step.term.length))
        teaching = null
        yourWords = false
    }
    val panel: (@Composable () -> Unit)? = when {
        voice.active -> {
            {
                VoicePanel(
                    ui = voice.ui,
                    onTap = voice::tap,
                    onDownload = voice::download,
                    onRetry = ::startVoice,
                    onClose = { voice.cancel(); focus.requestFocus(); keyboard?.show() },
                )
            }
        }
        yourWords -> {
            {
                val stored by produceState(emptyMap<String, Place>(), aliases) {
                    value = repository.allStored().associateBy { it.id.toString() }
                }
                YourWordsPanel(
                    aliases = aliases.orEmpty(),
                    places = stored,
                    onRename = { alias, text ->
                        val renamed = TeachWords.rename(alias, text)
                        if (renamed != null) {
                            scope.launch {
                                if (Normalise.compact(alias.term) != Normalise.compact(renamed.term)) repository.deleteAlias(alias.term)
                                repository.addAlias(renamed)
                            }
                        }
                        renamed != null
                    },
                    onDelete = { alias -> scope.launch { repository.deleteAlias(alias.term) } },
                    onDone = { yourWords = false; focus.requestFocus() },
                )
            }
        }
        teaching is TeachStep.Choose -> {
            val term = teaching!!.term
            ({
                ChoosePanel(
                    term = term,
                    onCategory = { key ->
                        scope.launch {
                            repository.addAlias(TeachWords.category(term, key, container.clock.instant()))
                            teaching = null
                        }
                    },
                    onParticularPlace = {
                        teaching = TeachStep.PickPlace(term)
                        model.clear()
                        focus.requestFocus()
                        keyboard?.show()
                    },
                    onCancel = { teaching = null },
                )
            })
        }
        else -> null
    }
    val picking = teaching as? TeachStep.PickPlace

    SearchSheet(
        ui = model.ui,
        field = model.field,
        onFieldChange = {
            if (voice.active) voice.cancel()
            model.field = it
        },
        onFilter = { model.filter = it },
        onOpen = { open(it.place) },
        onFill = { model.fill(it); focus.requestFocus() },
        onShowAll = {
            pinned = model.ui.rows.map { it.place }
            map.setPins(PinGroups.SEARCH, pinned.mapIndexed { i, p -> MapPin(i.toString(), p.point, peach) })
            sheet.target = SheetHeight.HALF
            map.fitBounds(pinned.map { it.point })
        },
        onBack = { navigator.back() },
        onClear = { if (model.field.text.isEmpty()) navigator.back() else { model.clear(); focus.requestFocus() } },
        onDropPin = if (state.pickStop || state.pickStart || pickRole != null) null else ({ navigator.replace(Screen.DroppedPin(model.origin)) }),
        onSearchKey = { keyboard?.hide() },
        placeholder = when {
            picking != null -> "Search for the place you meant"
            state.pickStart -> "Search for a start"
            state.pickStop -> "Search for a stop"
            pickRole != null -> "Search for an address or place"
            else -> "Search places or addresses"
        },
        sheet = sheet,
        panel = panel,
        note = picking?.let { step ->
            {
                PickPlaceNote(step.term, onCancel = {
                    teaching = null
                    model.field = TextFieldValue(step.term, TextRange(step.term.length))
                })
            }
        } ?: pickRole?.let { role ->
            {
                // "Use where I am": the spot itself, with the address standing there when there is one.
                PickHeader(pickTitle(role), onHere = here?.let { point ->
                    {
                        scope.launch {
                            val nearest = model.engine.nearestAddress(point, useOnline = true)
                            pickAs(role, DroppedPinUi.placeFor(point, nearest))
                        }
                    }
                })
            }
        },
        onTeach = if (teaching == null && pickRole == null) ({ term ->
            teaching = TeachStep.Choose(term)
            keyboard?.hide()
            focusManager.clearFocus()
        }) else null,
        onYourWords = if (teaching == null && pickRole == null) ({ yourWords = true; keyboard?.hide(); focusManager.clearFocus() }) else null,
        focusRequester = focus,
        onVisibleHeight = { map.setInsets(MapInsets(bottom = it.value)) },
        onVoice = ::startVoice,
        listening = voice.ui is VoiceUi.Listening,
    )
}

/** Words voice search may join back together, in [Normalise.compact] form. */
private fun knownWords(aliases: List<UserAlias>, places: List<Place>): Set<String> = buildSet {
    addAll(BuiltInAliases.table.keys)
    aliases.forEach { add(Normalise.compact(it.term)) }
    places.forEach { p ->
        val name = p.name ?: return@forEach
        add(Normalise.compact(name))
        addAll(Normalise.words(name))
    }
}

/** Rows the list shows at most before "Show all N results on the map" (ADR 0006 decision 5: "about 8"). */
private const val MAX_ROWS = 8

/**
 * The search sheet itself, stateless so previews can draw it. [keyboardPadding] keeps the box above the keyboard
 * (previews pass the mockup's 262dp keyboard instead).
 */
@Composable
internal fun SearchSheet(
    ui: SearchUi,
    field: TextFieldValue,
    onFieldChange: (TextFieldValue) -> Unit,
    onFilter: (SearchFilter) -> Unit,
    onOpen: (SearchRow) -> Unit,
    onFill: (SearchRow) -> Unit,
    onShowAll: () -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onDropPin: (() -> Unit)?,
    sheet: SheetState,
    modifier: Modifier = Modifier,
    /** Drawn instead of the results (the teach flow's steps, "Your words"). */
    panel: (@Composable () -> Unit)? = null,
    /** A line above the results (teaching a word for a particular place). */
    note: (@Composable () -> Unit)? = null,
    /** "Tell me what you meant" for these words; null hides it. */
    onTeach: ((String) -> Unit)? = null,
    /** Opens "Your words" from the empty box; null hides the link. */
    onYourWords: (() -> Unit)? = null,
    onSearchKey: () -> Unit = {},
    placeholder: String = "Search places or addresses",
    focusRequester: FocusRequester = remember { FocusRequester() },
    keyboardPadding: Modifier = Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    onVisibleHeight: (Dp) -> Unit = {},
    /** The mic in the box; null hides it. */
    onVoice: (() -> Unit)? = null,
    /** Voice search is listening: the mic shows in peach. */
    listening: Boolean = false,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val full = maxHeight - SheetDefaults.FullTopGap
        // How much of the full-height sheet is below the screen; the box stays at the visible bottom.
        var hiddenBelow by remember { mutableStateOf(0.dp) }
        CalmBottomSheet(sheet, onVisibleHeight = { hiddenBelow = (full - it).coerceAtLeast(0.dp); onVisibleHeight(it) }) {
            Column(Modifier.fillMaxSize().padding(bottom = hiddenBelow).then(keyboardPadding)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (f in SearchFilter.entries) {
                        Chip(f.label, style = if (f == ui.filter) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { onFilter(f) })
                    }
                }
                if (ui.offline) {
                    Text("Offline: showing saved places", style = resultLineStyle(), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp))
                }
                if (panel == null) note?.invoke()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val teach = ui.teach?.takeIf { onTeach != null }
                    when {
                        panel != null -> panel()
                        ui.groups.isNotEmpty() -> ResultList(ui, onOpen, onFill, onShowAll, teach?.let { t -> { onTeach?.invoke(t) } }, onYourWords)
                        ui.needsSignal -> Notice("This short link needs signal to open.")
                        ui.noMatch -> Column {
                            Notice(
                                "No match for \u2018${ui.text}\u2019",
                                linkIcon = CalmIcons.Pin,
                                link = onDropPin?.let { "Drop a pin instead" },
                                onLink = onDropPin ?: {},
                            )
                            if (teach != null) TeachLink(teach) { onTeach?.invoke(teach) }
                        }
                    }
                }
                SearchBox(
                    field, onFieldChange, onBack, onClear, onSearchKey, focusRequester, placeholder, onVoice, listening,
                    // Typing again from the half sheet brings the list back up above the keyboard.
                    onFocused = { if (sheet.target != SheetHeight.FULL) sheet.target = SheetHeight.FULL },
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                )
            }
        }
    }
}

/** The grouped rows that fit, then the "Show all" link (mockup 02). */
@Composable
private fun ResultList(
    ui: SearchUi,
    onOpen: (SearchRow) -> Unit,
    onFill: (SearchRow) -> Unit,
    onShowAll: () -> Unit,
    onTeach: (() -> Unit)? = null,
    onYourWords: (() -> Unit)? = null,
) {
    var budget = MAX_ROWS
    val items = buildList {
        for ((i, g) in ui.groups.withIndex()) {
            if (budget == 0) break
            add(ListItem.Header(g, first = i == 0))
            g.rows.take(budget).forEach { add(ListItem.Result(it)) }
            budget -= minOf(budget, g.rows.size)
        }
    }
    FittingList(
        items = items,
        totalRows = ui.total,
        item = { item ->
            when (item) {
                is ListItem.Header -> GroupHeader(item.group, item.first, ui.fromMapCentre && !ui.suggestions)
                is ListItem.Result -> ResultRow(item.row, onOpen = { onOpen(item.row) }, onFill = { onFill(item.row) })
            }
        },
        footer = {
            Column {
                if (!ui.suggestions) ShowAllLink(ui.total, onShowAll)
                if (!ui.suggestions && onTeach != null) ui.teach?.let { TeachLink(it, onTeach) }
                if (ui.suggestions && onYourWords != null) PeachLink("Your words", CalmIcons.Edit, onYourWords)
            }
        },
    )
}

private sealed interface ListItem {
    data class Header(val group: RowGroup, val first: Boolean) : ListItem
    data class Result(val row: SearchRow) : ListItem
}

/**
 * Places [items] top down while they fit above the [footer], then the footer straight after them: the list never
 * scrolls, as in mockup 02, and "Show all" takes the rest to the map. A header with no row under it is dropped. When
 * rows are left out, the last one shown is dimmed to 75% (the mockup's fading Balmain row).
 */
@Composable
private fun FittingList(
    items: List<ListItem>,
    totalRows: Int,
    item: @Composable (ListItem) -> Unit,
    footer: @Composable () -> Unit,
) {
    Layout(content = { items.forEach { Box { item(it) } }; footer() }) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(minWidth = width, maxWidth = width)
        val footerPlaceable = measurables.last().measure(loose)
        val room = constraints.maxHeight - footerPlaceable.height
        val placed = mutableListOf<Pair<ListItem, androidx.compose.ui.layout.Placeable>>()
        var used = 0
        for ((i, m) in measurables.dropLast(1).withIndex()) {
            val p = m.measure(loose)
            if (used + p.height > room) break
            placed += items[i] to p
            used += p.height
        }
        while (placed.isNotEmpty() && placed.last().first is ListItem.Header) used -= placed.removeAt(placed.lastIndex).second.height
        val shown = placed.count { it.first is ListItem.Result }
        val dimLast = shown < totalRows
        layout(width, (used + footerPlaceable.height).coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            placed.forEachIndexed { i, (kind, p) ->
                if (dimLast && i == placed.lastIndex && kind is ListItem.Result) p.placeWithLayer(0, y) { alpha = 0.75f } else p.place(0, y)
                y += p.height
            }
            if (shown > 0) footerPlaceable.place(0, y)
        }
    }
}

/** `.label` group header ("PLACE", "ADDRESSES"), with mockup 02's "closest first" note on the right. */
@Composable
private fun GroupHeader(group: RowGroup, first: Boolean, fromMapCentre: Boolean) {
    val label = M.type.eyebrow.copy(letterSpacing = 0.14.em)
    val note = listOfNotNull(
        "closest first".takeIf { group.closestFirst },
        "from map centre".takeIf { first && fromMapCentre },
    ).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (first) 10.dp else 8.dp, bottom = 4.dp)) {
        Text(group.title.uppercase(), style = label, modifier = Modifier.weight(1f))
        // Debug builds: a hidden long press on "from map centre" builds Melbourne's search index on the phone.
        val context = LocalContext.current
        val debugBuild = if (BuildConfig.DEBUG && first && fromMapCentre) {
            Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { DebugIndexBuild.start(context) }) }
        } else {
            Modifier
        }
        if (note.isNotEmpty()) Text(note, style = label.copy(letterSpacing = 0.06.em, fontWeight = FontWeight.SemiBold), modifier = debugBuild)
    }
}

/** "Show all 14 results on the map": peach, 14sp bold, the map icon. */
@Composable
private fun ShowAllLink(total: Int, onClick: () -> Unit) {
    PeachLink(if (total == 1) "Show it on the map" else "Show all $total results on the map", CalmIcons.Map, onClick)
}

@Composable
internal fun PeachLink(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 20.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
        Text(text, style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 17.sp, color = c.accent))
    }
}

/** No rows: what happened, and a way on (ADR 0006 decision 7). */
@Composable
private fun Notice(text: String, linkIcon: androidx.compose.ui.graphics.vector.ImageVector? = null, link: String? = null, onLink: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(text, style = resultTitleStyle(), modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp))
        if (link != null && linkIcon != null) PeachLink(link, linkIcon, onLink)
    }
}

/**
 * The focused search box at the bottom of the sheet: mockup 02's `.searchbar` on the ground colour with a peach
 * edge and no shadow, back arrow, the typed text with a peach caret, and a clear button.
 */
@Composable
private fun SearchBox(
    field: TextFieldValue,
    onFieldChange: (TextFieldValue) -> Unit,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onSearchKey: () -> Unit,
    focusRequester: FocusRequester,
    placeholder: String,
    onVoice: (() -> Unit)?,
    listening: Boolean,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = M.colors
    val shape = RoundedCornerShape(29.dp)
    Row(
        modifier.fillMaxWidth().height(58.dp).background(c.background, shape).border(1.dp, c.accent, shape)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(CalmIcons.Back, "Back", tint = c.ink2, modifier = Modifier.size(22.dp).clip(CircleShape).clickable(onClick = onBack))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = field,
                onValueChange = onFieldChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 21.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { onSearchKey() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onFocusChanged { if (it.isFocused) onFocused() },
            )
            if (field.text.isEmpty()) Text(placeholder, style = M.type.search, maxLines = 1)
        }
        if (onVoice != null) {
            // Home's search bar has the same mic (mockup 01); peach while listening.
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onVoice),
                contentAlignment = Alignment.Center,
            ) {
                Icon(CalmIcons.Mic, "Voice search", tint = if (listening) c.accentIcon else c.ink2, modifier = Modifier.size(22.dp))
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClear),
            contentAlignment = Alignment.Center,
        ) {
            Icon(CalmIcons.Close, "Clear", tint = c.ink2, modifier = Modifier.size(22.dp))
        }
    }
}
