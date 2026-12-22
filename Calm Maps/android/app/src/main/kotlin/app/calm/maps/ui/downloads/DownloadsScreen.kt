package app.calm.maps.ui.downloads

import androidx.activity.compose.BackHandler
import app.calm.maps.ui.theme.CalmShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.AreaSuggestions
import app.calm.maps.core.offline.DownloadedArea
import app.calm.maps.core.offline.PlaceAnchor
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.HomeAddressState
import app.calm.maps.data.index.HomeAddressStatus
import app.calm.maps.data.index.HomeAddresses
import app.calm.maps.data.offline.CityCandidate
import app.calm.maps.data.offline.CityDownloadEntity
import app.calm.maps.data.offline.CityDownloads
import app.calm.maps.data.offline.CityLookup
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.CityPartEntity
import app.calm.maps.data.offline.CityWithParts
import app.calm.maps.data.offline.DownloadEstimate
import app.calm.maps.data.offline.PartState
import app.calm.maps.data.offline.SuggestedPlace
import app.calm.maps.data.offline.SuggestedPlaces
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.data.location.PlatformLocationSource
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.components.CalmBottomSheet
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.components.TopScrim
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.ListColours
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** The download being considered before it starts: what it is, and its size once worked out. */
data class PendingDownload(val name: String, val detail: String, val area: Bbox, val kind: String, val estimate: Estimate = Estimate.Working) {
    sealed interface Estimate {
        data object Working : Estimate
        data class Ready(val value: DownloadEstimate) : Estimate
        data class AlreadyCovered(val by: String) : Estimate
        data class Failed(val why: String) : Estimate
    }
}

/**
 * Offline maps: the city downloads on the phone (size, last updated, Update, Delete, the camera lists that came with
 * them) and adding one (search a place, take what's on screen, or a suggestion from where the phone is and the places
 * the user goes), with the size shown before anything downloads
 * (spec "Download screen", ADR 0005 decision 8). Not in the mockups; built from their parts in the layers sheet's
 * shape (mockup 07): the sheet, `.lrow` rows with tiles, chips, the toggle and the peach button.
 * Reached from Layers ("Offline maps"), Home's profile button and Home's addresses tip.
 *
 * The home state's addresses ([HomeAddresses]) are the first row: nothing downloads until Get is tapped. "Credits" at
 * the foot turns the sheet into the list of data credits ([DataCredits]).
 */
