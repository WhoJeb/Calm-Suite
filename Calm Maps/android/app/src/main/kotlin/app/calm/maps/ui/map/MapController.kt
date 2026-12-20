package app.calm.maps.ui.map

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.calm.maps.core.driving.Alert
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * What a screen may ask of the one shared map, in `:core` types only. Screens never touch MapLibre: they get
 * this from [LocalMapController] and say what to show; [MapLibreController] does the drawing.
 *
 * Everything here is state, not a command queue: setting pins, routes or a layer replaces what was there and
 * survives a style reload (base map or light/dark switch).
 */
interface MapController {
    /** Where the camera is, updated when it stops moving. */
    val camera: StateFlow<CameraState>

    /** Taps and long-presses on the map, for the screen on top to act on. */
    val events: Flow<MapEvent>

    /** Centres on [target], at [zoom] if given (else the current zoom). */
    fun moveTo(target: LatLng, zoom: Double? = null, animate: Boolean = true)

    /**
     * Moves the camera to [camera]: target, zoom, bearing (degrees clockwise from north, at the top of the screen) and
     * tilt (degrees from straight down). Eases over [durationMillis]; 0 jumps. Following a moving car calls this about
     * once a second with a duration to match, so the map glides instead of stepping.
     */
    fun moveCamera(camera: CameraState, durationMillis: Int = 600)

    /** Shows the "you are here" marker at [location], or hides it for null. It sits above pins and routes. */
    fun setUserLocation(location: UserLocation?)

    /** Frames every point (a route, a list's pins), clear of the [setInsets] areas. One point just centres on it. */
    fun fitBounds(points: List<LatLng>, animate: Boolean = true)

    /**
     * The parts of the screen covered by sheets and cards, in dp, so camera moves centre on the visible map.
     * A screen sets this as its sheet moves; the bottom inset is usually the sheet's height.
     */
    fun setInsets(insets: MapInsets)

    /** The part of the map on screen ("Download what's on screen"), or null before the map is ready. */
    fun visibleArea(): Bbox?

    /** Replaces the pins in [group] (e.g. [PinGroups.SEARCH]); other groups are untouched. Empty clears it. */
    fun setPins(group: String, pins: List<MapPin>)

    /** Replaces the route lines on the map: the chosen route on top, alternates under it. Empty clears them. */
    fun setRoutes(routes: List<RouteLine>)

    /**
     * Driver mode's racetrack (ADR 0009 amendment (3)): the course drawn as a track, and over it the racing line in
     * brake / corner / throttle colours with kerbs on the inside of corners. Null clears it. Under labels and pins.
     */
    fun setTrack(track: Track?)

    /** Which base map is drawn under everything (GLOSSARY "Base map"). */
    fun setBaseMap(baseMap: BaseMap)

    /** Turns one layer on or off (GLOSSARY "Layer"). Saved lists are shown through [setPins], one group per list. */
    fun setLayerVisible(layer: MapLayer, visible: Boolean)

    /**
     * Replaces what a Driving layer draws (it shows only while [setLayerVisible] has it on). Point alerts become
     * markers (a camera tile, a hazard tile, a violet "RBT" pin); road sections become road shading (mockup 07's
     * mobile camera hotspots, point-to-point zones, closed roads). Alerts outside their validity are left out, and
     * an RBT marker is drawn at its fade for the time of the call, so set it again now and then to keep it fading.
     * Street-in-suburb alerts are never drawn (ADR 0008 point 3). Rain radar takes no alerts.
     */
    fun setLayerAlerts(layer: MapLayer, alerts: List<Alert>)

    /**
     * What the rain radar layer draws (it shows only while [setLayerVisible] has [MapLayer.RAIN_RADAR] on). Null
     * removes the radar's tiles from the map, so nothing more is fetched for it.
     */
    fun setRadar(radar: RadarImages?)
}

/**
 * The rain radar's pictures: [tileUrls] are its frames' raster tiles with MapLibre's `{z}/{x}/{y}` left in, oldest
 * first, and [shown] is the one drawn. With [keepAll] (playback) every frame's tiles load, so frames swap without a
 * blank; otherwise only the shown frame's do. Tiles are never asked for above [maxZoom]: closer in, the map enlarges
 * the [maxZoom] tiles (RainViewer's free radar stops at zoom 7).
 */
data class RadarImages(
    val tileUrls: List<String>,
    val shown: Int,
    val maxZoom: Int,
    /** The tiles' size in pixels (256 or 512). */
    val tileSize: Int,
    val keepAll: Boolean = false,
) {
    init {
        require(shown in tileUrls.indices) { "Frame $shown of ${tileUrls.size}" }
    }
}

/** The camera, in `:core` terms. */
data class CameraState(
    val target: LatLng,
    val zoom: Double,
    val bearing: Double = 0.0,
    val tilt: Double = 0.0,
)

/**
 * The "you are here" marker: a teal dot in a soft halo, with a pale cone toward [headingDegrees] when the phone knows
 * which way it faces; or, while [driving], mockup 06's teal arrow pointing along [headingDegrees].
 */
