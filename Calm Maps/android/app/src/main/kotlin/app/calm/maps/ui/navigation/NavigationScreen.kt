package app.calm.maps.ui.navigation

import android.Manifest
import app.calm.maps.ui.theme.CalmShape
import android.content.pm.PackageManager
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calm.maps.BuildConfig
import app.calm.maps.data.location.PlatformLocationSource
import app.calm.maps.service.ActiveDrive
import app.calm.maps.core.drivermode.ShownCall
import app.calm.maps.core.trip.DriveStart
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.drivermode.RoutePacing
import app.calm.maps.ui.drivermode.PaceCallPill
import app.calm.maps.ui.drivermode.PaceNotesButton
import app.calm.maps.ui.drivermode.rememberPaceSwitch
import app.calm.maps.service.NavFrame
import app.calm.maps.service.NavigationService
import app.calm.maps.ui.map.CameraState
import app.calm.maps.ui.map.UserLocation
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.SpeedRingState
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.trip.AlongRoute
import app.calm.maps.core.trip.AlongRoutePlace
import app.calm.maps.data.alongroute.AlongRouteSearch
import app.calm.maps.data.alongroute.PhotonAlongRoute
import app.calm.maps.data.search.OwnPlacesSource
import androidx.compose.runtime.rememberCoroutineScope
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.formatMinutes
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.EndConfirm
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.RouteLine
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import android.widget.Toast
import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.data.speech.VoiceSettings
import app.calm.maps.ui.layers.voiceButtonDescription

/**
 * Mockup screen 06 ("06 · Navigating", the key screen). No sheet: the Turn card (with lanes) and the joined Then card
 * on top; the speed ring with its camera chip bottom-left; mute and search bottom-right; the strip with arrival time,
 * minutes left and kilometres to go at the bottom, between End and the route overview.
 *
 * The drive itself is [ActiveDrive] (GPS, tracking, rerouting, voice, the notification), which outlives this screen;
 * the screen draws its [NavFrame]s and moves the camera: following the car heading-up and tilted, with the car low on
 * the screen as in the mockup, or the whole route from above (the route button). The route preview starts the drive;
 * if none is running for this trip (the app was reopened), the screen asks for a route and starts one.
 *
 * The screen stays on while it's shown. Back doesn't end the drive: it asks "End the drive?", with Keep driving the
 * default (ADR 0007 amendment 2026-12-20); the End button ends it at once.
 *
 * Debug builds: long-press the route button to swap GPS for the demo drive (a pretend car), and back.
 */
