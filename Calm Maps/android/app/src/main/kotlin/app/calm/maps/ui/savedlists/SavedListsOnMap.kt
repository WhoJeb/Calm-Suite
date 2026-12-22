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
import app.calm.maps.ui.map.MultiListStyle
import app.calm.maps.data.places.SavedList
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
 * One pin per saved place across every shown list ([PinGroups.LISTS]): a place in several shown lists gets one pin
 * in all their colours, in list order, drawn as [style] says (split body, or the first colour with dots), with the
 * first list's icon. With [only] set, just that list shows in its own look (mockup 08's map strip), even if it is
 * hidden on the map; otherwise a list shows when [savedPinsOn] (the layers sheet's "Saved pins") and its own switch
 * are both on. Places holding a role ([roleIds]) are left to [ownPins].
 */
fun listPins(
    lists: List<ListWithPlaces>,
    savedPinsOn: Boolean,
    only: String? = null,
    roleIds: Set<String> = emptySet(),
    style: MultiListStyle = MultiListStyle.SPLIT,
): List<MapPin> {
    val shown = when {
        only != null -> lists.filter { it.list.id == only }
        savedPinsOn -> lists.filter { it.list.shownOnMap }
        else -> emptyList()
    }
    val byPlace = LinkedHashMap<String, Pair<Place, MutableList<SavedList>>>()
    for ((list, members) in shown) for (place in members) {
        if (only == null && place.id?.toString() in roleIds) continue
        byPlace.getOrPut(pinId(place)) { place to mutableListOf() }.second += list
    }
    return byPlace.map { (id, entry) ->
        val (place, inLists) = entry
        val first = inLists.first()
        val colours = inLists.map { it.colour.color }.distinct()
        MapPin(
            id = id, point = place.point, color = colours.first(), label = place.label ?: place.name,
            icon = first.icon.pinIcon, extraColors = colours.drop(1), style = style,
        )
    }
}

/** Puts [listPins] and [ownPins] on the map (Home, Work and places in no list draw only when not showing [only]). */
fun MapController.showSavedLists(
    lists: List<ListWithPlaces>,
    savedPinsOn: Boolean,
    only: String? = null,
    places: List<Place> = emptyList(),
    homeId: String? = null,
    workId: String? = null,
    style: MultiListStyle = MultiListStyle.SPLIT,
) {
    setPins(PinGroups.LISTS, listPins(lists, savedPinsOn, only, setOfNotNull(homeId, workId), style))
    setPins(PinGroups.OWN, if (only == null && savedPinsOn) ownPins(places, homeId, workId) else emptyList())
}

/** The saved place a map tap hit, if the tap was on one of [lists]' pins (mockup 08's pins open their card). */
fun savedPlaceAt(event: MapEvent, lists: List<ListWithPlaces>, own: List<Place> = emptyList()): Place? {
    if (event !is MapEvent.PinTap) return null
    if (event.group == PinGroups.OWN) return own.firstOrNull { pinId(it) == event.pinId }
    if (event.group != PinGroups.LISTS) return null
    return lists.asSequence().flatMap { it.places }.firstOrNull { pinId(it) == event.pinId }
}
