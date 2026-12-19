package app.calm.maps.ui.savedlists

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.calm.maps.data.places.ListColour
import app.calm.maps.data.places.ListIcon
import app.calm.maps.data.places.ListWithPlaces
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.map.MapController
import app.calm.maps.ui.map.MapPin
import app.calm.maps.ui.map.PinGroups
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
        ListIcon.HEART -> MoreIcons.Heart
        ListIcon.FLAG -> MoreIcons.Flag
        ListIcon.BRIEFCASE -> MoreIcons.Brief
        ListIcon.STAR -> MoreIcons.Star
        ListIcon.PIN -> MoreIcons.Pin
        ListIcon.CUP -> MoreIcons.Cup
        ListIcon.HOME -> MoreIcons.Home
    }

/**
 * Puts saved lists' pins on the map, one pin group per list ([PinGroups.list]) in the list's colour. With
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
            else places.map { MapPin(id = it.id?.toString() ?: "${it.lat},${it.lng}", point = it.point, color = list.colour.color, label = it.label ?: it.name) },
        )
    }
}