@Composable
fun NavigationScreen(state: Screen.Navigation, navigator: Navigator) {
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val is24h = DateFormat.is24HourFormat(context)
    val text = remember { GuidanceText(container.hookTurns) }
    val screenHeight = LocalConfiguration.current.screenHeightDp.toFloat()
    // The screen stays on while navigating, as in Driver mode, so the next turn is always in view.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val drive by ActiveDrive.drive.collectAsStateWithLifecycle()
    val frame by ActiveDrive.frame.collectAsStateWithLifecycle()
    val route by ActiveDrive.route.collectAsStateWithLifecycle()
    val voiceLevel by remember { VoiceSettings.get(context) }.level.collectAsStateWithLifecycle()
    // Pace notes on the road (ADR 0009 amendment): a switch beside mute, the next call under the turn card.
    val pace = rememberPaceSwitch()
    val paceNext by RoutePacing.next.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }
    var following by remember { mutableStateOf(true) }
    var topInset by remember { mutableFloatStateOf(200f) }
    var bottomInset by remember { mutableFloatStateOf(118f) }
    var sheetInset by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    // Search along the route: null while the sheet is closed.
    var along by remember { mutableStateOf<AlongRouteUi?>(null) }
    val alongSearch = remember {
        AlongRouteSearch(
            search = container.search,
            ownPlaces = OwnPlacesSource(container.savedPlaces::allStored),
            index = container.onPhoneIndex,
            covers = container.onPhoneIndex::covers,
            online = PhotonAlongRoute.shared,
            routes = container.routing,
        )
    }
    // The router's minutes for the best few, kept for the query and route they were asked for, so moving along
    // re-measures the list without asking the router again.
    var refined by remember { mutableStateOf<Pair<Any, Map<LatLng, Double>>?>(null) }

    // Notifications show the next turn with the screen off; location is asked for on the route preview, and again here.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (container.location.hasPermission() && ActiveDrive.drive.value != null) NavigationService.start(context)
    }
    LaunchedEffect(Unit) {
        val wanted = buildList {
            if (!container.location.hasPermission()) addAll(PlatformLocationSource.PERMISSIONS)
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
    }

    // No drive for this trip (reopened, or Driver mode's "Your route to …"): route from a chosen start or a fix and
    // start one. With neither it waits, saying why ("Waiting for your location"), never from the map's centre.
    LaunchedEffect(state.trip, state.start) {
        if (ActiveDrive.drive.value?.trip == state.trip) return@LaunchedEffect
        var from: LatLng? = null
        while (from == null) {
            val allowed = container.location.hasPermission()
            val fix = if (state.start == null && allowed) container.location.current()?.position else null
            when (val start = DriveStart.of(state.start, fix, allowed)) {
                is DriveStart.From -> from = start.position
                is DriveStart.Wait -> {
                    error = start.message
                    // current() has already waited for a fix; with location off, look again in a moment.
                    if (!allowed) delay(PERMISSION_POLL_MILLIS)
                }
            }
        }
        val origin = from ?: return@LaunchedEffect
        error = null
        try {
            val fresh = container.routing.routes(origin, state.trip, LocalDateTime.now(container.clock), choices = false)
                .firstOrNull() ?: throw RoutingException("No route found")
            ActiveDrive.start(context, state.trip, fresh)
        } catch (e: RoutingException) {
            error = e.message
        }
    }

    // Ended from the notification while this screen is open: back to Home.
    var hadDrive by remember { mutableStateOf(false) }
    LaunchedEffect(drive) {
        if (drive != null) hadDrive = true else if (hadDrive) navigator.home()
    }

    LaunchedEffect(route) {
        map.setRoutes(route?.let { listOf(RouteLine("navigating", it.geometry, selected = true)) } ?: emptyList())
    }
    LaunchedEffect(frame?.position, frame?.bearing) {
        val f = frame ?: return@LaunchedEffect
        map.setUserLocation(UserLocation(f.position, f.bearing, driving = true))
    }
    val tilt = app.calm.maps.ui.theme.followTilt(FOLLOW_TILT)
    LaunchedEffect(frame?.position, following, tilt) {
        val f = frame ?: return@LaunchedEffect
        if (following) {
            map.moveCamera(CameraState(f.position, FOLLOW_ZOOM, f.bearing, tilt), durationMillis = if (f.demo) DEMO_EASE_MS else FOLLOW_EASE_MS)
        }
    }
    LaunchedEffect(following, route) {
        if (!following) route?.let { map.fitBounds(it.geometry) }
    }
    // Following, the car sits low on the screen (mockup 06: about 70% down), so more of the road ahead shows.
    LaunchedEffect(topInset, bottomInset, sheetInset, following, along != null) {
        val bottom = if (along != null) maxOf(bottomInset, sheetInset) else bottomInset
        val top = if (following) maxOf(topInset, CAR_HEIGHT_FRACTION_TOP * screenHeight + bottom) else topInset
        map.setInsets(MapInsets(top = top, bottom = bottom))
    }

    // Re-measured as the car moves on (every half kilometre), and whenever the words or the route change. Only worked
    // out while searching: it looks along the whole route, and this runs on every frame of the drive.
    val alongText = along?.text?.trim()
    val progressStep = if (alongText == null) null else route?.let { r -> frame?.position?.let { AlongRoute.alongOf(r.geometry, it) } }
        ?.let { (it / ALONG_REFRESH_METRES).toInt() }
    LaunchedEffect(alongText, route, progressStep) {
        val text = alongText ?: return@LaunchedEffect
        val r = route ?: return@LaunchedEffect
        if (text.isEmpty()) {
            along = along?.copy(searching = false, outcome = null)
            return@LaunchedEffect
        }
        if (ALONG_ROUTE_CHIPS.none { it.query == text } && along?.outcome?.text != text) delay(ALONG_TYPING_PAUSE_MS)
        val position = ActiveDrive.frame.value?.position ?: return@LaunchedEffect
        along = along?.copy(searching = true)
        val progress = AlongRoute.alongOf(r.geometry, position) ?: 0.0
        val outcome = alongSearch.find(text, r, progress, container.clock.instant())
        val key = text to r
        val known = refined?.takeIf { it.first == key }?.second
        val measured = outcome.results
            .map { res -> known?.get(res.place.point)?.let { res.copy(detourSeconds = it, refined = true) } ?: res }
            .sortedWith(AlongRoute.ORDER)
        along = along?.copy(searching = known == null && measured.isNotEmpty(), outcome = outcome.copy(results = measured))
        if (known != null || measured.isEmpty()) return@LaunchedEffect
        val d = ActiveDrive.drive.value ?: return@LaunchedEffect
        val better = alongSearch.refine(
            measured, position, r, d.trip.stops.takeLast(r.legs.size), progress, d.trip, LocalDateTime.now(container.clock),
        )
        refined = key to better.filter { it.refined }.associate { it.place.point to it.detourSeconds }
        along = along?.copy(searching = false, outcome = outcome.copy(results = better))
    }

    /** Adds [result] as a stop on the way (before the stop that ends its leg) and drives the new route from here. */
    fun addAlongTheWay(result: AlongRoutePlace) {
        val d = ActiveDrive.drive.value ?: return
        val r = ActiveDrive.route.value ?: return
        val here = ActiveDrive.frame.value?.position ?: return
        val routeStops = d.trip.stops.takeLast(r.legs.size)
        if (routeStops.size != r.legs.size) return
        along = along?.copy(adding = result.place, error = null)
        scope.launch {
            try {
                val progress = AlongRoute.alongOf(r.geometry, here) ?: 0.0
                val trip = d.trip.copy(stops = AlongRoute.stopsWith(r, routeStops, progress, result), departure = null)
                val fresh = container.routing.routes(here, trip, LocalDateTime.now(container.clock), choices = false)
                    .firstOrNull() ?: throw RoutingException("No route found")
                ActiveDrive.start(context, trip, fresh, demo = d.demo)
                along = null
                navigator.replace(Screen.Navigation(trip))
            } catch (e: CancellationException) {
                throw e
            } catch (e: RoutingException) {
                along = along?.copy(adding = null, error = "Couldn't add the stop: ${e.message}")
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            map.setInsets(MapInsets.NONE)
            map.setRoutes(emptyList())
            map.setUserLocation(null)
            val camera = map.camera.value
            map.moveCamera(camera.copy(bearing = 0.0, tilt = 0.0), durationMillis = 0)
        }
    }

    fun end() {
        ActiveDrive.stop(context)
        navigator.home()
    }
    // Back asks before ending: a stray swipe on a mounted phone mustn't stop the guidance.
    var confirmEnd by remember { mutableStateOf(false) }
    BackHandler { confirmEnd = true }
    // Registered after, so back closes the sheet first.
    BackHandler(enabled = along != null) { along = null }

    NavigationContent(
        frame = frame,
        text = text,
        error = error,
        voiceLevel = voiceLevel,
        following = following,
        is24h = is24h,
        pace = if (drive?.trip?.mode == TravelMode.DRIVING) PaceUi(pace.on, paceNext) else null,
        actions = NavigationActions(
            onPace = pace.toggle,
            onEnd = ::end,
            onMute = { Toast.makeText(context, ActiveDrive.cycleVoiceLevel(context).note, Toast.LENGTH_SHORT).show() },
            onSearch = { along = AlongRouteUi() },
            onOverview = { following = !following },
            onOverviewLongPress = if (BuildConfig.DEBUG) {
                {
                    val d = drive
                    val r = ActiveDrive.route.value
                    if (d != null && r != null) ActiveDrive.start(context, d.trip, r, demo = !d.demo)
                }
            } else {
                null
            },
        ),
        onTopHeight = { topInset = it },
        onBottomHeight = { bottomInset = it },
    )
    along?.let { ui ->
        val density = LocalDensity.current
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            AlongRouteSheet(
                ui = ui,
                onText = { along = along?.copy(text = it, error = null) },
                onChip = { chip -> along = along?.copy(text = chip.query, error = null) },
                onPick = ::addAlongTheWay,
                onClose = { along = null },
                modifier = Modifier.onSizeChanged { sheetInset = with(density) { it.height.toDp().value } },
            )
        }
    }
    if (confirmEnd) {
        EndConfirm(
            title = "End the drive?",
            keepLabel = "Keep driving",
            endLabel = "End",
            onKeep = { confirmEnd = false },
            onEnd = { confirmEnd = false; end() },
        )
    }
}

