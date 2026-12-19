package app.calm.maps.links

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.links.ShareLink
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.ui.Screen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What Calm Maps opens when another app hands it a link or shares text with it. */
class IncomingLinksTest {
    private val view = "android.intent.action.VIEW"
    private val send = "android.intent.action.SEND"
    private val fed = LatLng(-37.8179789, 144.9690576)

    // ---- the text an intent carries

    @Test
    fun aViewIntentCarriesItsLink() {
        assertEquals("geo:-37.81,144.96", IncomingLinks.text(view, data = "geo:-37.81,144.96", type = null, extraText = null, extraSubject = null))
    }

    @Test
    fun sharedTextIsTheTextWithTheSubjectAsAFallback() {
        assertEquals("12 Smith St", IncomingLinks.text(send, data = null, type = "text/plain", extraText = "12 Smith St", extraSubject = "Party"))
        assertEquals("Party at Fed Square", IncomingLinks.text(send, data = null, type = "text/plain", extraText = "  ", extraSubject = "Party at Fed Square"))
    }

    @Test
    fun otherIntentsCarryNothingToOpen() {
        // The launcher, and the drive notification bringing the app back.
        assertNull(IncomingLinks.text("android.intent.action.MAIN", null, null, null, null))
        assertNull(IncomingLinks.text(null, null, null, null, null))
        assertNull(IncomingLinks.text(send, data = null, type = "image/png", extraText = null, extraSubject = null))
    }

    // ---- where it opens

    @Test
    fun aBareSpotOpensADroppedPin() = runTest {
        assertEquals(Screen.DroppedPin(LatLng(-37.81, 144.96)), IncomingLinks.screenFor("geo:-37.81,144.96"))
    }

    @Test
    fun aNamedSpotOpensItsPlaceCardWithTheAddressStandingThere() = runTest {
        val address = Address(houseNumber = "2", street = "Swanston St", locality = "Melbourne", state = "VIC")
        val screen = IncomingLinks.screenFor(
            "https://www.google.com/maps/place/Federation+Square/@-37.8179789,144.9690576,17z",
            addressAt = { if (it == fed) address else null },
        )
        assertEquals(Screen.PlaceCard(Place(fed, address, name = "Federation Square", source = PlaceSource.USER)), screen)
    }

    @Test
    fun aSharedCalmMapsPinOpensWithItsName() = runTest {
        val point = LatLng(-37.818271, 144.967062)
        val screen = IncomingLinks.screenFor(ShareLink.build(point, "Mum's").text)
        assertEquals(Screen.PlaceCard(Place(point, name = "Mum's", source = PlaceSource.USER)), screen)
    }

    @Test
    fun anAddressOrTextOpensSearchWithIt() = runTest {
        assertEquals(Screen.Search("12 Smith St, Fitzroy VIC 3065"), IncomingLinks.screenFor("Party at mine!\n12 Smith St, Fitzroy VIC 3065\nBring snacks"))
        assertEquals(Screen.Search("12 Smith St Newtown"), IncomingLinks.screenFor("geo:0,0?q=12+Smith+St+Newtown"))
    }

    @Test
    fun aShortLinkIsFollowedThenOpened() = runTest {
        val hops = mapOf(
            "https://maps.app.goo.gl/AbC123" to "https://goo.gl/maps/xyz",
            "https://goo.gl/maps/xyz" to "https://www.google.com/maps/place/Federation+Square/@-37.8179789,144.9690576,17z",
        )
        val screen = IncomingLinks.screenFor("Fed Square https://maps.app.goo.gl/AbC123", expand = ShortLinks { hops[it] })
        assertEquals(Screen.PlaceCard(Place(fed, name = "Federation Square", source = PlaceSource.USER)), screen)
    }

    @Test
    fun aShortLinkThatCantBeFollowedIsLeftInSearchToSaySo() = runTest {
        // No signal: search shows "This short link needs signal to open."
        val screen = IncomingLinks.screenFor("https://maps.app.goo.gl/AbC123", expand = ShortLinks { null })
        assertEquals(Screen.Search("https://maps.app.goo.gl/AbC123"), screen)
    }

    @Test
    fun aShortLinkThatGoesInCirclesIsGivenUpOn() = runTest {
        var asked = 0
        val loop = ShortLinks { asked++; "https://maps.app.goo.gl/again" }
        assertEquals(Screen.Search("https://maps.app.goo.gl/AbC123"), IncomingLinks.screenFor("https://maps.app.goo.gl/AbC123", expand = loop))
        assertEquals(ShortLinks.MAX_HOPS, asked)
    }

    @Test
    fun nothingUsableOpensNothing() = runTest {
        assertNull(IncomingLinks.screenFor("https://example.com/not-a-map"))
        assertNull(IncomingLinks.screenFor("geo:-137.81,144.96"))
    }
}
