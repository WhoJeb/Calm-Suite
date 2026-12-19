package app.calm.maps.ui

import androidx.lifecycle.ViewModel
import app.calm.maps.core.geo.LatLng
import app.calm.maps.ui.map.CameraState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The app shell's state: a back stack of [Screen]s (Home always at the bottom) and the last map camera, so a
 * recreated activity puts the map back where it was.
 *
 * Drive state (route progress, speed, alerts) does not live here: it belongs to the navigation foreground
 * service (ADR 0004 decision 5). TODO(process death): the stack is in memory only for now.
 */
class MapsViewModel : ViewModel(), Navigator {
    private val stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))

    /** Every screen, bottom first. */
    val backStack: StateFlow<List<Screen>> = stack.asStateFlow()

    /** The screen on top. */
    val screen: Screen get() = stack.value.last()

    /** Where the map was last; starts on Newtown, Sydney (the suburb in the mockups) until location exists. */
    var lastCamera: CameraState = CameraState(target = LatLng(-33.8978, 151.1794), zoom = 14.0)

    /** Whether the map has been taken to the phone's position yet; once per run of the app, on Home. */
    var centredOnUser: Boolean = false

    override fun open(screen: Screen) = stack.update { if (it.last() == screen) it else it + screen }

    override fun replace(screen: Screen) = stack.update { if (it.size == 1) it + screen else it.dropLast(1) + screen }

    override fun back(): Boolean {
        if (stack.value.size <= 1) return false
        stack.update { it.dropLast(1) }
        return true
    }

    override fun home() = stack.update { listOf(Screen.Home) }
}