@Composable
fun DownloadsScreen(navigator: Navigator) {
    val map = LocalMapController.current
    val context = LocalContext.current
    val downloads = remember { CityDownloads.get(context) }
    val lookup = remember { CityLookup() }
    val scope = rememberCoroutineScope()
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF, SheetHeight.FULL))
    var visible by remember { mutableStateOf(0.dp) }
    DisposableEffect(Unit) { onDispose { map.setInsets(MapInsets.NONE) } }

    val cities by downloads.cities.collectAsState(initial = emptyList())
    val mobileData by downloads.mobileDataAllowed.collectAsState()
    val mobileDataCities by downloads.mobileDataCities.collectAsState()
    // Update asks the sources first (a few seconds), then says what it found under the row.
    var checking by remember { mutableStateOf(emptySet<String>()) }
    var updateNotes by remember { mutableStateOf(emptyMap<String, String>()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CityCandidate>>(emptyList()) }
    var searchNote by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<PendingDownload?>(null) }
    var freeBytes by remember { mutableStateOf(downloads.freeBytes()) }
    val homeAddresses = remember { HomeAddresses.get(context) }
    val addresses by homeAddresses.status.collectAsState()
    val addressesState by homeAddresses.state.collectAsState()
    var showCredits by remember { mutableStateOf(false) }
    BackHandler(enabled = showCredits) { showCredits = false }
    // Camera lists follow downloads; the city rows say which states came with each.
    val driving = remember { DrivingData.get(context) }
    val cameraStates by driving.settings.enabledStates.collectAsState()
    val drivingData by driving.cameras.data.collectAsState(initial = app.calm.maps.data.driving.DrivingDataSnapshot.EMPTY)
    val camerasHeld = remember(drivingData) {
        drivingData.states.associate { it.state to CamerasHeld.of(it.types, it.usage?.latestDay) }
    }

    // Suggested: the area the phone is in, then the areas of Home, Work, saved and recent places (AreaSuggestions).
    val container = LocalAppContainer.current
    val location = container.location
    val home by container.savedPlaces.home.collectAsState(initial = null)
    val work by container.savedPlaces.work.collectAsState(initial = null)
    val savedPlaces by container.savedPlaces.places.collectAsState(initial = emptyList())
    val recents by container.savedPlaces.recents.collectAsState(initial = emptyList())
    var locationAllowed by remember { mutableStateOf(location.hasPermission()) }
    var here by remember { mutableStateOf<LatLng?>(null) }
    var hereLooked by remember { mutableStateOf(false) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed = location.hasPermission()
    }
    LaunchedEffect(locationAllowed) {
        if (locationAllowed) here = (location.lastKnown(SUGGEST_FIX_AGE_MILLIS) ?: location.current())?.position
        hereLooked = true
    }
    var suggestions by remember { mutableStateOf<List<SuggestedPlace>>(emptyList()) }
    var noAnchors by remember { mutableStateOf(false) }
    val named = remember { mutableMapOf<LatLng, CityCandidate>() }
    val downloadedAreas = cities.map { DownloadedArea(it.city.name, it.city.area) }
    LaunchedEffect(here, home, work, savedPlaces, recents, downloadedAreas) {
        val anchors = buildList {
            here?.let { add(PlaceAnchor(it, PlaceAnchor.Kind.HERE)) }
            home?.let { add(PlaceAnchor(it.point, PlaceAnchor.Kind.HOME)) }
            work?.let { add(PlaceAnchor(it.point, PlaceAnchor.Kind.WORK)) }
            savedPlaces.forEach { add(PlaceAnchor(it.point, PlaceAnchor.Kind.SAVED)) }
            recents.take(SUGGEST_RECENTS).forEach { add(PlaceAnchor(it.point, PlaceAnchor.Kind.RECENT)) }
        }
        noAnchors = anchors.isEmpty()
        val picked = AreaSuggestions.suggest(anchors, downloadedAreas)
        suggestions = SuggestedPlaces.known(picked) // at once; places outside the list need a name from Photon
        suggestions = SuggestedPlaces.resolve(picked, downloadedAreas) { point ->
            named[point] ?: lookup.at(point)?.also { named[point] = it }
        }
    }
    val suggestionsNote = when {
        !noAnchors -> null
        !locationAllowed -> "Allow location to see suggestions"
        hereLooked -> "Suggestions show once the phone knows where you are"
        else -> null
    }

    // A file built by the debug trigger, or one that went missing; then whether a newer G-NAF release is out.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            homeAddresses.refreshFromDisk()
            // On screen, so a download whose job was lost is scheduled again, and a plain job is made user-initiated
            // (no 10-minute limit), which Android only allows while the app is visible.
            runCatching {
                downloads.reconcileJobs(onScreen = true)
                homeAddresses.reconcileJob(downloads.mobileDataAllowed.value, onScreen = true)
            }
        }
        homeAddresses.checkForUpdate()
    }

    // Typing pauses, then Photon is asked (the same fair use as search: 400 ms, 2+ characters).
    LaunchedEffect(query) {
        results = emptyList()
        searchNote = null
        if (query.trim().length < 2) return@LaunchedEffect
        delay(400)
        try {
            results = lookup.find(query)
            if (results.isEmpty()) searchNote = "No city or region called \"${query.trim()}\""
        } catch (e: Exception) {
            searchNote = "Can't search without a connection"
        }
    }
    // A chosen area is framed on the map, then sized from the map build's directories.
    LaunchedEffect(pending?.area) {
        val p = pending ?: return@LaunchedEffect
        if (p.estimate != PendingDownload.Estimate.Working) return@LaunchedEffect
        map.fitBounds(listOf(LatLng(p.area.south, p.area.west), LatLng(p.area.north, p.area.east)))
        val covered = downloads.coveredBy(p.area)
        val estimate = when {
            covered != null -> PendingDownload.Estimate.AlreadyCovered(covered.city.name)
            else -> try {
                PendingDownload.Estimate.Ready(downloads.estimate(p.area))
            } catch (e: Exception) {
                PendingDownload.Estimate.Failed("Can't work out the size without a connection")
            }
        }
        freeBytes = downloads.freeBytes()
        if (pending?.area == p.area) pending = p.copy(estimate = estimate)
    }

    Box(Modifier.fillMaxSize()) {
        TopScrim(Modifier.align(Alignment.TopCenter))
        CalmBottomSheet(
            sheet,
            halfFraction = HALF_FRACTION,
            onVisibleHeight = { visible = it; map.setInsets(MapInsets(bottom = it.value)) },
        ) {
            if (showCredits) {
                CreditsSheetContent(visibleHeight = visible, onBack = { showCredits = false })
                return@CalmBottomSheet
            }
            DownloadsSheetContent(
                cities = cities,
                addresses = addresses,
                stateCode = addressesState,
                freeBytes = freeBytes,
                mobileData = mobileData,
                mobileDataCities = mobileDataCities,
                checking = checking,
                updateNotes = updateNotes,
                query = query,
                results = results,
                searchNote = searchNote,
                pending = pending,
                suggestions = suggestions,
                suggestionsNote = suggestionsNote,
                cameraStates = cameraStates,
                camerasHeld = camerasHeld,
                visibleHeight = visible,
                onClose = { navigator.back() },
                onQuery = { query = it },
                onPick = { c ->
                    pending = PendingDownload(c.name, c.detail, c.area, CityDownloads.KIND_LISTED)
                    query = ""
                },
                onSuggestion = { p -> pending = PendingDownload(p.name, p.detail, p.area, CityDownloads.KIND_LISTED) },
                onSuggestionsNote = if (!locationAllowed) ({ askLocation.launch(PlatformLocationSource.PERMISSIONS) }) else null,
                onOnScreen = {
                    val area = map.visibleArea()
                    pending = if (area != null) PendingDownload("Map area", "What's on screen now", area, CityDownloads.KIND_DRAWN)
                    else null
                },
                onConfirm = {
                    val p = pending ?: return@DownloadsSheetContent
                    pending = null
                    scope.launch { downloads.add(p.name, p.area, p.kind) }
                },
                onCancel = { pending = null },
                onUpdate = { id ->
                    if (id !in checking) scope.launch {
                        checking = checking + id
                        updateNotes = updateNotes - id
                        val outcome = try {
                            downloads.update(id)
                        } finally {
                            checking = checking - id
                        }
                        val note = DownloadsText.updateNote(outcome) ?: return@launch
                        updateNotes = updateNotes + (id to note)
                        delay(UPDATE_NOTE_MILLIS)
                        if (updateNotes[id] == note) updateNotes = updateNotes - id
                    }
                },
                onBuildRoutesNow = { id -> scope.launch { downloads.buildRoutesNow(id) } },
                onMobileDataFor = { id -> scope.launch { downloads.useMobileDataFor(id) } },
                onDelete = { id -> scope.launch { downloads.delete(id); freeBytes = downloads.freeBytes() } },
                onShow = { c -> map.fitBounds(listOf(LatLng(c.city.south, c.city.west), LatLng(c.city.north, c.city.east))) },
                onMobileData = { on ->
                    scope.launch { downloads.setMobileDataAllowed(on) }
                    homeAddresses.mobileDataChanged(on)
                },
                onGetAddresses = { homeAddresses.get(mobileData) },
                onDeleteAddresses = { scope.launch { homeAddresses.delete(); freeBytes = downloads.freeBytes() } },
                onCredits = { showCredits = true },
            )
        }
    }
}

