package app.calm.maps.core.links

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals

class ShareLinkTest {
    private val flindersSt = LatLng(-37.8182711, 144.9670618)

    @Test
    fun shareUrlOpensOpenStreetMapWithAMarker() {
        assertEquals(
            "https://www.openstreetmap.org/?mlat=-37.818271&mlon=144.967062#map=17/-37.818271/144.967062",
            ShareLink.build(flindersSt).url,
        )
    }

    @Test
    fun geoUriCarriesTheLabel() {
        assertEquals("geo:-37.818271,144.967062", ShareLink.build(flindersSt).geoUri)
        assertEquals(
            "geo:-37.818271,144.967062?q=-37.818271,144.967062(Mum%27s%20%28side%20gate%29)",
            ShareLink.build(flindersSt, "Mum's (side gate)").geoUri,
        )
    }

    @Test
    fun shareTextIsTheLabelThenTheLink() {
        assertEquals(
            "Mum's\nhttps://www.openstreetmap.org/?mlat=-37.818271&mlon=144.967062#map=17/-37.818271/144.967062",
            ShareLink.build(flindersSt, "Mum's").text,
        )
        assertEquals(ShareLink.build(flindersSt).url, ShareLink.build(flindersSt, "  ").text)
    }

    @Test
    fun coordinatesAreWrittenToSixDecimalsWithoutANegativeZero() {
        assertEquals(
            "https://www.openstreetmap.org/?mlat=0.000000&mlon=-0.100000#map=17/0.000000/-0.100000",
            ShareLink.build(LatLng(-0.0000001, -0.1)).url,
        )
    }

    @Test
    fun sharedLinksOpenBackInCalmMaps() {
        val point = LatLng(-37.818271, 144.967062)
        assertEquals(LinkTarget.Coordinate(point, zoom = 17.0), LinkParser.parse(ShareLink.build(point).url))
        assertEquals(
            LinkTarget.Coordinate(point, label = "Mum's (side gate)"),
            LinkParser.parse(ShareLink.build(point, "Mum's (side gate)").geoUri),
        )
    }

    @Test
    fun sharedTextKeepsItsLabelWhenOpenedBack() {
        val point = LatLng(-37.818271, 144.967062)
        assertEquals(
            LinkTarget.Coordinate(point, label = "Mum's", zoom = 17.0),
            LinkParser.parse(ShareLink.build(point, "Mum's").text),
        )
        assertEquals(
            LinkTarget.Coordinate(point, label = "Near 14 Church St", zoom = 17.0),
            LinkParser.parse("  Near 14 Church St \n\n" + ShareLink.build(point).url + "\n"),
        )
    }

    @Test
    fun onlyALoneFirstLineAboveAnOsmLinkIsTakenAsTheLabel() {
        val point = LatLng(-37.818271, 144.967062)
        val url = ShareLink.build(point).url
        // A chatty message around the link is not a label.
        assertEquals(LinkTarget.Coordinate(point, zoom = 17.0), LinkParser.parse("Meet here\n$url\nsee you at 7"))
        assertEquals(LinkTarget.Coordinate(point, zoom = 17.0), LinkParser.parse("Meet here $url"))
        // Another map's link keeps its own name.
        assertEquals(
            LinkTarget.Coordinate(LatLng(-37.8179789, 144.9690576), label = "Federation Square", zoom = 17.0),
            LinkParser.parse("Fed Square\nhttps://www.google.com/maps/place/Federation+Square/@-37.8179789,144.9690576,17z"),
        )
    }
}
