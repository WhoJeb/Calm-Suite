package app.calm.maps.ui.routepreview

import android.text.format.DateFormat
import app.calm.maps.BuildConfig
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.StartFix
import app.calm.maps.core.trip.TripStart
import app.calm.maps.core.trip.Whereabouts
import app.calm.maps.core.trip.routedFrom
import app.calm.maps.ui.components.rememberAllowLocation
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import app.calm.maps.service.ActiveDrive
import app.calm.maps.ui.drivermode.rememberPaceSwitch
import app.calm.maps.ui.map.UserLocation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RoutedPlan
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.stopLegLines
import app.calm.maps.core.trip.suggestedName
import app.calm.maps.core.trip.withHereAt
import app.calm.maps.data.trips.TripPlanner
import app.calm.maps.data.trips.TripRepository
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.preferredRoute
import app.calm.maps.data.routing.routeChoices
import app.calm.maps.data.routing.wholeMinutes
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.Screen
import app.calm.maps.ui.components.SheetHeight
import app.calm.maps.ui.components.rememberSheetState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.map.RouteLine
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.pow

/**
 * Mockup screen 05 ("05 · Route preview"): the trip's stops at the top (add, drag to reorder, remove, reverse), travel
 * mode chips, then a sheet of route choices led by time, the avoid chips, Later (depart at) and Start.
 *
 * The plan includes the start ("Your location", a [Stop.isHere] stop), so reversing a one-stop trip swaps the ends;
 * the router is asked for the route from the plan's first stop through the rest ([routed]). The plan is kept by the
 * [TripPlanner], not the screen: "+ Stop" opens search to pick a stop, which joins the plan before the destination,
 * and every change is kept on the phone for "Resume trip?". A trip of several stops has one route (no alternatives,
 * ADR 0007), shows the distance and time of each leg under its stop, and can be saved with a name.
 *
 * "Your location" is the phone's position, never the map's centre ([TripStart], ADR 0007 amendment 2026-12-20 (3)).
 * Until there is a fix the row says "Waiting for your location" and nothing is routed; the first fix routes the trip.
 * With location refused the row says "Location is off" and the sheet offers Allow and "Choose a start" (search, as
 * "+ Stop" does, whose pick takes the place of "Your location"). Routes come from the phone's own
 * Valhalla when the trip is inside a downloaded city (the sheet notes "offline route"), else from online Valhalla;
 * with no signal or a router error, the sheet says so calmly and a tap tries again. Start begins the drive
 * ([ActiveDrive]); in debug builds, a long-press on Start begins the demo drive instead.
 *
 * TODO(mockup 05): the times floating on the map need a label API on MapController. TODO(settings): the avoid chips
 * should be remembered across trips.
 */