/** The sheet below its handle; stateless, so previews can draw it. */
@Composable
fun DownloadsSheetContent(
    cities: List<CityWithParts>,
    addresses: HomeAddressStatus,
    /** The addresses' state (`SA`), or null while no home state is known: then there's no addresses row. */
    stateCode: String?,
    freeBytes: Long,
    mobileData: Boolean,
    mobileDataCities: Set<String> = emptySet(),
    checking: Set<String> = emptySet(),
    updateNotes: Map<String, String> = emptyMap(),
    query: String,
    results: List<CityCandidate>,
    searchNote: String?,
    pending: PendingDownload?,
    suggestions: List<SuggestedPlace>,
    suggestionsNote: String?,
    cameraStates: Set<AuState>,
    camerasHeld: Map<AuState, CamerasHeld> = emptyMap(),
    visibleHeight: Dp,
    onClose: () -> Unit,
    onQuery: (String) -> Unit,
    onPick: (CityCandidate) -> Unit,
    onSuggestion: (SuggestedPlace) -> Unit,
    onSuggestionsNote: (() -> Unit)?,
    onOnScreen: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onUpdate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onShow: (CityWithParts) -> Unit,
    onBuildRoutesNow: (String) -> Unit = {},
    onMobileDataFor: (String) -> Unit = {},
    onMobileData: (Boolean) -> Unit,
    onGetAddresses: () -> Unit,
    onDeleteAddresses: () -> Unit,
    onCredits: () -> Unit,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val c = M.colors
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val used = cities.sumOf { it.totalSize }
    Box(Modifier.fillMaxWidth().height((visibleHeight - HANDLE_HEIGHT).coerceAtLeast(0.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // Header: eyebrow, title, close (as the layers sheet).
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("OFFLINE", style = M.type.eyebrow)
                    Text("Offline maps", style = M.type.title.copy(fontSize = 26.sp, lineHeight = 29.sp), modifier = Modifier.padding(top = 3.dp))
                    Text(
                        buildString {
                            if (cities.isNotEmpty()) append("${DownloadsText.size(used)} used · ")
                            append("${DownloadsText.size(freeBytes)} free on this phone")
                        },
                        style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Box(
                    Modifier.padding(top = 4.dp).size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(CalmIcons.Close, "Close", tint = c.ink, modifier = Modifier.size(18.dp))
                }
            }

            if (stateCode != null) {
                SectionLabel("Addresses", top = 14.dp)
                AddressesRow(addresses, stateCode, mobileData, today, zone, onGetAddresses, onDeleteAddresses)
            }

            if (pending != null) PendingCard(pending, freeBytes, onConfirm, onCancel)

            if (cities.isNotEmpty()) {
                SectionLabel("On this phone", top = 14.dp)
                for (city in cities) {
                    val id = city.city.id
                    CityRow(
                        city, cameraStates, camerasHeld, mobileData || id in mobileDataCities, id in checking, updateNotes[id],
                        today, zone, onUpdate, onDelete, onShow, onBuildRoutesNow, onMobileDataFor,
                    )
                }
            }

            SectionLabel("Add a city", top = 14.dp)
            // The search has a box of its own, with its results inside it, so it doesn't run into the rows below.
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), padding = 6.dp) {
                SearchField(query, onQuery)
                for (r in results) {
                    Row(
                        Modifier.fillMaxWidth().clip(CalmShape(16.dp)).clickable { onPick(r) }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Tile(CalmIcons.Pin, fill = c.surface, tint = c.ink2)
                        Column(Modifier.weight(1f)) {
                            Text(r.name, style = rowTitle.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (r.detail.isNotEmpty()) Text(r.detail, style = rowSub.copy(color = c.ink2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(CalmIcons.Chevron, null, tint = c.ink2, modifier = Modifier.size(20.dp))
                    }
                }
                if (searchNote != null) {
                    Text(searchNote, style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
            Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).clip(CARD_SHAPE).clickable(onClick = onOnScreen)) {
                DownloadRow(
                    icon = DownloadsIcons.Frame, tileFill = c.accent.copy(alpha = 0.16f), tileTint = c.accentIcon,
                    title = "Download what's on screen", subtitle = "The map area you can see now",
                    horizontalPadding = 14.dp,
                ) {
                    Icon(CalmIcons.Chevron, null, tint = c.ink2, modifier = Modifier.size(20.dp))
                }
            }

            if (suggestions.isNotEmpty() || suggestionsNote != null) SectionLabel("Suggested", top = 16.dp)
            if (suggestions.isNotEmpty()) {
                Row(
                    Modifier.padding(top = 8.dp).fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    for (p in suggestions) Chip(p.chip, style = ChipStyle.SOFT, onClick = { onSuggestion(p) })
                }
            } else if (suggestionsNote != null) {
                Text(
                    suggestionsNote,
                    style = rowSub.copy(color = if (onSuggestionsNote != null) c.accentIcon else c.ink2, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp)
                        .then(if (onSuggestionsNote != null) Modifier.clickable(onClick = onSuggestionsNote) else Modifier),
                )
            }

            SectionLabel("Downloading", top = 14.dp)
            DownloadRow(
                icon = DownloadsIcons.Signal, tileFill = ListColours.Blue.copy(alpha = 0.18f), tileTint = ListColours.Blue,
                title = "Use mobile data",
                subtitle = if (mobileData) "Downloads use any connection" else "Off: downloads wait for Wi-Fi",
            ) {
                Toggle(on = mobileData, onChange = onMobileData)
            }
            Text(
                "A downloaded city's map, search and directions work with no signal (its route files build on Wi-Fi while charging, " +
                    "or straight away with Build routes now). Maps come " +
                    "from Protomaps (© OpenStreetMap contributors) and are cut on this phone.",
                style = rowSub.copy(color = c.ink2),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 10.dp),
            )
            DownloadRow(
                icon = DownloadsIcons.Info, tileFill = c.surface2, tileTint = c.ink2,
                title = "Credits", subtitle = "Where the maps, addresses and camera lists come from",
                modifier = Modifier.padding(top = 6.dp).clickable(onClick = onCredits),
            ) {
                Icon(CalmIcons.Chevron, null, tint = c.ink2, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(FADE_HEIGHT + navBottom))
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(FADE_HEIGHT)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.8f to c.surface)),
        )
    }
}

/**
 * The home state's addresses: what they are and how big before anything downloads (Get), then progress, then size,
 * release and age with Update and Delete.
 */
@Composable
private fun AddressesRow(
    s: HomeAddressStatus,
    stateCode: String,
    mobileData: Boolean,
    today: LocalDate,
    zone: ZoneId,
    onGet: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = M.colors
    val stateName = HomeAddresses.nameOf(stateCode)
    var confirmDelete by remember { mutableStateOf(false) }
    val busy = s.state == HomeAddressState.QUEUED || s.state == HomeAddressState.RUNNING
    Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tile(
                CalmIcons.Pin,
                fill = if (s.onPhone) ListColours.Green.copy(alpha = 0.18f) else c.accent.copy(alpha = 0.16f),
                tint = if (s.onPhone) ListColours.Green else c.accentIcon,
            )
            Column(Modifier.weight(1f)) {
                Text("$stateName's addresses", style = rowTitle.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    DownloadsText.addresses(s, stateName, HomeAddresses.estimatedBytes(stateCode), mobileData, today, zone),
                    style = rowSub.copy(color = if (s.state == HomeAddressState.FAILED) c.accentIcon else c.ink2),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            when {
                s.state == HomeAddressState.NONE -> Chip("Get", style = ChipStyle.ON, icon = DownloadsIcons.Download, onClick = onGet)
                s.state == HomeAddressState.FAILED -> Chip("Try again", style = ChipStyle.SOFT, onClick = onGet)
                s.state == HomeAddressState.READY -> Chip("Update", style = ChipStyle.SOFT, icon = DownloadsIcons.Refresh, onClick = onGet)
            }
            if (s.onPhone || busy) {
                Box(
                    Modifier.size(34.dp).border(1.dp, c.hairline, CircleShape).clip(CircleShape).clickable { confirmDelete = !confirmDelete },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(DownloadsIcons.Trash, "Delete $stateName's addresses", tint = c.ink2, modifier = Modifier.size(17.dp))
                }
            }
        }
        DownloadsText.addressesProgress(s)?.let { fraction -> ProgressBar(fraction, Modifier.padding(start = 56.dp, top = 8.dp)) }
        if (s.state == HomeAddressState.NONE) {
            Text(
                "Best while charging · ${if (mobileData) "uses any connection" else "waits for Wi-Fi"}",
                style = rowSub.copy(fontSize = 11.5.sp, color = c.ink2),
                modifier = Modifier.padding(start = 56.dp, top = 4.dp),
            )
        }
        if (confirmDelete) {
            Row(
                Modifier.padding(start = 56.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (busy && !s.onPhone) "Stop the download?" else "Delete? Search goes back to online addresses.",
                    style = rowSub.copy(color = c.ink), modifier = Modifier.weight(1f),
                )
                Chip("Delete", style = ChipStyle.ON, onClick = { confirmDelete = false; onDelete() })
                Chip("Keep", onClick = { confirmDelete = false })
            }
        }
    }
}

/** The Credits sheet: every data source, what the app takes from it, and its credit and licence. */
@Composable
fun CreditsSheetContent(visibleHeight: Dp, onBack: () -> Unit) {
    val c = M.colors
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxWidth().height((visibleHeight - HANDLE_HEIGHT).coerceAtLeast(0.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("OFFLINE MAPS", style = M.type.eyebrow)
                    Text("Credits", style = M.type.title.copy(fontSize = 26.sp, lineHeight = 29.sp), modifier = Modifier.padding(top = 3.dp))
                    Text("The data Calm Maps uses, and who made it", style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 4.dp))
                }
                Box(
                    Modifier.padding(top = 4.dp).size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(CalmIcons.Back, "Back to offline maps", tint = c.ink, modifier = Modifier.size(18.dp))
                }
            }
            for (credit in DataCredits.all) {
                Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 14.dp)) {
                    Text(credit.source, style = rowTitle.copy(color = c.ink))
                    Text(credit.use, style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
                    Text(credit.line, style = rowSub.copy(color = c.ink), modifier = Modifier.padding(top = 4.dp))
                    credit.licence?.let { Text(it, style = rowSub.copy(fontSize = 11.5.sp, color = c.ink2), modifier = Modifier.padding(top = 2.dp)) }
                }
            }
            Spacer(Modifier.height(FADE_HEIGHT + navBottom))
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(FADE_HEIGHT)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.8f to c.surface)),
        )
    }
}

