package app.calm.maps.ui.savedlists

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.calm.maps.core.place.Place
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapEvent
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
import app.calm.maps.ui.map.PinIcon
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.ListColours

/** The list colour as drawn (`--rose`, `--blue`, `--green`, `--violet`, `--terra`). */
val ListColour.color: Color
    get() = when (this) {
        ListColour.ROSE -> ListColours.Rose
        ListColour.BLUE -> ListColours.Blue
        ListColour.GREEN -> ListColours.Green
        ListColour.VIOLET -> ListColours.Violet
        ListColour.TERRACOTTA -> ListColours.Terracotta
    }

/** The list's tile and chip icon. */
val ListIcon.vector: ImageVector
    get() = when (this) {
        ListIcon.HEART -> CalmIcons.Heart
        ListIcon.FLAG -> CalmIcons.Flag
        ListIcon.BRIEFCASE -> CalmIcons.Brief
        ListIcon.STAR -> CalmIcons.Star
        ListIcon.PIN -> CalmIcons.Pin
        ListIcon.CUP -> CalmIcons.Cup
        ListIcon.HOME -> CalmIcons.Home
    }

/** The white line icon inside the list's map pins (a plain pin list gets the dot). */
val ListIcon.pinIcon: PinIcon
    get() = when (this) {
        ListIcon.HEART -> PinIcon.HEART
        ListIcon.FLAG -> PinIcon.FLAG
        ListIcon.BRIEFCASE -> PinIcon.BRIEFCASE
        ListIcon.STAR -> PinIcon.STAR
        ListIcon.PIN -> PinIcon.DOT
        ListIcon.CUP -> PinIcon.CUP
        ListIcon.HOME -> PinIcon.HOME
    }

/** A saved place's pin id: its stored id (every saved place has one). */
fun pinId(place: Place): String = place.id?.toString() ?: "${place.lat},${place.lng}"

/**
 * Puts saved lists' pins on the map, one pin group per list ([PinGroups.list]) in the list's colour and icon. With
 * [only] set, just that list shows (mockup 08's map strip shows only the open list), even if it is hidden on the
 * map; otherwise each list shows when [savedPinsOn] (the layers sheet's "Saved pins") and the list's own switch are
 * both on.
 */
fun MapController.showSavedLists(lists: List<ListWithPlaces>, savedPinsOn: Boolean, only: String? = null) {
    for ((list, places) in lists) {
        val shown = if (only != null) list.id == only else savedPinsOn && list.shownOnMap
        setPins(
            PinGroups.list(list.id),
            if (!shown) emptyList()
            else places.map { MapPin(id = pinId(it), point = it.point, color = list.colour.color, label = it.label ?: it.name, icon = list.icon.pinIcon) },
        )
    }
}

/** The saved place a map tap hit, if the tap was on one of [lists]' pins (mockup 08's pins open their card). */
fun savedPlaceAt(event: MapEvent, lists: List<ListWithPlaces>): Place? {
    if (event !is MapEvent.PinTap) return null
    val list = lists.firstOrNull { PinGroups.list(it.list.id) == event.group } ?: return null
    return list.places.firstOrNull { pinId(it) == event.pinId }
}