@Composable
fun RoutePreviewScreen(state: Screen.RoutePreview, navigator: Navigator) {
    val map = LocalMapController.current
    val container = LocalAppContainer.current
    val provider = container.routing
    val clock = container.clock
    val context = LocalContext.current
    val is24h = DateFormat.is24HourFormat(context)
    val c = M.colors
    val planner = remember { TripPlanner.get(context) }
    val trips = remember { TripRepository.get(context) }
    val scope = rememberCoroutineScope()
    val pace = rememberPaceSwitch()

    // The start: a fix under 2 minutes old, else nothing yet. Never the map's centre (it may be the destination).
    val lastFix = remember { container.location.lastKnown() }
    var startFix by remember { mutableStateOf<GpsFix?>(lastFix) }
    var hasPermission by remember { mutableStateOf(container.location.hasPermission()) }
    // Not asked on the way in: location was asked for on first launch. Allow asks again, or opens the app's settings.
    val allowLocation = rememberAllowLocation { hasPermission = container.location.hasPermission() }
    // Allowed some other way (the settings page, the shade): noticed within a couple of seconds.
    LaunchedEffect(hasPermission) {
        while (!hasPermission) {
            delay(PERMISSION_POLL_MILLIS)
            hasPermission = container.location.hasPermission()
        }
    }

    // The whole plan, start included. Coming back from picking a stop, the planner still has this screen's plan.
    // Until there's a fix, "Your location" stands at the map's centre only as a placeholder: it is never routed from.
    val opened = remember(state) {
        planner.open(state) { initialPlan(state.trip, lastFix?.position ?: map.camera.value.target) }
    }
    LaunchedEffect(Unit) {
        // Coming back from search, the plan may still hold a placeholder or an older fix.
        val fix = lastFix ?: return@LaunchedEffect
        val stored = planner.active.value?.trip?.stops?.firstOrNull { it.isHere }?.position ?: return@LaunchedEffect
        if (Geo.distanceMetres(stored, fix.position) >= StartFix.MOVED_METRES) planner.edit { it.withHereAt(fix.position) }
    }
    val active by planner.active.collectAsState()
    val plan = active?.takeUnless { it.driving }?.trip ?: opened
    val here = plan.stops.firstOrNull { it.isHere }?.position
    LaunchedEffect(hasPermission) {
        if (!hasPermission) return@LaunchedEffect
        val began = SystemClock.elapsedRealtime()
        container.location.fixes.takeWhile { fix ->
            val step = StartFix.next(fix, startFix, waitedMillis = SystemClock.elapsedRealtime() - began)
            if (step.use) {
                planner.edit { it.withHereAt(fix.position) }
                startFix = fix
            }
            !step.done
        }.collect()
    }
    val whereabouts = when {
        startFix != null -> Whereabouts.KNOWN
        hasPermission -> Whereabouts.WAITING
        else -> Whereabouts.LOCATION_OFF
    }
    val start = TripStart.of(plan, whereabouts)
    LaunchedEffect(here, start) { map.setUserLocation(if (start == TripStart.HERE && here != null) UserLocation(here) else null) }
    var retries by remember { mutableIntStateOf(0) }
    val routed = plan.routedFrom(start)
    val departAt = plan.departure

    var routes by remember { mutableStateOf<List<Route>>(emptyList()) }
    var routesFor by remember { mutableStateOf<RoutedPlan?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val modeMinutes = remember { mutableStateMapOf<TravelMode, Int>() }
    var pickingTime by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<String?>(null) }
    var savedAs by remember(plan.stops) { mutableStateOf<String?>(null) }
    val departure = departAt ?: LocalDateTime.now(clock)

    // Ask for routes whenever the trip changes: the chosen mode with its choices, then a time for the other modes.
    LaunchedEffect(routed, retries) {
        loading = true
        error = null
        modeMinutes.clear()
        val leaving = departAt ?: LocalDateTime.now(clock)
        val ask = routed
        try {
            routes = if (ask == null) emptyList() else provider.routes(ask.start, ask.trip, leaving)
            routesFor = ask
            selected = if (ask?.trip?.mode == TravelMode.DRIVING) preferredRoute(routes, ask.trip.avoid) else 0
            routes.minOfOrNull { it.durationSeconds }?.let { modeMinutes[plan.mode] = wholeMinutes(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoutingException) {
            routes = emptyList()
            routesFor = null
            error = e.message
        } finally {
            loading = false
        }
        if (ask == null) return@LaunchedEffect
        for (mode in TravelMode.entries - ask.trip.mode) {
            try {
                provider.routes(ask.start, ask.trip.copy(mode = mode), leaving, choices = false).firstOrNull()
                    ?.let { modeMinutes[mode] = wholeMinutes(it.durationSeconds) }
            } catch (e: RoutingException) {
                // That mode's chip just shows no time.
            }
        }
    }

    // The map: route lines (alternates under the chosen one), the stops as pins, everything in view.
    LaunchedEffect(routes, selected) {
        val lines = routes.mapIndexed { i, r -> RouteLine("route-$i", r.geometry, i == selected) }
        map.setRoutes(lines.sortedBy { it.selected })
    }
    LaunchedEffect(routes, plan.stops, start) {
        map.setPins(
            PinGroups.STOPS,
            plan.stops.mapIndexedNotNull { i, stop ->
                if (stop.isHere) null else MapPin("stop-$i", stop.position, c.accent, stop.name)
            },
        )
        // A placeholder "Your location" isn't shown or fitted: it's only where the map happened to be.
        map.fitBounds(routes.flatMap { it.geometry }.ifEmpty { plan.stops.filter { !it.isHere || start == TripStart.HERE }.map { it.position } })
    }
    // Tapping near a route line picks it, as tapping its row does.
    LaunchedEffect(routes) {
        map.events.collect { event ->
            if (event is MapEvent.Tap) nearestRoute(routes, event.point, map.camera.value.zoom)?.let { selected = it }
        }
    }
    var insets by remember { mutableStateOf(MapInsets.NONE) }
    LaunchedEffect(insets) { map.setInsets(insets) }
    DisposableEffect(Unit) {
        onDispose {
            map.setInsets(MapInsets.NONE)
            map.setRoutes(emptyList())
            map.setPins(PinGroups.STOPS, emptyList())
            map.setUserLocation(null)
        }
    }

    // Legs under the stops only for the route that came back for this very plan.
    val legLines = stopLegLines(plan.stops.size, routes.getOrNull(selected)?.takeIf { routesFor == routed })
    val multiStop = plan.stops.count { !it.isHere } >= 2
    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF))
    RoutePreviewContent(
        stops = plan.stops.mapIndexed { i, stop ->
            if (stop.isHere) StopRow(start.hereLabel ?: "Your location", here = true, legLine = legLines[i])
            else StopRow(stopLabel(stop), legLine = legLines[i])
        },
        mode = plan.mode,
        modeMinutes = modeMinutes,
        avoid = plan.avoid,
        choices = routeChoices(routes, departure),
        selected = selected,
        departAt = departAt,
        loading = loading,
        error = error,
        is24h = is24h,
        sheet = sheet,
        save = if (multiStop) SaveState(savedAs) else null,
        offline = routes.getOrNull(selected)?.let(provider::isOffline) == true,
        paceNotes = if (plan.mode == TravelMode.DRIVING) pace.on else null,
        startNote = start.note?.let { StartNote(start.sheetLabel.orEmpty(), it, allow = start.offerAllow, choose = start.offerChoose) },
        actions = RoutePreviewActions(
            onAllowLocation = allowLocation,
            onChooseStart = { navigator.open(Screen.Search(pickStart = true)) },
            onPaceNotes = pace.toggle,
            onBack = { navigator.back() },
            onReverse = { planner.edit { it.reverse() } },
            onAddStop = { navigator.open(Screen.Search(pickStop = true)) },
            onRemoveStop = { i -> planner.edit { p -> if (p.stops.size > 2 && !p.stops[i].isHere) p.remove(i) else p } },
            onMoveStop = { from, to -> planner.edit { it.move(from, to) } },
            onMode = { mode -> planner.edit { it.copy(mode = mode) } },
            onToggleAvoid = { a -> planner.edit { p -> p.copy(avoid = if (a in p.avoid) p.avoid - a else p.avoid + a) } },
            onSelect = { selected = it },
            onLater = { pickingTime = true },
            onSave = { naming = plan.name ?: plan.suggestedName() },
            onStart = {
                val ask = routed
                routes.getOrNull(selected)?.let { route ->
                    if (ask == null) return@let
                    ActiveDrive.start(context, ask.trip, route)
                    navigator.replace(Screen.Navigation(ask.trip))
                }
            },
            onStartDemo = if (BuildConfig.DEBUG) {
                {
                    val ask = routed
                    routes.getOrNull(selected)?.let { route ->
                        if (ask == null) return@let
                        ActiveDrive.start(context, ask.trip, route, demo = true)
                        navigator.replace(Screen.Navigation(ask.trip))
                    }
                }
            } else {
                null
            },
            onRetry = { retries++ },
        ),
        onSheetHeight = { insets = insets.copy(bottom = it.value) },
        onTopHeight = { insets = insets.copy(top = it.value) },
    )

    if (pickingTime) {
        DepartAtDialog(
            initial = departAt ?: LocalDateTime.now(clock),
            is24h = is24h,
            onLeaveNow = { planner.edit { it.copy(departure = null) }; pickingTime = false },
            onPick = { time ->
                val now = LocalDateTime.now(clock)
                val today = now.toLocalDate().atTime(time)
                planner.edit { it.copy(departure = if (today.isBefore(now)) today.plusDays(1) else today) }
                pickingTime = false
            },
            onDismiss = { pickingTime = false },
        )
    }
    naming?.let { name ->
        SaveTripDialog(
            name = name,
            onName = { naming = it },
            onSave = {
                val toSave = plan
                naming = null
                scope.launch {
                    val saved = trips.save(name, toSave)
                    planner.edit { it.copy(name = saved.name) }
                    savedAs = saved.name
                }
            },
            onDismiss = { naming = null },
        )
    }
}

