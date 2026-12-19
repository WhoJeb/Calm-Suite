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

/** Home's and Work's pin colour (not a list colour, so they read as the user's own). */
val OWN_ROLE_PIN = Color(0xFF2F8F92)

/** A saved place in no list (labelled or noted, like "Mum's"): a plain pin. */
val OWN_PLACE_PIN = Color(0xFF6B7A8C)

/**
 * The pins for saved places no list draws: Home (house), Work (briefcase), then any place saved with a label or note
 * but in no list. Home and Work always draw here, as themselves, even when they're also in a list ([withoutRoles]).
 */
fun ownPins(places: List<Place>, homeId: String?, workId: String?): List<MapPin> {
    val byId = places.associateBy { it.id?.toString() }
    val roles = listOfNotNull(
        homeId?.let(byId::get)?.let { MapPin(pinId(it), it.point, OWN_ROLE_PIN, label = "Home", icon = PinIcon.HOME) },
        workId?.let(byId::get)?.let { MapPin(pinId(it), it.point, OWN_ROLE_PIN, label = "Work", icon = PinIcon.BRIEFCASE) },
    )
    val roleIds = setOfNotNull(homeId, workId)
    val loose = places.filter { it.lists.isEmpty() && it.id?.toString() !in roleIds }
        .map { MapPin(pinId(it), it.point, OWN_PLACE_PIN, label = it.label ?: it.name, icon = PinIcon.DOT) }
    return roles + loose
}

/** [lists] without the places holding a role, which [ownPins] draws instead, so Home never draws twice. */
fun withoutRoles(lists: List<ListWithPlaces>, roleIds: Set<String>): List<ListWithPlaces> =
    if (roleIds.isEmpty()) lists
    else lists.map { it.copy(places = it.places.filter { p -> p.id?.toString() !in roleIds }) }

/**
 * Puts saved lists' pins on the map, one pin group per list ([PinGroups.list]) in the list's colour and icon, plus
 * Home, Work and places in no list ([ownPins], [PinGroups.OWN]). With [only] set, just that list shows (mockup 08's
 * map strip shows only the open list), even if it is hidden on the map; otherwise each list shows when [savedPinsOn]
 * (the layers sheet's "Saved pins") and the list's own switch are both on, and the user's own pins with
 * [savedPinsOn].
 */
fun MapController.showSavedLists(
    lists: List<ListWithPlaces>,
    savedPinsOn: Boolean,
    only: String? = null,
    places: List<Place> = emptyList(),
    homeId: String? = null,
    workId: String? = null,
) {
    val drawn = if (only != null) lists else withoutRoles(lists, setOfNotNull(homeId, workId))
    for ((list, members) in drawn) {
        val shown = if (only != null) list.id == only else savedPinsOn && list.shownOnMap
        setPins(
            PinGroups.list(list.id),
            if (!shown) emptyList()
            else members.map { MapPin(id = pinId(it), point = it.point, color = list.colour.color, label = it.label ?: it.name, icon = list.icon.pinIcon) },
        )
    }
    setPins(PinGroups.OWN, if (only == null && savedPinsOn) ownPins(places, homeId, workId) else emptyList())
}

/** The saved place a map tap hit, if the tap was on one of [lists]' pins (mockup 08's pins open their card). */
fun savedPlaceAt(event: MapEvent, lists: List<ListWithPlaces>, own: List<Place> = emptyList()): Place? {
    if (event !is MapEvent.PinTap) return null
    if (event.group == PinGroups.OWN) return own.firstOrNull { pinId(it) == event.pinId }
    val list = lists.firstOrNull { PinGroups.list(it.list.id) == event.group } ?: return null
    return list.places.firstOrNull { pinId(it) == event.pinId }
}