data class UserLocation(val point: LatLng, val headingDegrees: Double? = null, val driving: Boolean = false)

/** Covered edges of the map, in dp. */
data class MapInsets(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    companion object {
        val NONE = MapInsets()
    }
}

sealed interface MapEvent {
    data class Tap(val point: LatLng) : MapEvent

    /** Long-press drops a pin (mockup 04). */
    data class LongPress(val point: LatLng) : MapEvent

    /** A pin from [setPins][MapController.setPins] was tapped. */
    data class PinTap(val group: String, val pinId: String) : MapEvent

    /** A Driving layer's marker (a camera, a mobile site, a hazard, an RBT marker) was tapped: [alertId] is its Alert's id. */
    data class AlertTap(val layer: MapLayer, val alertId: String) : MapEvent
}

/**
 * One pin, drawn as the mockups' teardrop: [color] is the saved list's colour, or peach for a search result or
 * dropped pin; [icon] is the white line icon inside it (the list's icon); [label] is written beside it.
 * Pins in [PinGroups.SELECTED] draw larger with a soft peach disc; a [PinGroups.DROPPED] pin is the big peach pin
 * with a dark dot (mockup 04), whatever its colour and icon.
 */
data class MapPin(
    val id: String,
    val point: LatLng,
    val color: Color,
    val label: String? = null,
    val icon: PinIcon = PinIcon.DOT,
    /** Further list colours, for a place in several shown lists; drawn as [style] says. */
    val extraColors: List<Color> = emptyList(),
    val style: MultiListStyle = MultiListStyle.SPLIT,
) {
    /** Every colour the pin shows, its own first. */
    val colors: List<Color> get() = listOf(color) + extraColors
}

/** How one pin shows a place's several lists: the body split into their colours, or one colour with small dots. */
enum class MultiListStyle { SPLIT, DOTS }

/**
 * Pin image names, built and read back without Android: `calm-pin-<HEX>[_<HEX>…]-<icon>[-dots]`, at most
 * [MAX_COLOURS] colours. One colour keeps the old single-colour name.
 */
object PinImageName {
    const val MAX_COLOURS = 4
    private val NAME = Regex("calm-pin-([0-9A-F]{6}(?:_[0-9A-F]{6})*)-([a-z]+)(-dots)?")

    fun of(hexes: List<String>, icon: PinIcon, style: MultiListStyle = MultiListStyle.SPLIT): String {
        val colours = hexes.take(MAX_COLOURS).map { it.removePrefix("#").uppercase() }
        val dots = if (style == MultiListStyle.DOTS && colours.size > 1) "-dots" else ""
        return "calm-pin-${colours.joinToString("_")}-${icon.key}$dots"
    }

    /** The colours (hex, no #) and icon key of a pin image name, or null when it isn't one. */
    fun parse(name: String): Pair<List<String>, String>? =
        NAME.matchEntire(name)?.let { it.groupValues[1].split('_') to it.groupValues[2] }

    fun isDots(name: String): Boolean = NAME.matchEntire(name)?.groupValues?.get(3)?.isNotEmpty() == true
}

/** The line icon inside a pin, from the mockups' icon set. */
enum class PinIcon(internal val key: String) {
    DOT("dot"), HEART("heart"), FLAG("flag"), BRIEFCASE("brief"), STAR("star"), HOME("home"),
    CUP("cup"), FOOD("food"), GLASS("glass"), BASKET("basket"), FUEL("fuel"), TRAIN("train"),
}

/** Pin groups the screens share; a saved list uses `PinGroups.list(id)`. */
object PinGroups {
    const val SEARCH = "search"
    const val SELECTED = "selected"
    const val DROPPED = "dropped"
    const val STOPS = "stops"
    /** Home, Work and saved places in no list ([app.calm.maps.ui.savedlists.ownPins]). */
    const val OWN = "own"
    /** Every saved list's places, one pin each ([app.calm.maps.ui.savedlists.listPins]). */
    const val LISTS = "lists"
    fun list(listId: String) = "list:$listId"
}

/** A course as a track: its centreline (closed courses repeat the first point at the end) and its racing line. */
data class Track(val centre: List<LatLng>, val line: app.calm.maps.core.drivermode.RacingLine?)

/** A route's full road shape and whether it is the chosen one (alternates draw muted, under it). */
data class RouteLine(val id: String, val points: List<LatLng>, val selected: Boolean)

/** GLOSSARY "Base map": exactly one at a time. */
enum class BaseMap { SIMPLE, SATELLITE }

/** GLOSSARY "Layer", except saved lists (pins) and the base map. */
enum class MapLayer { SPEED_CAMERAS, MOBILE_CAMERA_HOTSPOTS, ROAD_HAZARDS, RBT_MARKERS, RAIN_RADAR }

/** The shared map, provided once by the app shell. */
val LocalMapController = staticCompositionLocalOf<MapController> { error("No MapController: use inside CalmMapsApp") }