/**
 * The plan a route preview opens with: [trip] as it is when it has a "Your location" stop of its own (a saved or
 * resumed plan, moved to [here]); else "Your location" at [here], then [trip]'s stops, avoiding right turns across traffic
 * until the chip is turned off.
 */
internal fun initialPlan(trip: Trip, here: LatLng): Trip =
    if (trip.stops.any { it.isHere }) trip.withHereAt(here)
    else trip.add(Stop.here(here), at = 0).let { it.copy(avoid = it.avoid + Avoid.RIGHT_TURNS) }

/** How often to look whether location has been allowed elsewhere. */
private const val PERMISSION_POLL_MILLIS = 2_000L

/** "Marlowe & Finch, 12 Smith St": the stop's name and street, whichever it has; else its coordinates. */
internal fun stopLabel(stop: Stop): String {
    val street = stop.place?.address?.let(ResultLineFormatter::streetLine)
    return listOfNotNull(stop.name, street).distinct().joinToString(", ").ifEmpty {
        String.format(Locale.ROOT, "%.5f, %.5f", stop.position.lat, stop.position.lng)
    }
}

/** The route whose line passes within about 24 dp of [point] at [zoom], if any; the closest wins. */
private fun nearestRoute(routes: List<Route>, point: LatLng, zoom: Double): Int? {
    val metresPerDp = 156_543.03 * cos(Math.toRadians(point.lat)) / 2.0.pow(zoom)
    val reach = 24 * metresPerDp
    return routes.indices
        .map { i -> i to routes[i].geometry.minOfOrNull { Geo.distanceMetres(it, point) } }
        .filter { (_, d) -> d != null && d <= reach }
        .minByOrNull { it.second!! }
        ?.first
}