/** The chosen area before it downloads: its name, the size from the build's directories, and Download / Cancel. */
@Composable
private fun PendingCard(p: PendingDownload, freeBytes: Long, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(22.dp)
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp).fillMaxWidth()
            .background(c.surface2, shape).border(1.dp, c.hairline, shape).padding(16.dp),
    ) {
        Text(p.name, style = rowTitle.copy(fontSize = 17.sp, color = c.ink))
        Text(p.detail, style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
        val line = when (val e = p.estimate) {
            PendingDownload.Estimate.Working -> "Working out the size…"
            is PendingDownload.Estimate.Ready ->
                if (e.value.fits) "About ${DownloadsText.size(e.value.mapBytes)} · ${DownloadsText.size(freeBytes)} free"
                else "Needs ${DownloadsText.size(e.value.mapBytes)}; only ${DownloadsText.size(freeBytes)} free"
            is PendingDownload.Estimate.AlreadyCovered -> "Already on the phone, inside ${e.by}"
            is PendingDownload.Estimate.Failed -> e.why
        }
        Text(line, style = rowTitle.copy(fontSize = 14.sp, color = c.ink), modifier = Modifier.padding(top = 10.dp))
        Text(
            "Map, search and directions work here online without it. Download it to use them with no signal.",
            style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 4.dp),
        )
        val ready = (p.estimate as? PendingDownload.Estimate.Ready)?.value?.takeIf { it.fits }
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (ready != null) {
                PrimaryButton("Download", onConfirm, Modifier.weight(1f), icon = DownloadsIcons.Download)
            }
            Chip("Use online", style = ChipStyle.OUTLINED, onClick = onCancel)
        }
    }
}

