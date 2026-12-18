package app.calm.maps.core.links

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkParserTest {
    private fun spot(lat: Double, lon: Double, label: String? = null, zoom: Double? = null) =
        LinkTarget.Coordinate(LatLng(lat, lon), label, zoom)

    @Test
    fun geoUriWithCoordinatesOpensThatSpot() {
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("geo:-37.81,144.96"))
    }

    @Test
    fun geoUriWithATextQuerySearchesForIt() {
        assertEquals(LinkTarget.Query("12 Smith St Fitzroy"), LinkParser.parse("geo:0,0?q=12 Smith St Fitzroy"))
        assertEquals(LinkTarget.Query("12 Smith St Fitzroy"), LinkParser.parse("geo:0,0?q=12+Smith+St+Fitzroy"))
        assertEquals(LinkTarget.Query("12 Smith St, Fitzroy"), LinkParser.parse("geo:0,0?q=12%20Smith%20St%2C%20Fitzroy"))
    }

    @Test
    fun geoUriKeepsTheZoomItAskedFor() {
        assertEquals(spot(-37.81, 144.96, zoom = 15.0), LinkParser.parse("geo:-37.81,144.96?z=15"))
    }

    @Test
    fun geoUriWithCoordinatesInTheQueryUsesThemAndTheirLabel() {
        assertEquals(
            spot(-37.81, 144.96, label = "Mum's"),
            LinkParser.parse("geo:0,0?q=-37.81,144.96(Mum's)"),
        )
        assertEquals(
            spot(-37.8136, 144.9631, label = "Side gate parking"),
            LinkParser.parse("geo:0,0?q=-37.8136%2C144.9631%28Side%20gate%20parking%29"),
        )
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("geo:0,0?q=-37.81,144.96"))
    }

    @Test
    fun coordinatesOutsideTheEarthAreRejected() {
        assertNull(LinkParser.parse("geo:91,144.96"))
        assertNull(LinkParser.parse("geo:-37.81,180.5"))
        assertNull(LinkParser.parse("geo:0,0?q=-95.1,144.96(Nowhere)"))
    }

    @Test
    fun brokenPercentEncodingIsKeptAsWritten() {
        assertEquals(LinkTarget.Query("100% Smith St"), LinkParser.parse("geo:0,0?q=100% Smith St"))
    }

    @Test
    fun blankInputGivesNothing() {
        assertNull(LinkParser.parse("   \n "))
    }

    @Test
    fun geoUriIgnoresAltitudeAndUncertainty() {
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("geo:-37.81,144.96,20;u=35"))
    }

    // Google Maps

    @Test
    fun googlePlaceLinkOpensTheViewWithThePlaceName() {
        assertEquals(
            spot(-37.8179789, 144.9690576, label = "Federation Square", zoom = 17.0),
            LinkParser.parse("https://www.google.com/maps/place/Federation+Square/@-37.8179789,144.9690576,17z"),
        )
    }

    @Test
    fun googlePlaceCoordinatesInTheDataWinOverTheMapView() {
        val link = "https://www.google.com.au/maps/place/Caf%C3%A9+Gami/@-37.8150118,144.9625401,17z/" +
            "data=!3m1!4b1!4m6!3m5!1s0x6ad642b4c2c0c3a1:0x4e2e1e0a8b7e5f1!8m2!3d-37.8150161!4d144.9651150!16s%2Fg%2F1tdk2y1z?entry=ttu"
        assertEquals(spot(-37.8150161, 144.965115, label = "Café Gami", zoom = 17.0), LinkParser.parse(link))
    }

    @Test
    fun googleQueryWithCoordinatesOpensThatSpot() {
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("https://maps.google.com/?q=-37.81,144.96"))
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("https://www.google.com.au/maps?q=-37.81%2C144.96"))
        assertEquals(spot(51.5, -0.12, zoom = 14.0), LinkParser.parse("https://maps.google.co.uk/maps?ll=51.5,-0.12&z=14"))
    }

    @Test
    fun googleQueryWithTextSearchesForIt() {
        assertEquals(
            LinkTarget.Query("Flinders Street Station"),
            LinkParser.parse("https://www.google.com/maps?q=Flinders+Street+Station"),
        )
        assertEquals(
            LinkTarget.Query("12 Smith St, Fitzroy VIC"),
            LinkParser.parse("https://maps.google.com.au/maps?q=12+Smith+St,+Fitzroy+VIC&hl=en"),
        )
        assertEquals(
            LinkTarget.Query("bunnings"),
            LinkParser.parse("https://www.google.com/maps/search/?api=1&query=bunnings"),
        )
    }

    @Test
    fun googleSearchPathSearchesForItsText() {
        assertEquals(
            LinkTarget.Query("servo near Fitzroy"),
            LinkParser.parse("https://www.google.com/maps/search/servo+near+Fitzroy/@-37.79,144.97,14z?entry=ttu"),
        )
        assertEquals(
            spot(-37.8136, 144.9631, zoom = 14.0),
            LinkParser.parse("https://www.google.com/maps/search/-37.8136,+144.9631/@-37.8136,144.9631,14z"),
        )
    }

    @Test
    fun googleDirectionsGoToTheDestination() {
        assertEquals(
            LinkTarget.Query("Queen Victoria Market"),
            LinkParser.parse("https://www.google.com/maps/dir/?api=1&origin=Home&destination=Queen%20Victoria%20Market"),
        )
        assertEquals(
            spot(-37.8076, 144.9568),
            LinkParser.parse("https://www.google.com/maps/dir/?api=1&destination=-37.8076,144.9568&travelmode=driving"),
        )
        assertEquals(
            LinkTarget.Query("Queen Victoria Market, Melbourne"),
            LinkParser.parse("https://www.google.com/maps/dir/Flinders+Street+Station/Queen+Victoria+Market,+Melbourne/@-37.81,144.96,15z"),
        )
    }

    @Test
    fun googleMapViewAloneOpensThatView() {
        assertEquals(spot(-37.8136, 144.9631, zoom = 15.0), LinkParser.parse("https://www.google.com/maps/@-37.8136,144.9631,15z"))
    }

    @Test
    fun googleDroppedPinLinkUsesTheCoordinatesInItsName() {
        assertEquals(
            spot(-37.8136111, 144.9630556, zoom = 17.0),
            LinkParser.parse(
                "https://www.google.com/maps/place/37%C2%B048'49.0%22S+144%C2%B057'47.0%22E/@-37.8136111,144.9604807,17z",
            ).roundedTo(7),
        )
    }

    @Test
    fun googleShortLinksNeedExpandingFirst() {
        assertEquals(
            LinkTarget.NeedsExpanding("https://maps.app.goo.gl/AbC123xyz"),
            LinkParser.parse("https://maps.app.goo.gl/AbC123xyz"),
        )
        assertEquals(
            LinkTarget.NeedsExpanding("https://goo.gl/maps/AbC123xyz"),
            LinkParser.parse("https://goo.gl/maps/AbC123xyz"),
        )
    }

    // OpenStreetMap

    @Test
    fun osmMapViewOpensThatView() {
        assertEquals(
            spot(-37.8136, 144.9631, zoom = 17.0),
            LinkParser.parse("https://www.openstreetmap.org/#map=17/-37.81360/144.96310"),
        )
        assertEquals(
            spot(-37.8136, 144.9631, zoom = 12.0),
            LinkParser.parse("https://www.openstreetmap.org/search?query=melbourne#map=12/-37.8136/144.9631&layers=N"),
        )
    }

    @Test
    fun osmMarkerWinsOverTheMapView() {
        assertEquals(
            spot(-37.8102, 144.9628, zoom = 17.0),
            LinkParser.parse("https://www.openstreetmap.org/?mlat=-37.8102&mlon=144.9628#map=17/-37.8136/144.9631"),
        )
        assertEquals(spot(-37.8102, 144.9628), LinkParser.parse("https://openstreetmap.org/?mlat=-37.8102&mlon=144.9628"))
    }

    @Test
    fun osmShortCodesAreDecodedOnThePhone() {
        // Expected values are where openstreetmap.org/go/<code> redirects.
        assertEquals(
            spot(51.510772705078125, 0.054931640625, zoom = 9.0),
            LinkParser.parse("https://osm.org/go/0EEQjE--"),
        )
        assertEquals(
            spot(-40.15397787094116, 139.94157314300537, zoom = 14.0),
            LinkParser.parse("https://osm.org/go/uB7UGpYs-?m="),
        )
        assertEquals(
            spot(-40.15397787094116, 139.94157314300537, zoom = 16.0),
            LinkParser.parse("https://www.openstreetmap.org/go/uB7UGpYs"),
        )
    }

    // Apple Maps

    @Test
    fun appleLinkWithCoordinatesOpensThatSpotWithItsName() {
        assertEquals(
            spot(-37.8179, 144.969, label = "Federation Square", zoom = 16.0),
            LinkParser.parse("https://maps.apple.com/?ll=-37.8179,144.969&q=Federation%20Square&z=16"),
        )
        assertEquals(
            spot(-37.8179, 144.969, label = "Federation Square"),
            LinkParser.parse("https://maps.apple.com/place?coordinate=-37.8179,144.969&name=Federation+Square"),
        )
    }

    @Test
    fun appleLinkWithOnlyTextSearchesForIt() {
        assertEquals(LinkTarget.Query("Bunnings Alexandria"), LinkParser.parse("https://maps.apple.com/?q=Bunnings+Alexandria"))
        assertEquals(
            LinkTarget.Query("12 Smith St, Fitzroy VIC 3065, Australia"),
            LinkParser.parse("https://maps.apple.com/?address=12%20Smith%20St,%20Fitzroy%20VIC%203065,%20Australia"),
        )
        assertEquals(LinkTarget.Query("Queen Victoria Market"), LinkParser.parse("https://maps.apple.com/?daddr=Queen+Victoria+Market"))
    }

    // Coordinates written as text

    @Test
    fun decimalCoordinatesOpenThatSpot() {
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("-37.8136, 144.9631"))
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("-37.81 144.96"))
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("37.8136° S, 144.9631° E"))
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("S37.8136 E144.9631"))
    }

    @Test
    fun degreesMinutesSecondsOpenThatSpot() {
        assertEquals(spot(-37.8136111, 144.9630556), LinkParser.parse("37°48'49\"S 144°57'47\"E").roundedTo(7))
        assertEquals(spot(-37.8136111, 144.9630556), LinkParser.parse("37° 48′ 49.0″ S, 144° 57′ 47.0″ E").roundedTo(7))
        assertEquals(spot(-37.8136111, 144.9630556), LinkParser.parse("144°57'47\"E 37°48'49\"S").roundedTo(7))
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("37°48.816'S 144°57.786'E").roundedTo(4))
    }

    @Test
    fun coordinatesWrittenTheWrongWayRoundAreSwapped() {
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("144.9631, -37.8136"))
    }

    @Test
    fun coordinatesInsideAMessageOpenThatSpot() {
        assertEquals(spot(-37.8136, 144.9631), LinkParser.parse("I'm parked at -37.8136, 144.9631 near the gate"))
    }

    @Test
    fun numbersThatAreNotCoordinatesAreSearchedAsText() {
        assertEquals(LinkTarget.Query("Dinner 7.30, 8.45 latest"), LinkParser.parse("Dinner 7.30, 8.45 latest"))
        assertEquals(LinkTarget.Query("3, 12 Smith St"), LinkParser.parse("3, 12 Smith St"))
        assertEquals(LinkTarget.Query("12 N 4 S"), LinkParser.parse("12 N 4 S"))
    }

    // Text shared from messages

    @Test
    fun aMapLinkInsideAMessageIsOpened() {
        assertEquals(
            LinkTarget.NeedsExpanding("https://maps.app.goo.gl/AbC123xyz"),
            LinkParser.parse("Here's the spot https://maps.app.goo.gl/AbC123xyz see you there!"),
        )
        assertEquals(
            spot(-37.8179789, 144.9690576, label = "Federation Square", zoom = 17.0),
            LinkParser.parse("Meet here: https://www.google.com/maps/place/Federation+Square/@-37.8179789,144.9690576,17z."),
        )
        assertEquals(spot(-37.81, 144.96), LinkParser.parse("Pin: geo:-37.81,144.96 (the side gate)"))
    }

    @Test
    fun theFirstMapLinkWinsOverOtherLinks() {
        assertEquals(
            LinkTarget.NeedsExpanding("https://maps.app.goo.gl/AbC123xyz"),
            LinkParser.parse("Menu at https://example.com/menu and the map https://maps.app.goo.gl/AbC123xyz"),
        )
    }

    @Test
    fun anAddressLineInsideAMessageIsSearched() {
        val message = """
            Party at mine Saturday!
            12 Smith St, Fitzroy VIC 3065
            Bring snacks
        """.trimIndent()
        assertEquals(LinkTarget.Query("12 Smith St, Fitzroy VIC 3065"), LinkParser.parse(message))
        assertEquals(
            LinkTarget.Query("Unit 3, 45 Brunswick Street Fitzroy"),
            LinkParser.parse("New place is\nUnit 3, 45 Brunswick Street Fitzroy\nSent from my iPhone"),
        )
    }

    @Test
    fun otherTextIsSearchedWithLinksAndSignaturesRemoved() {
        assertEquals(LinkTarget.Query("Bunnings Alexandria"), LinkParser.parse("  Bunnings   Alexandria \n"))
        assertEquals(
            LinkTarget.Query("Marlowe & Finch menu"),
            LinkParser.parse("Marlowe & Finch https://example.com/menu menu\n\nSent from my iPhone"),
        )
        assertEquals(LinkTarget.Query("Lune Croissanterie"), LinkParser.parse("Lune Croissanterie\n-- \nSam\n0400 000 000"))
        assertNull(LinkParser.parse("https://example.com/not-a-map"))
    }

    private fun LinkTarget?.roundedTo(places: Int): LinkTarget? {
        if (this !is LinkTarget.Coordinate) return this
        val f = Math.pow(10.0, places.toDouble())
        return copy(point = LatLng(Math.round(point.lat * f) / f, Math.round(point.lng * f) / f))
    }
}