/** Search along the route re-measures after the car has gone this far. */
private const val ALONG_REFRESH_METRES = 500.0

/** With location off and no chosen start, how often to look whether it has been allowed. */
private const val PERMISSION_POLL_MILLIS = 2_000L

/** A typed search waits for typing to pause this long (chips search at once). */
private const val ALONG_TYPING_PAUSE_MS = 400L

private const val FOLLOW_ZOOM = 17.0
/** Tilted about 45° (the mockup tilts its map further; MapLibre's limit is 60°). */
private const val FOLLOW_TILT = 45.0
/** Fixes come about once a second; easing the camera over the same time keeps it gliding. */
private const val FOLLOW_EASE_MS = 900
private const val DEMO_EASE_MS = 500
/** The visible map's centre sits at 70% of the screen height: top inset = 0.4 × height + bottom inset. */
private const val CAR_HEIGHT_FRACTION_TOP = 0.4f

/** What the navigation screen's buttons do. */
internal data class NavigationActions(
    val onEnd: () -> Unit = {},
    val onMute: () -> Unit = {},
    val onSearch: () -> Unit = {},
    val onOverview: () -> Unit = {},
    /** Debug builds only: swaps GPS for the demo drive. */
    val onOverviewLongPress: (() -> Unit)? = null,
    val onPace: () -> Unit = {},
)