/**
 * One downloaded city: name, size and age (or progress), what works offline, and Update / Delete. A row waiting for
 * Wi-Fi offers mobile data for just this download; routes waiting for Wi-Fi and charging can be built now.
 *
 * @param mobileData whether this download may use mobile data (all downloads, or this one).
 * @param checking Update is asking the sources whether anything is newer.
 * @param note what the last Update found ("Map is up to date").
 */
@Composable
private fun CityRow(
    city: CityWithParts,
    cameraStates: Set<AuState>,
    camerasHeld: Map<AuState, CamerasHeld>,
    mobileData: Boolean,
    checking: Boolean,
    note: String?,
    today: LocalDate,
    zone: ZoneId,
    onUpdate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onShow: (CityWithParts) -> Unit,
    onBuildRoutesNow: (String) -> Unit,
    onMobileDataFor: (String) -> Unit,
) {
    val c = M.colors
    var confirmDelete by remember(city.city.id) { mutableStateOf(false) }
    val map = city.part(CityPart.MAP)
    val busy = map?.state == PartState.RUNNING || map?.state == PartState.QUEUED
    val ready = city.city.updatedAt > 0
    Column(Modifier.fillMaxWidth().clickable { onShow(city) }.padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tile(
                if (ready) CalmIcons.Map else DownloadsIcons.Download,
                fill = if (ready) ListColours.Green.copy(alpha = 0.18f) else c.accent.copy(alpha = 0.16f),
                tint = if (ready) ListColours.Green else c.accentIcon,
            )
            Column(Modifier.weight(1f)) {
                Text(city.city.name, style = rowTitle.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (checking) "Checking for a newer map…" else DownloadsText.status(city, mobileData, today, zone),
                    style = rowSub.copy(color = if (map?.state == PartState.FAILED && !checking) c.accentIcon else c.ink2),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (!busy && ready && !checking) Chip("Update", style = ChipStyle.SOFT, icon = DownloadsIcons.Refresh, onClick = { onUpdate(city.city.id) })
            if (map?.state == PartState.FAILED && !checking) Chip("Try again", style = ChipStyle.SOFT, onClick = { onUpdate(city.city.id) })
            Box(
                Modifier.size(34.dp).border(1.dp, c.hairline, CircleShape).clip(CircleShape).clickable { confirmDelete = !confirmDelete },
                contentAlignment = Alignment.Center,
            ) {
                Icon(DownloadsIcons.Trash, "Delete ${city.city.name}", tint = c.ink2, modifier = Modifier.size(17.dp))
            }
        }
        DownloadsText.progress(city)?.let { fraction -> ProgressBar(fraction, Modifier.padding(start = 56.dp, top = 8.dp)) }
        if (note != null) {
            Text(note, style = rowSub.copy(color = c.ink, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(start = 56.dp, top = 4.dp))
        }
        if (DownloadsText.waitsForWifi(city, mobileData)) {
            Chip(
                "Use mobile data for this one", style = ChipStyle.SOFT, icon = DownloadsIcons.Signal,
                modifier = Modifier.padding(start = 56.dp, top = 8.dp), onClick = { onMobileDataFor(city.city.id) },
            )
        }
        Text(DownloadsText.parts(city), style = rowSub.copy(fontSize = 11.5.sp, color = c.ink2), modifier = Modifier.padding(start = 56.dp, top = 4.dp))
        if (DownloadsText.canBuildRoutesNow(city)) {
            Row(
                Modifier.padding(start = 56.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Chip("Build routes now", style = ChipStyle.SOFT, onClick = { onBuildRoutesNow(city.city.id) })
                Text(DownloadsText.BUILD_NOW_NOTE, style = rowSub.copy(fontSize = 11.5.sp, color = c.ink2), modifier = Modifier.weight(1f))
            }
        }
        DownloadsText.cameras(city.city.area, cameraStates, camerasHeld)?.let {
            Text(it, style = rowSub.copy(fontSize = 11.5.sp, color = c.ink2), modifier = Modifier.padding(start = 56.dp, top = 2.dp))
        }
        if (confirmDelete) {
            Row(
                Modifier.padding(start = 56.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Delete from the phone?", style = rowSub.copy(color = c.ink), modifier = Modifier.weight(1f))
                Chip("Delete", style = ChipStyle.ON, onClick = { confirmDelete = false; onDelete(city.city.id) })
                Chip("Keep", onClick = { confirmDelete = false })
            }
        }
    }
}

/** A thin peach bar on a hairline track. */
@Composable
private fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = CalmShape(2.dp)
    Box(modifier.fillMaxWidth().height(4.dp).background(c.hairline, shape)) {
        Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(c.accent, shape))
    }
}

/** The mockups' search bar shape, set into its card: a peach search icon, Inter placeholder. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val c = M.colors
    val shape = CalmShape(24.dp)
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .background(c.surface, shape).border(1.dp, c.hairline, shape).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(CalmIcons.Search, null, tint = c.accentIcon, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("City, region or state", style = M.type.search)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = M.type.search.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(CalmIcons.Close, "Clear", tint = c.ink2, modifier = Modifier.size(18.dp).clip(CircleShape).clickable { onQuery("") })
        }
    }
}

/** A Meridian card in the sheet: surface2, a hairline edge, 22 dp corners (as the pending download's card). */
@Composable
private fun Card(modifier: Modifier = Modifier, padding: Dp = 0.dp, content: @Composable () -> Unit) {
    val c = M.colors
    Column(modifier.fillMaxWidth().background(c.surface2, CARD_SHAPE).border(1.dp, c.hairline, CARD_SHAPE).padding(padding)) {
        content()
    }
}

/** `.lrow` from the layers sheet: tile, title and muted line, something at the end. */
@Composable
private fun DownloadRow(
    icon: ImageVector,
    tileFill: Color,
    tileTint: Color,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 22.dp,
    end: @Composable () -> Unit,
) {
    val c = M.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tile(icon, fill = tileFill, tint = tileTint)
        Column(Modifier.weight(1f)) {
            Text(title, style = rowTitle.copy(color = c.ink))
            Text(subtitle, style = rowSub.copy(color = c.ink2), modifier = Modifier.padding(top = 2.dp))
        }
        end()
    }
}

/** `.label`: 11sp bold caps, 0.14em apart, muted. */
@Composable
private fun SectionLabel(text: String, top: Dp) {
    Text(text.uppercase(), style = M.type.eyebrow.copy(letterSpacing = 0.14.em), modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = top))
}

