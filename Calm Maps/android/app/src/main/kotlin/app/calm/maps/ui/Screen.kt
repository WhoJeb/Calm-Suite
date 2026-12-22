package app.calm.maps.ui

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.places.PlaceRole

/**
 * Where the app is: one entry per screen, carrying what that screen shows. The shared map stays behind all of
 * them; a screen only draws its sheet and controls (ADR 0004 decision 6, the nine mockup screens).
 */
sealed interface Screen {
    /** Mockup 01 (and 09 in the light palette). */
    data object Home : Screen

    /**
     * Mockup 02. [query] is the text in the box when the screen opens (a pasted link, a chip's word). With
     * [pickStop], it was opened by the route preview's "+ Stop": the chosen result joins the trip being planned.
     * With [pickStart], by the route preview's "Choose a start": the chosen result takes the place of "Your location".
     * With [voice], it was opened by Home's mic and starts listening straight away. With [pickRole], it was opened by
     * Home's "Set Home" or "Set Work": the chosen result becomes Home or Work (ADR 0006 amendment 2026-12-20 (2)).
     */
    data class Search(
        val query: String = "",
        val pickStop: Boolean = false,
        val voice: Boolean = false,
        val pickRole: PlaceRole? = null,
        val pickStart: Boolean = false,
    ) : Screen

    /** Mockup 03. */
    data class PlaceCard(val place: Place) : Screen

    /** Mockup 04. */
    data class DroppedPin(val point: LatLng) : Screen

    /**
     * Mockup 05. [trip] is where to go: its stops, starting from "Your location", unless it has a
     * [app.calm.maps.core.trip.Stop.isHere] stop of its own (a saved or resumed plan), which then stays where it is.
     */
    data class RoutePreview(val trip: Trip) : Screen

    /**
     * Mockup 06. [start] is a start the user chose on the route preview, for when this screen has to route the drive
     * itself (Driver mode's "Your route to …"); null means from the phone's position.
     */
    data class Navigation(val trip: Trip, val start: LatLng? = null) : Screen

    /** Mockup 07. */
    data object Layers : Screen

    /** Mockup 08. [openList] is the list to open with (a list chip on Home); null opens with every list closed. */
    data class SavedLists(val openList: String? = null) : Screen

    /** Offline maps: city downloads (not in the mockups; built from their parts). From Layers and Home's profile button. */
    data object Downloads : Screen

    /** Driver mode (ADR 0009): pick a course, confirm it's closed, then the calls. From the Layers sheet's Driving group. */
    data object DriverMode : Screen
}

/** How screens move between each other, without knowing about [MapsViewModel]. */
interface Navigator {
    /** Puts [screen] on top; back returns to the one before. */
    fun open(screen: Screen)

    /** Swaps the top screen for [screen] (e.g. route preview → navigating), so back skips the old one. */
    fun replace(screen: Screen)

    /** Back one screen; false on Home (the system then leaves the app). */
    fun back(): Boolean

    /** Back to Home, dropping everything above it. */
    fun home()
}
