package app.calm.maps.ui.routepreview

import android.text.format.DateFormat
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
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.routing.ChosenRoute
import app.calm.maps.data.routing.LocalRouteProvider
import app.calm.maps.data.routing.RoutingException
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
 * Mockup screen 05 ("05 · Route preview"): the trip's stops at the top (add, drag to reorder, reverse), travel mode
 * chips, then a sheet of route choices led by time, the avoid chips, Later (depart at) and Start.
 *
 * The stops list includes the start ("Your location"), so reversing a one-stop trip swaps the ends. `:core`'s [Trip]
 * has no start of its own, so the screen keeps the start as the first entry of a [Trip] and routes the rest; "here"
 * is a marker [Stop] recognised by identity.
 *
 * TODO(location): "Your location" is the map's centre until GPS exists. TODO(mockup 05): the times floating on the map
 * need a label API on MapController. TODO(settings): the avoid chips should be remembered across trips.
 */
@Composable
fun RoutePreviewScreen(state: Screen.RoutePreview, navigator: Navigator) {
    val map = LocalMapController.current
    val provider = LocalRouteProvider.current
    val clock = LocalAppContainer.current.clock
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val c = M.colors

    // The start, and the whole plan with it as the first entry.
    val here = remember { Stop(map.camera.value.target) }
    var plan by remember(state.trip) { mutableStateOf(state.trip.add(here, at = 0)) }
    val start = plan.stops.first().position
    val trip = plan.copy(stops = plan.stops.drop(1))

    var routes by remember { mutableStateOf<List<Route>>(emptyList()) }
    var selected by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val modeMinutes = remember { mutableStateMapOf<TravelMode, Int>() }
    var departAt by remember { mutableStateOf(state.trip.departure) }
    var pickingTime by remember { mutableStateOf(false) }
    val routedTrip = trip.copy(departure = departAt)
    val departure = departAt ?: LocalDateTime.now(clock)

    // Ask for routes whenever the trip changes: the chosen mode with its choices, then a time for the other modes.
    LaunchedEffect(routedTrip, start) {
        loading = true
        error = null
        modeMinutes.clear()
        val leaving = departAt ?: LocalDateTime.now(clock)
        try {
            routes = if (routedTrip.stops.isEmpty()) emptyList() else provider.routes(start, routedTrip, leaving)
            selected = 0
            routes.minOfOrNull { it.durationSeconds }?.let { modeMinutes[routedTrip.mode] = wholeMinutes(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoutingException) {
            routes = emptyList()
            error = e.message
        } finally {
            loading = false
        }
        for (mode in TravelMode.entries - routedTrip.mode) {
            if (routedTrip.stops.isEmpty()) break
            try {
                provider.routes(start, routedTrip.copy(mode = mode), leaving, choices = false).firstOrNull()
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
    LaunchedEffect(routes, plan) {
        map.setPins(
            PinGroups.STOPS,
            plan.stops.mapIndexedNotNull { i, stop ->
                if (stop === here) null else MapPin("stop-$i", stop.position, c.accent, stop.name)
            },
        )
        map.fitBounds(routes.flatMap { it.geometry }.ifEmpty { plan.stops.map { it.position } })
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
        }
    }

    val sheet = rememberSheetState(SheetHeight.HALF, setOf(SheetHeight.HALF))
    RoutePreviewContent(
        stops = plan.stops.map { stop -> if (stop === here) StopRow("Your location", here = true) else StopRow(stopLabel(stop)) },
        mode = routedTrip.mode,
        modeMinutes = modeMinutes,
        avoid = routedTrip.avoid,
        choices = routeChoices(routes, departure),
        selected = selected,
        departAt = departAt,
        loading = loading,
        error = error,
        is24h = is24h,
        sheet = sheet,
        actions = RoutePreviewActions(
            onBack = { navigator.back() },
            onReverse = { plan = plan.reverse() },
            // TODO(search): pick a stop from search; until then the map's centre becomes a stop before the destination.
            onAddStop = { plan = plan.add(Stop(map.camera.value.target), at = plan.stops.size - 1) },
            onRemoveStop = { i -> if (plan.stops.size > 2 && plan.stops[i] !== here) plan = plan.remove(i) },
            onMoveStop = { from, to -> plan = plan.move(from, to) },
            onMode = { mode -> plan = plan.copy(mode = mode) },
            onToggleAvoid = { a -> plan = plan.copy(avoid = if (a in plan.avoid) plan.avoid - a else plan.avoid + a) },
            onSelect = { selected = it },
            onLater = { pickingTime = true },
            onStart = {
                routes.getOrNull(selected)?.let { route ->
                    ChosenRoute.set(routedTrip, route)
                    navigator.replace(Screen.Navigation(routedTrip))
                }
            },
        ),
        onSheetHeight = { insets = insets.copy(bottom = it.value) },
        onTopHeight = { insets = insets.copy(top = it.value) },
    )

    if (pickingTime) {
        DepartAtDialog(
            initial = departAt ?: LocalDateTime.now(clock),
            is24h = is24h,
            onLeaveNow = { departAt = null; pickingTime = false },
            onPick = { time ->
                val now = LocalDateTime.now(clock)
                val today = now.toLocalDate().atTime(time)
                departAt = if (today.isBefore(now)) today.plusDays(1) else today
                pickingTime = false
            },
            onDismiss = { pickingTime = false },
        )
    }
}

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

/** One row of the stops list. */
internal data class StopRow(val name: String, val here: Boolean = false)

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
    val onStart: () -> Unit = {},
)
