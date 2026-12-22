package app.calm.maps.ui.savedlists

import app.calm.maps.core.links.ShareLink
import app.calm.maps.core.place.Place

/*
 * Looking after saved lists (ADR 0006 amendment 2026-12-20), the parts with no screen: what Share sends, which
 * places the Saved screen lists as "Other saved places", and the words of Delete and Undo.
 */

/**
 * What a place is called when its label is a role's ("Home"): its own name, else its street address ("3/12 Smith St"),
 * else its suburb; null for a bare pin. "Replaces 12 Smith St", "Home is now 12 Smith St".
 */
fun plainName(place: Place): String? = place.name ?: streetAddress(place) ?: place.address.locality

/** "3/12 Smith St", or null with no street. */
private fun streetAddress(place: Place): String? {
    val a = place.address
    return listOfNotNull(a.unit?.let { "$it/" }, a.houseNumber, a.street).joinToString(" ").replace("/ ", "/").ifBlank { null }
}

/** A saved place's name as the screens show it: the user's label, else its own name, else its street. */
fun placeTitle(place: Place): String = place.label ?: place.name ?: place.address.street ?: "Pin"

/** "12 Smith St, Newtown NSW 2042", or null for a pin with no address. */
internal fun shareAddress(place: Place): String? {
    val a = place.address
    val street = streetAddress(place)
    val area = listOfNotNull(a.locality, a.state, a.postcode).joinToString(" ").ifBlank { null }
    return listOfNotNull(street, area).joinToString(", ").ifBlank { null }
}

/**
 * What a list's Share sends, as plain text: the list's name, then for each place its name, its address and a map
 * link anyone can open ([ShareLink]). A bare address is its own name, so it isn't written twice.
 */
fun listShareText(name: String, places: List<Place>): String {
    val blocks = places.map { place ->
        val address = shareAddress(place)
        val own = place.label ?: place.name
        val title = own ?: address ?: "Dropped pin"
        listOfNotNull(title, address.takeIf { own != null }, ShareLink.build(place.point).url).joinToString("\n")
    }
    return (listOf(name.trim()) + blocks).joinToString("\n\n")
}

/** The saved places in no list, other than Home and Work (which the Saved screen shows at the top). */
fun otherSavedPlaces(places: List<Place>, homeId: String?, workId: String?): List<Place> {
    val roles = setOfNotNull(homeId, workId)
    return places.filter { it.lists.isEmpty() && it.id?.toString() !in roles }
}

/** The line under "Delete place" when deleting it would also un-set Home or Work; null when it wouldn't. */
fun roleWarning(isHome: Boolean, isWork: Boolean): String? = when {
    isHome && isWork -> "Also un-sets Home and Work"
    isHome -> "Also un-sets Home"
    isWork -> "Also un-sets Work"
    else -> null
}

/** What the Undo snackbar says after each removal. */
object UndoText {
    fun removed(listName: String) = "Removed from $listName"

    fun deletedPlace(title: String) = "Deleted $title"

    fun deletedList(name: String) = "Deleted $name. Its places are still saved."
}
