package app.calm.maps.links

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.links.LinkParser
import app.calm.maps.core.links.LinkTarget
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.ui.Screen

/**
 * Links and text other apps hand Calm Maps: `geo:` links, Google, OpenStreetMap and Apple map links, and text shared
 * from Messages and friends (spec "Open anything, share anything"). Everything goes through `:core`'s [LinkParser],
 * the one way in (ADR 0006 decision 9).
 */
object IncomingLinks {
    private const val ACTION_VIEW = "android.intent.action.VIEW"
    private const val ACTION_SEND = "android.intent.action.SEND"

    /** The text an intent carries to open: a viewed link, or shared plain text (its subject if the text is blank). */
    fun text(action: String?, data: String?, type: String?, extraText: String?, extraSubject: String?): String? = when (action) {
        ACTION_VIEW -> data?.trim()?.ifEmpty { null }
        ACTION_SEND -> if (type?.startsWith("text/") == true) {
            extraText?.trim()?.ifEmpty { null } ?: extraSubject?.trim()?.ifEmpty { null }
        } else {
            null
        }
        else -> null
    }

    /**
     * The screen [text] opens: a named spot opens its place card (with the address standing there, from [addressAt]),
     * a bare spot a dropped pin, anything else search with that text. A short link is followed with [expand] first;
     * if it can't be (no signal), search shows the link and says it needs signal. Null when nothing usable is in it.
     */
    suspend fun screenFor(
        text: String,
        expand: ShortLinks = ShortLinks.NONE,
        addressAt: suspend (LatLng) -> Address? = { null },
    ): Screen? {
        val trimmed = text.trim()
        var target = LinkParser.parse(trimmed) ?: return null
        if (target is LinkTarget.NeedsExpanding) {
            target = expand.follow(target.url)?.let(LinkParser::parse)?.takeUnless { it is LinkTarget.NeedsExpanding }
                ?: return Screen.Search(trimmed)
        }
        return when (target) {
            is LinkTarget.Coordinate -> target.label?.let { name ->
                Screen.PlaceCard(Place(target.point, addressAt(target.point) ?: Address(), name = name, source = PlaceSource.USER))
            } ?: Screen.DroppedPin(target.point)
            is LinkTarget.Query -> Screen.Search(target.text)
            is LinkTarget.NeedsExpanding -> Screen.Search(trimmed)
        }
    }
}

/**
 * Follows Google's short map links (`maps.app.goo.gl/…`) to where they go: one request per hop, reading only the
 * redirect's `Location`, never the page (ADR 0006 decision 9). [location] answers one hop; null when it can't.
 */
class ShortLinks(private val location: suspend (url: String) -> String?) {
    /** Where [url] lands once it stops being a short link; null with no signal, or after [MAX_HOPS]. */
    suspend fun follow(url: String): String? {
        var at = url
        repeat(MAX_HOPS) {
            val next = location(at) ?: return null
            if (LinkParser.parse(next) !is LinkTarget.NeedsExpanding) return next
            at = next
        }
        return null
    }

    companion object {
        /** Short links rarely take more than two hops; past this, give up. */
        const val MAX_HOPS = 5

        /** Follows nothing (no network). */
        val NONE = ShortLinks { null }
    }
}