/** The pace notes switch and, while on, the next calls; null where there are none (walking, cycling). */
internal data class PaceUi(val on: Boolean, val next: List<ShownCall>)

/** Mockup 06 drawn from one [NavFrame]; null while the route is still coming. */
@Composable
internal fun NavigationContent(
    frame: NavFrame?,
    text: GuidanceText,
    error: String?,
    voiceLevel: VoiceLevel,
    following: Boolean,
    is24h: Boolean,
    actions: NavigationActions,
    pace: PaceUi? = null,
    onTopHeight: (Float) -> Unit = {},
    onBottomHeight: (Float) -> Unit = {},
) {
    val c = M.colors
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        // `.scrim-top` at 200: ground, 85% at 30%, gone by the bottom.
        Box(
            Modifier.fillMaxWidth().height(200.dp).background(
                Brush.verticalGradient(0f to c.background, 0.3f to c.background.copy(alpha = 0.85f), 1f to Color.Transparent),
            ),
        )

        // `.turn` at top 46, left and right 12.
        Box(
            Modifier.fillMaxWidth().onSizeChanged { onTopHeight(with(density) { it.height.toDp().value }) }
                .statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 6.dp),
        ) {
            Column {
                when {
                    frame != null -> TurnCards(frame.cards, text)
                    else -> WaitingCard(error ?: "Finding the route")
                }
                if (pace?.on == true) PaceCallPill(pace.next, Modifier.padding(top = 10.dp))
            }
        }

        val navbarShape = CalmShape(topStart = 28.dp, topEnd = 28.dp)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp), verticalAlignment = Alignment.Bottom) {
                // Speed ring and alert chips (`.float` left 14, bottom 134).
                if (frame != null) {
                    Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Walks and rides have no ring (ADR 0007 amendment 2026-12-20).
                        frame.ring?.let { SpeedRingWithSpeed(it) }
                        Column(Modifier.padding(bottom = if (frame.ring != null) 30.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (frame.ring?.state == SpeedRingState.SCHOOL_ZONE_CHECK_SIGNS) {
                                AlertPill(NavigationIcons.Hazard, "School zone", "· check signs")
                            }
                            frame.alert?.let { AlertChipPill(it) }
                            statusNote(frame)?.let { AlertPill(NavigationIcons.Route, it, null) }
                        }
                    }
                }
                Box(Modifier.weight(1f))
                // Mute and search (`.float` right 14, bottom 136).
                Column(Modifier.padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (pace != null) PaceNotesButton(pace.on, actions.onPace)
                    FloatSquare(
                        when (voiceLevel) {
                            VoiceLevel.ALL -> NavigationIcons.Volume
                            VoiceLevel.IMPORTANT -> NavigationIcons.VolumeLow
                            VoiceLevel.OFF -> NavigationIcons.Muted
                        },
                        voiceButtonDescription(voiceLevel), actions.onMute,
                    )
                    FloatSquare(NavigationIcons.Search, "Search along the way", actions.onSearch)
                }
            }

            // `.navbar`: End, three stats, route overview.
            Row(
                Modifier.fillMaxWidth()
                    .onSizeChanged { onBottomHeight(with(density) { it.height.toDp().value }) }
                    .background(c.surface, navbarShape).border(1.dp, c.hairline, navbarShape)
                    .navigationBarsPadding().height(100.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(48.dp).border(1.dp, c.hairline, CircleShape).clip(CircleShape).clickable(onClick = actions.onEnd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NavigationIcons.Close, "End navigation", tint = c.ink, modifier = Modifier.size(22.dp))
                }
                val time = remember(is24h) { DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm") }
                Stat(frame?.arrival?.format(time) ?: "–", "Arrive", c.teal, Modifier.weight(1f))
                Stat(frame?.let { formatMinutes(it.minutesLeft) } ?: "–", "Left", c.ink, Modifier.weight(1f))
                Stat(frame?.distanceLeft ?: "–", "To go", c.ink, Modifier.weight(1f))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(if (following) c.surface2 else c.accent)
                        .combinedClickable(onClick = actions.onOverview, onLongClick = actions.onOverviewLongPress),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(NavigationIcons.Route, if (following) "Show the whole route" else "Follow the car", tint = if (following) c.ink else c.accentInk, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** A quiet note in the chip style for what the drive is doing that the cards can't say; null most of the time. */
private fun statusNote(frame: NavFrame): String? = when {
    frame.rerouting -> "Finding a new route"
    frame.waitingForGps -> "Waiting for GPS"
    frame.demo -> "Demo drive"
    else -> null
}

/** `.navbar .stat`: a 24sp heavy value over an 11sp letter-spaced key. */
@Composable
private fun Stat(value: String, key: String, colour: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, lineHeight = 29.sp, letterSpacing = (-0.03).em, color = colour),
            maxLines = 1,
        )
        Text(
            key.uppercase(),
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.14.em, color = M.colors.ink2),
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

/** `.btn-sq` at 50dp with 16dp corners. */
@Composable
private fun FloatSquare(icon: ImageVector, description: String, onClick: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(16.dp)
    Box(
        Modifier.size(50.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = c.ink, modifier = Modifier.size(22.dp))
    }
}

/** The alert chip beside the ring: "Camera 400 m" then the limit, muted ("· 60"), from `:core`'s [AlertChip.text]. */
@Composable
private fun AlertChipPill(chip: AlertChip) {
    val icon = when (chip.alert.type) {
        AlertType.CRASH, AlertType.ROADWORKS, AlertType.FLOOD, AlertType.FIRE, AlertType.CLOSURE, AlertType.RBT_MARKER -> NavigationIcons.Hazard
        else -> NavigationIcons.Camera
    }
    val split = chip.text.indexOf(" · ")
    if (split < 0) AlertPill(icon, chip.text, null) else AlertPill(icon, chip.text.substring(0, split), chip.text.substring(split + 1))
}

/** `.pillchip` at 34dp, 13sp, 12dp sides, with an 18dp peach icon. */
@Composable
private fun AlertPill(icon: ImageVector, label: String, sub: String?) {
    val c = M.colors
    val shape = CalmShape(17.dp)
    Row(
        Modifier.height(34.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, null, tint = c.accentIcon, modifier = Modifier.size(18.dp))
        Text(
            buildAnnotatedString {
                append(label)
                if (sub != null) {
                    append(" ")
                    withStyle(SpanStyle(color = c.ink2, fontWeight = FontWeight.Medium)) { append(sub.trim()) }
                }
            },
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink),
            maxLines = 1,
        )
    }
}

/** The turn card's place while the route loads (or failed): peach, with the message in the lead style. */
@Composable
private fun WaitingCard(message: String) {
    val c = M.colors
    val shape = CalmShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    Box(Modifier.fillMaxWidth().background(c.accent, shape).padding(horizontal = 18.dp, vertical = 22.dp)) {
        Text(
            message,
            style = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = (-0.02).em, color = Color(0xFF0B1420)),
        )
    }
}
