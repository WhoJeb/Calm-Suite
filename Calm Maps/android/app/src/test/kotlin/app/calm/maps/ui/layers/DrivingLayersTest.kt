package app.calm.maps.ui.layers

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.driving.rbtMarker
import app.calm.maps.core.geo.LatLng
import app.calm.maps.ui.map.MapLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class DrivingLayersTest {
    private val fetchedAt = Instant.parse("2026-12-19T04:20:00Z")
    private val melbourne = ZoneId.of("Australia/Melbourne")

    private fun alert(id: String, type: AlertType, limit: Int? = null) = Alert(
        id, type, AlertShape.Point(LatLng(-37.79, 144.98)), Validity.ALWAYS, AlertSource.VIC, Licence.CC_BY_4_0, fetchedAt,
        label = "Alexandra Parade, at the intersection of Alexandra Parade and Smith Street, Fitzroy North", limitKmh = limit,
    )

    @Test
    fun eachKindGoesToItsLayer() {
        val byLayer = alertsByLayer(
            listOf(
                alert("a", AlertType.FIXED), alert("b", AlertType.RED_LIGHT_SPEED), alert("c", AlertType.POINT_TO_POINT_ZONE),
                alert("d", AlertType.MOBILE_APPROVED_SITE), alert("e", AlertType.TRAILER_SITE), alert("f", AlertType.ROADWORKS),
            ),
        )
        assertEquals(listOf("a", "b", "c"), byLayer.getValue(MapLayer.SPEED_CAMERAS).map { it.id })
        assertEquals(listOf("d", "e"), byLayer.getValue(MapLayer.MOBILE_CAMERA_HOTSPOTS).map { it.id })
        assertEquals(listOf("f"), byLayer.getValue(MapLayer.ROAD_HAZARDS).map { it.id })
        assertEquals(emptyList<Alert>(), byLayer.getValue(MapLayer.RBT_MARKERS))
        assertNull(byLayer[MapLayer.RAIN_RADAR])
    }

    @Test
    fun aCameraCardGivesTypeLimitSourceAndDate() {
        val text = alertCardText(alert("vic-fixed:A00", AlertType.RED_LIGHT_SPEED), fetchedAt, melbourne)
        assertEquals("Red-light and speed camera", text.title)
        assertEquals("Limit not in the list; check the signs", text.limit)
        assertEquals("VIC · Cameras Save Lives, State of Victoria (data.vic.gov.au), CC BY 4.0", text.source)
        assertEquals("List updated 19 Dec 2026", text.updated)
        assertEquals("Limit 60 km/h", alertCardText(alert("x", AlertType.FIXED, limit = 60), fetchedAt, melbourne).limit)
    }

    @Test
    fun anOpenStreetMapCameraCardCreditsOpenStreetMap() {
        val sa = alert("sa-fixed:n8660760269", AlertType.RED_LIGHT_SPEED, limit = 50)
            .copy(source = AlertSource.SA, licence = Licence.ODBL, label = "Safety camera 147")
        val text = alertCardText(sa, fetchedAt, ZoneId.of("Australia/Adelaide"))
        assertEquals("SA · © OpenStreetMap contributors, ODbL", text.source)
        assertEquals("Safety camera 147", text.place)
        assertEquals("Limit 50 km/h", text.limit)
    }

    @Test
    fun anRbtCardSaysWhenItWasMarkedAndWhenItFades() {
        val seen = Instant.parse("2026-12-19T09:00:00Z") // 8 pm in Melbourne
        val text = alertCardText(rbtMarker("rbt-1", LatLng(-37.8, 145.0), seen), seen + Duration.ofMinutes(85), melbourne)
        assertEquals("RBT you marked", text.title)
        assertEquals("Marked 1 h 25 min ago", text.place)
        assertEquals("Fades out by 12:00 am", text.limit)
        assertEquals("Yours, kept on this phone only", text.source)
    }

    @Test
    fun theHotspotLayerSaysHowManySitesAreShownAndHowManyWait() {
        assertEquals("1,204 mobile sites shown · 884 need a city download", hotspotCountLine(shown = 1_204, needDownload = 884))
        assertEquals("1 mobile site shown · 1 needs a city download", hotspotCountLine(shown = 1, needDownload = 1))
        assertEquals("0 mobile sites shown · 2,088 need a city download", hotspotCountLine(shown = 0, needDownload = 2_088))
        assertEquals("312 mobile sites shown", hotspotCountLine(shown = 312, needDownload = 0))
        assertNull(hotspotCountLine(shown = 0, needDownload = 0))
    }

    @Test
    fun theDrivingDataScreenSaysWhatIsOffTheMap() {
        assertEquals("412 mobile sites need a city download to show", unmatchedLine(needDownload = 412, notFound = 0))
        assertEquals("1 mobile site needs a city download to show", unmatchedLine(needDownload = 1, notFound = 0))
        assertEquals(
            "2,088 mobile sites need a city download to show · 37 aren't on the downloaded map",
            unmatchedLine(needDownload = 2_088, notFound = 37),
        )
        assertEquals("1 mobile site isn't on the downloaded map", unmatchedLine(needDownload = 0, notFound = 1))
        assertNull(unmatchedLine(needDownload = 0, notFound = 0))
    }

    @Test
    fun withUsageDataTheHotspotLayerCountsUsedSitesAndApprovedOnesApart() {
        val year = app.calm.maps.core.driving.HotspotWindow.MONTHS_12
        assertEquals(
            "312 mobile sites used in the last 12 months · 88 need a city download",
            hotspotCountLine(shown = 312, needDownload = 88, usedShown = 312, window = year),
        )
        assertEquals(
            "312 mobile sites used in the last 12 months · 1,204 approved, shown zoomed in",
            hotspotCountLine(shown = 1_516, needDownload = 0, usedShown = 312, zoomedInOnly = 1_204, window = year),
        )
        assertEquals(
            "1 mobile site used in the last month",
            hotspotCountLine(shown = 1, needDownload = 0, usedShown = 1, window = app.calm.maps.core.driving.HotspotWindow.MONTHS_1),
        )
        // Only approved lists (Victoria): they show when zoomed in.
        assertEquals("1,204 mobile sites shown when zoomed in", hotspotCountLine(shown = 1_204, needDownload = 0, zoomedInOnly = 1_204))
    }

    @Test
    fun drivingDataSaysHowFreshUsageIsAndWhyTheWindowEndsThere() {
        val year = app.calm.maps.core.driving.HotspotWindow.MONTHS_12
        assertEquals("Hotspots: cameras used in the last 12 months", hotspotWindowTitle(year))
        assertEquals("Hotspots: cameras used in the last 5 days", hotspotWindowTitle(app.calm.maps.core.driving.HotspotWindow.DAYS_5))
        assertEquals(
            "1,173 SA sites used in the last 12 months · data up to 30 Nov 2026",
            hotspotUsageLine("SA", sitesUsed = 1_173, window = year, latestDay = java.time.LocalDate.parse("2026-11-30")),
        )
        assertEquals(
            "Where cameras were used downloads on Wi-Fi; until then SA's approved sites show when zoomed in",
            hotspotUsageLine("SA", sitesUsed = 0, window = year, latestDay = null),
        )
        assertEquals(
            "Counted back from 30 Nov, the newest data, not from today: fines are published weeks after each month ends.",
            hotspotWindowNote(java.time.LocalDate.parse("2026-11-30")),
        )
        assertEquals("Approved sites only; shown when zoomed in", APPROVED_ONLY_LINE)
    }
}
