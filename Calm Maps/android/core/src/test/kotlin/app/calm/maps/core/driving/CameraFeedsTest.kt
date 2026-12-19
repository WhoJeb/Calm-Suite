package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CameraFeedsTest {

    private val fetchedAt = Instant.parse("2026-12-19T04:20:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    /** Each feed's saved sample (see the reader tests for where each came from). */
    private val samples = mapOf(
        "vic-fixed" to "vic-fixed-road-safety-cameras.json",
        "vic-mobile" to "vic-mobile-camera-locations-december-2026.xlsx",
        "nsw-fixed" to "nsw-fixed-speed-cameras.csv",
        "nsw-red-light-speed" to "nsw-red-light-speed-cameras.csv",
        "nsw-mobile" to "nsw-mobile-speed-camera-locations.csv",
        "qld-mobile" to "qld-active-mobile-speed-camera-sites.csv",
        "qld-trailer" to "qld-road-safety-camera-trailer-sites.csv",
        "act" to "act-traffic-speed-camera-locations.csv",
        "sa-mobile" to "sa-mobile-camera-location-codes.csv",
        "sa-fixed" to "sa-osm-cameras-overpass.json",
        "wa" to "wa-red-light-and-speed-camera-locations.html",
    )

    @Test
    fun everyFeedReadsItsSavedSample() {
        val feeds = AuState.entries.flatMap { CameraFeeds.forState(it).feeds }
        assertEquals(samples.keys, feeds.map { it.id }.toSet())
        for (feed in feeds) {
            val alerts = feed.read(sample(samples.getValue(feed.id)), fetchedAt)
            assertTrue(alerts.isNotEmpty(), feed.id)
            assertTrue(alerts.all { it.source.state == feed.state && it.licence == feed.licence && it.fetchedAt == fetchedAt }, feed.id)
        }
    }

    @Test
    fun everyFeedIsFetchedOverHttps() {
        for (state in AuState.entries) for (feed in CameraFeeds.forState(state).feeds) {
            val url = when (val r = feed.request) {
                is FeedRequest.Get -> r.url
                is FeedRequest.Post -> r.url
                is FeedRequest.LinkedFrom -> r.pageUrl
                is FeedRequest.Overpass -> {
                    assertTrue(r.endpoints.all { it.startsWith("https://") }, feed.id)
                    r.urls().first()
                }
            }
            assertTrue(url.startsWith("https://"), feed.id)
        }
    }

    @Test
    fun saHasTheMobileSitesAndFixedCamerasFromOpenStreetMap() {
        val sa = CameraFeeds.forState(AuState.SA)
        assertEquals(listOf("sa-mobile", "sa-fixed"), sa.feeds.map { it.id })
        val fixed = sa.feeds.single { it.id == "sa-fixed" }
        assertEquals(Licence.ODBL, fixed.licence)
        val request = fixed.request as FeedRequest.Overpass
        assertEquals(OsmCameraReader.query("AU-SA"), request.query)
        assertEquals(listOf(OsmCameraReader.OVERPASS_URL, OsmCameraReader.OVERPASS_FALLBACK_URL), request.endpoints)
        // Both sources are credited, OpenStreetMap as its licence asks.
        assertTrue("data.sa.gov.au" in sa.credit && "© OpenStreetMap contributors" in sa.credit && "ODbL" in sa.credit, sa.credit)
        // The note no longer says fixed cameras are missing; it says where they come from and their limits.
        assertTrue(sa.note.startsWith("Fixed cameras come from OpenStreetMap and may miss new or moved cameras."), sa.note)
        assertTrue("fixed cameras are behind" !in sa.note.lowercase(), sa.note)
        // Its sites aren't the mobile list's, so the usage files stay with sa-mobile.
        assertEquals("sa-mobile", sa.usage?.sitesFeed)
    }

    @Test
    fun anOverpassRequestIsAGetWithTheQueryAsData() {
        val request = FeedRequest.Overpass("[out:json];node(1);out;", listOf("https://a.example/api/interpreter", "https://b.example/api/interpreter"))
        assertEquals(
            listOf(
                "https://a.example/api/interpreter?data=%5Bout%3Ajson%5D%3Bnode%281%29%3Bout%3B",
                "https://b.example/api/interpreter?data=%5Bout%3Ajson%5D%3Bnode%281%29%3Bout%3B",
            ),
            request.urls(),
        )
    }

    @Test
    fun theActListComesFromTheCurrentEndpoint() {
        val act = CameraFeeds.forState(AuState.ACT).feeds.single()
        assertEquals(FeedRequest.Get("https://www.data.act.gov.au/resource/426s-vdu4.csv?\$limit=5000"), act.request)
    }

    @Test
    fun statesWithoutAReadableListSayWhy() {
        for (state in listOf(AuState.TAS, AuState.NT)) {
            val source = CameraFeeds.forState(state)
            assertTrue(source.feeds.isEmpty(), "$state")
            assertTrue(source.note.isNotBlank(), "$state")
        }
    }

    @Test
    fun personalUseListsAreMarkedSo() {
        assertEquals(Licence.PERSONAL_USE, CameraFeeds.forState(AuState.WA).feeds.single().licence)
        assertTrue(CameraFeeds.forState(AuState.WA).personalUseOnly)
        assertTrue(!CameraFeeds.forState(AuState.VIC).personalUseOnly)
    }

    @Test
    fun unmatchedSitesAreCounted() {
        val point = Alert("a", AlertType.FIXED, AlertShape.Point(LatLng(-37.8, 145.0)), Validity.ALWAYS, AlertSource.VIC, Licence.CC_BY_4_0, fetchedAt)
        val street = point.copy(id = "b", type = AlertType.MOBILE_APPROVED_SITE, shape = AlertShape.StreetInSuburb("Adam Street", listOf("Golden Square")))
        assertEquals(2, unmatchedSiteCount(listOf(point, street, street.copy(id = "c"))))
        assertEquals(0, unmatchedSiteCount(listOf(point)))
    }
}