/** One row of the stops list; [legLine] ("2.1 km · 6 min") is the leg that reaches it, on trips of several stops. */
internal data class StopRow(val name: String, val here: Boolean = false, val legLine: String? = null)

/**
 * In the sheet while the trip can't be routed yet ([TripStart.WAITING], [TripStart.LOCATION_OFF]): its [label] in
 * place of "N routes", a line of [text], and the Allow and "Choose a start" buttons.
 */
internal data class StartNote(val label: String, val text: String, val allow: Boolean = false, val choose: Boolean = false)

/** "Save trip" under the route, on trips of several stops; [savedAs] once saved. */
internal data class SaveState(val savedAs: String? = null)

/** Everything the route preview can be asked to do. */
internal data class RoutePreviewActions(
    val onBack: () -> Unit = {},
    val onReverse: () -> Unit = {},
    val onAddStop: () -> Unit = {},
    val onRemoveStop: (Int) -> Unit = {},
    val onMoveStop: (from: Int, to: Int) -> Unit = { _, _ -> },
    val onMode: (TravelMode) -> Unit = {},
    val onToggleAvoid: (Avoid) -> Unit = {},
    val onSelect: (Int) -> Unit = {},
    val onLater: () -> Unit = {},
    /** Save the trip with a name (trips of several stops). */
    val onSave: () -> Unit = {},
    val onStart: () -> Unit = {},
    /** Debug builds only: start the demo drive (long-press Start). */
    val onStartDemo: (() -> Unit)? = null,
    /** Ask for the routes again after an error. */
    val onRetry: () -> Unit = {},
    /** Pace notes on the drive, on or off (ADR 0009 amendment). */
    val onPaceNotes: () -> Unit = {},
    /** Location is off: ask for it (or open the app's settings). */
    val onAllowLocation: () -> Unit = {},
    /** No fix or location off: pick a start in search instead of "Your location". */
    val onChooseStart: () -> Unit = {},
)
