package app.calm.maps.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleEventObserver
import app.calm.maps.core.map.MapStart
import app.calm.maps.data.location.PlatformLocationSource
import app.calm.maps.data.settings.MapMemory
import app.calm.maps.ui.map.CameraState
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import app.calm.maps.ui.map.UserLocation
import kotlinx.coroutines.delay
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import app.calm.maps.data.search.LocalLocationProvider
import app.calm.maps.data.search.LocationProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.calm.maps.AppContainer
import app.calm.maps.service.ActiveDrive
import app.calm.maps.drivermode.DriverMode
import app.calm.maps.ui.downloads.DownloadsScreen
import app.calm.maps.ui.drivermode.DriverModeScreen
import app.calm.maps.ui.droppedpin.DroppedPinScreen
import app.calm.maps.ui.home.HomeScreen
import app.calm.maps.ui.layers.LayersScreen
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.MapLibreMapView
import app.calm.maps.ui.map.rememberMapLibreController
import app.calm.maps.ui.navigation.NavigationScreen
import app.calm.maps.ui.placecard.PlaceCardScreen
import app.calm.maps.ui.routepreview.ResumeTripPrompt
import app.calm.maps.ui.routepreview.RoutePreviewScreen
import app.calm.maps.ui.savedlists.SavedListsScreen
import app.calm.maps.ui.search.SearchScreen

/** The screens' access to the app's dependencies (repositories, clock, search). */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("No AppContainer") }

/**
 * The app shell: one map, drawn once and never recreated, with the current [Screen] drawn over it. Screens reach
 * the map through [LocalMapController] and move between each other through [Navigator].
 */
@Composable
fun CalmMapsApp(container: AppContainer, viewModel: MapsViewModel = viewModel()) {
    val context = LocalContext.current
    val memory = remember { MapMemory.get(context) }
    // A cold start opens where the map was left, or where the phone was last seen if that's newer; a fresh install
    // on the whole of Australia (ADR 0006 amendment 2026-12-20). A recreated activity keeps this run's camera.
    val map = rememberMapLibreController(
        remember {
            viewModel.lastCamera ?: MapStart.choose(memory.savedView(), container.location.lastSeen())
                .let { CameraState(it.centre, it.zoom) }
                .also { viewModel.lastCamera = it }
        },
    )
    val stack by viewModel.backStack.collectAsStateWithLifecycle()
    val screen = stack.last()

    // Each settled view is kept for next time (at most every few seconds), and the last one when the app goes to the
    // background.
    LaunchedEffect(map) {
        map.camera.drop(1).collect {
            viewModel.lastCamera = it
            memory.offer(it.target, it.zoom)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, map) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) map.camera.value.let { memory.offer(it.target, it.zoom, now = true) }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Location is asked for once, on first launch, with the locate button's own prompt. Refused, it isn't asked again
    // here; the locate button and the route preview's Allow still ask.
    val firstAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        if (memory.locationAsked) return@LaunchedEffect
        memory.markLocationAsked()
        if (!container.location.hasPermission()) firstAsk.launch(PlatformLocationSource.PERMISSIONS)
    }
    // Long-press drops a pin from any screen with the map in view, except while driving.
    LaunchedEffect(map) {
        map.events.collect { event ->
            if (event is MapEvent.LongPress && viewModel.backStack.value.last().let { it !is Screen.Navigation && it != Screen.DriverMode }) {
                val top = viewModel.backStack.value.last()
                if (top is Screen.DroppedPin) viewModel.replace(Screen.DroppedPin(event.point))
                else viewModel.open(Screen.DroppedPin(event.point))
            }
        }
    }
    // A drive still running when the app is reopened (from its notification) goes straight back to its screen.
    LaunchedEffect(Unit) {
        ActiveDrive.drive.value?.let { if (viewModel.backStack.value.last() !is Screen.Navigation) viewModel.open(Screen.Navigation(it.trip)) }
        if (DriverMode.run.value != null && viewModel.backStack.value.last() != Screen.DriverMode) viewModel.open(Screen.DriverMode)
    }
    // "You are here": while the app is on screen and location is allowed, the dot follows the phone on every
    // screen but Navigation, which draws its own driving arrow. Waits quietly until permission is given.
    val driving = screen is Screen.Navigation
    LaunchedEffect(map, driving) {
        if (driving) return@LaunchedEffect
        while (!container.location.hasPermission()) delay(3_000)
        // The first position of a run takes the map there, once, if still on Home (not when a link or a screen has
        // put the map somewhere on purpose): until then it sits on the view it opened on.
        fun centreOnce(at: app.calm.maps.core.geo.LatLng) {
            if (viewModel.centredOnUser) return
            viewModel.centredOnUser = true
            if (viewModel.backStack.value.size == 1) map.moveTo(at, zoom = 14.0, animate = false)
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            container.location.lastKnown()?.let {
                map.setUserLocation(UserLocation(it.position, it.bearingDegrees))
                centreOnce(it.position)
            }
            container.location.fixes.collect {
                map.setUserLocation(UserLocation(it.position, it.bearingDegrees))
                centreOnce(it.position)
            }
        }
    }
    BackHandler(enabled = stack.size > 1) { viewModel.back() }

    CompositionLocalProvider(
        LocalMapController provides map,
        LocalAppContainer provides container,
        // Search measures distances from where the phone is, once there's a fix (ADR 0006 decision 5).
        LocalLocationProvider provides LocationProvider { container.location.lastKnown()?.position },
    ) {
        Box(Modifier.fillMaxSize()) {
            MapLibreMapView(map, Modifier.fillMaxSize())
            when (screen) {
                Screen.Home -> {
                    HomeScreen(viewModel)
                    ResumeTripPrompt(viewModel)
                }
                is Screen.Search -> SearchScreen(screen, viewModel)
                is Screen.PlaceCard -> PlaceCardScreen(screen, viewModel)
                is Screen.DroppedPin -> DroppedPinScreen(screen, viewModel)
                is Screen.RoutePreview -> RoutePreviewScreen(screen, viewModel)
                is Screen.Navigation -> NavigationScreen(screen, viewModel)
                Screen.Layers -> LayersScreen(viewModel)
                is Screen.SavedLists -> SavedListsScreen(screen, viewModel)
                Screen.Downloads -> DownloadsScreen(viewModel)
                Screen.DriverMode -> DriverModeScreen(viewModel)
            }
        }
    }
}