/** Icons for this screen, drawn like the mockups' line icons. */
internal object DownloadsIcons {
    val Download = CalmIcons.line("M12,4 v11 M7,10.5 l5,5 5,-5", "M5,19.5 h14")
    val Refresh = CalmIcons.line("M19.5,12 a7.5,7.5 0 1 1 -2.2,-5.3", "M19.5,4.5 v4 h-4")
    val Trash = CalmIcons.line("M5,7 h14 M10,7 V4.5 h4 V7", "M6.5,7 l1,13 h9 l1,-13", "M10.5,11 v5.5 M13.5,11 v5.5")
    val Frame = CalmIcons.line("M4,9 V4 h5 M15,4 h5 v5 M20,15 v5 h-5 M9,20 H4 v-5")
    val Signal = CalmIcons.line("M5,19 v-3 M10,19 v-6 M15,19 v-9 M20,19 V5")
    val Info = CalmIcons.line(CalmIcons.circle(12f, 12f, 9f), "M12,11 v5.5 M12,7.6 v0.4")
}

private val rowTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 19.sp)
private val rowSub = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 15.sp)

/** The layers sheet's height (mockup 07): the two Map sheets open at the same place. */
private const val HALF_FRACTION = (892f - 236f) / 892f
private val HANDLE_HEIGHT = 15.dp
private val CARD_SHAPE: androidx.compose.ui.graphics.Shape @Composable get() = CalmShape(22.dp)

