package app.calm.maps.ui

import androidx.activity.compose.BackHandler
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
    val map = rememberMapLibreController(viewModel.lastCamera)
    val stack by viewModel.backStack.collectAsStateWithLifecycle()
    val screen = stack.last()

    LaunchedEffect(map) { map.camera.collect { viewModel.lastCamera = it } }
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val driving = screen is Screen.Navigation
    LaunchedEffect(map, driving) {
        if (driving) return@LaunchedEffect
        while (!container.location.hasPermission()) delay(3_000)
        // The first position of a run takes the map there, once, if still on Home (not when a link or a screen has
        // put the map somewhere on purpose): until then it sits on the mockups' Newtown.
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
