package app.calm.maps.ui.home

import app.calm.maps.core.place.Place
import app.calm.maps.data.places.PlaceRole
import app.calm.maps.data.routing.formatMinutes
import app.calm.maps.ui.savedlists.plainName

/*
 * The words of Home's Home and Work chips and of search's pick mode (ADR 0006 amendment 2026-12-20 (2)), with no
 * screen, so they are tested.
 */

/** The chip's drive time ("12 min"), as the route preview writes it; null with no time. */
fun chipTime(minutes: Int?): String? = minutes?.let(::formatMinutes)

/** The one-time hint above the chips, naming the chips that are set; null when neither is. */
fun holdHint(home: Boolean, work: Boolean): String? = when {
    home && work -> "Hold Home or Work for its card"
    home -> "Hold Home for its card"
    work -> "Hold Work for its card"
    else -> null
}

/** The snackbar after a pick: "Home is now 12 Smith St". */
fun pickedText(role: PlaceRole, place: Place): String =
    plainName(place)?.let { "${role.label} is now $it" } ?: "${role.label} is set"

/** The pick mode's header: "Choose your Home". */
fun pickTitle(role: PlaceRole): String = "Choose your ${role.label}"
