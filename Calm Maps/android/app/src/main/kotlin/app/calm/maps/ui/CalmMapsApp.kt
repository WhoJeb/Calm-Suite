package app.calm.maps.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.calm.maps.AppContainer
import app.calm.maps.service.ActiveDrive
import app.calm.maps.ui.droppedpin.DroppedPinScreen
import app.calm.maps.ui.home.HomeScreen
import app.calm.maps.ui.layers.LayersScreen
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.MapLibreMapView
import app.calm.maps.ui.map.rememberMapLibreController
import app.calm.maps.ui.navigation.NavigationScreen
import app.calm.maps.ui.placecard.PlaceCardScreen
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
            if (event is MapEvent.LongPress && viewModel.backStack.value.last() !is Screen.Navigation) {
                val top = viewModel.backStack.value.last()
                if (top is Screen.DroppedPin) viewModel.replace(Screen.DroppedPin(event.point))
                else viewModel.open(Screen.DroppedPin(event.point))
            }
        }
    }
    // A drive still running when the app is reopened (from its notification) goes straight back to its screen.
    LaunchedEffect(Unit) {
        ActiveDrive.drive.value?.let { if (viewModel.backStack.value.last() !is Screen.Navigation) viewModel.open(Screen.Navigation(it.trip)) }
    }
    BackHandler(enabled = stack.size > 1) { viewModel.back() }

    CompositionLocalProvider(LocalMapController provides map, LocalAppContainer provides container) {
        Box(Modifier.fillMaxSize()) {
            MapLibreMapView(map, Modifier.fillMaxSize())
            when (screen) {
                Screen.Home -> HomeScreen(viewModel)
                is Screen.Search -> SearchScreen(screen, viewModel)
                is Screen.PlaceCard -> PlaceCardScreen(screen, viewModel)
                is Screen.DroppedPin -> DroppedPinScreen(screen, viewModel)
                is Screen.RoutePreview -> RoutePreviewScreen(screen, viewModel)
                is Screen.Navigation -> NavigationScreen(screen, viewModel)
                Screen.Layers -> LayersScreen(viewModel)
                Screen.SavedLists -> SavedListsScreen(viewModel)
            }
        }
    }
}