/** A last fix this recent is good enough to say which city the phone is in. */
private const val SUGGEST_FIX_AGE_MILLIS = 6 * 60 * 60_000L

/** How long what Update found stays under the row. */
private const val UPDATE_NOTE_MILLIS = 15_000L

/** How many recent places count towards suggestions. */
private const val SUGGEST_RECENTS = 20
private val FADE_HEIGHT = 70.dp

// --- Previews ---------------------------------------------------------------------------------------------------

private fun previewCities(): List<CityWithParts> {
    fun parts(id: String, map: CityPartEntity) = listOf(map) + listOf(CityPart.SEARCH, CityPart.ADDRESSES, CityPart.ROUTES).map {
        CityPartEntity(id, it, PartState.NOT_STARTED, 0, null, 0, 0, null, 0)
    }
    val now = System.currentTimeMillis()
    return listOf(
        CityWithParts(
            CityDownloadEntity("melbourne", "Melbourne", "listed", 144.5, -38.2, 145.5, -37.5, 15, now, now - 86_400_000L * 3),
            parts("melbourne", CityPartEntity("melbourne", CityPart.MAP, PartState.READY, 97_900_000, "20260811", 0, 0, null, now)),
        ),
        CityWithParts(
            CityDownloadEntity("sydney", "Sydney", "listed", 150.5, -34.2, 151.35, -33.55, 15, now, 0),
            parts("sydney", CityPartEntity("sydney", CityPart.MAP, PartState.RUNNING, 0, null, 27_000_000, 61_000_000, null, now)),
        ),
    )
}

@Composable
private fun DownloadsPreview(c: MeridianColors) {
    MeridianPalette(c) {
        Box(Modifier.fillMaxSize().background(if (c.dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2))) {
            TopScrim(Modifier.align(Alignment.TopCenter))
            val sheet = rememberSheetState(SheetHeight.FULL, setOf(SheetHeight.HALF, SheetHeight.FULL))
            CalmBottomSheet(sheet, halfFraction = HALF_FRACTION) {
                DownloadsSheetContent(
                    cities = previewCities(), addresses = HomeAddressStatus(), stateCode = "SA", freeBytes = 41_200_000_000, mobileData = false, query = "", results = emptyList(),
                    searchNote = null,
                    pending = PendingDownload(
                        "Chongqing", "Central city, China", Bbox(106.25, 29.30, 106.85, 29.85), CityDownloads.KIND_LISTED,
                        PendingDownload.Estimate.Ready(DownloadEstimate(Bbox(106.25, 29.30, 106.85, 29.85), 19_000_000, 4381, 41_200_000_000)),
                    ),
                    suggestions = listOf(
                        SuggestedPlace("Adelaide", "Metro area, South Australia", Bbox(138.45, -35.20, 138.80, -34.65), 24),
                        SuggestedPlace("Geelong", "City and Bellarine, Victoria", Bbox(144.20, -38.35, 144.70, -38.00), 15),
                    ),
                    suggestionsNote = null, cameraStates = setOf(AuState.VIC),
                    visibleHeight = 846.dp, onClose = {}, onQuery = {}, onPick = {}, onSuggestion = {}, onSuggestionsNote = null, onOnScreen = {}, onConfirm = {},
                    onCancel = {}, onUpdate = {}, onDelete = {}, onShow = {}, onMobileData = {},
                    onGetAddresses = {}, onDeleteAddresses = {}, onCredits = {},
                )
            }
        }
    }
}

@Preview(name = "Offline maps, dark", widthDp = 412, heightDp = 892)
@Composable
private fun DownloadsDarkPreview() = DownloadsPreview(MeridianNight)

@Preview(name = "Offline maps, light", widthDp = 412, heightDp = 892)
@Composable
private fun DownloadsLightPreview() = DownloadsPreview(MeridianDay)
