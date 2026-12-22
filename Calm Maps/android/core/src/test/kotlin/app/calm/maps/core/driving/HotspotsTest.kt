package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** Mobile camera hotspots shaded by where cameras were actually used, within the user's time window. */
class HotspotsTest {
    private val now = Instant.parse("2026-12-19T00:00:00Z")
    private fun day(s: String) = LocalDate.parse(s)

    @Test
    fun windowsCountBackFromTheLastDayIncludingIt() {
        val last = day("2026-11-30")
        assertEquals(day("2026-11-26"), HotspotWindow.DAYS_5.firstDay(last))
        assertEquals(day("2026-11-17"), HotspotWindow.WEEKS_2.firstDay(last))
        assertEquals(day("2026-10-31"), HotspotWindow.MONTHS_1.firstDay(last))
        assertEquals(day("2025-12-01"), HotspotWindow.MONTHS_12.firstDay(last))
        // 30 Nov less 18 months is 30 May; the window starts the day after.
        assertEquals(day("2025-05-31"), HotspotWindow.MONTHS_18.firstDay(last))
        assertEquals(day("2024-12-01"), HotspotWindow.MONTHS_24.firstDay(last))
        assertEquals(HotspotWindow.MONTHS_12, HotspotWindow.DEFAULT)
    }

    @Test
    fun aSiteCountsTheDistinctDaysAnyOfItsCodesWereUsedInTheWindow() {
        val usage = MobileCameraUsage.of(
            mapOf(
                // Osmond Tce has a code each way; both used on 29 Nov count as one day.
                "10" to listOf(day("2026-11-29"), day("2026-11-30"), day("2026-01-02")),
                "11" to listOf(day("2026-11-29"), day("2026-11-27")),
                "20" to listOf(day("2025-11-30")),
            ),
        )
        val sites = mapOf("sa-mobile:OSMOND TCE|NORWOOD" to listOf("10", "11"), "sa-mobile:ADAM ST|HINDMARSH" to listOf("20"), "sa-mobile:NEVER|USED" to listOf("30"))

        val fiveDays = usedDaysBySite(usage, sites, HotspotWindow.DAYS_5)
        assertEquals(mapOf("sa-mobile:OSMOND TCE|NORWOOD" to 3), fiveDays)

        val year = usedDaysBySite(usage, sites, HotspotWindow.MONTHS_12)
        assertEquals(mapOf("sa-mobile:OSMOND TCE|NORWOOD" to 4), year)

        // 30 Nov 2025 is one day before the 12-month window, inside 18 months.
        assertEquals(1, usedDaysBySite(usage, sites, HotspotWindow.MONTHS_18)["sa-mobile:ADAM ST|HINDMARSH"])
        assertEquals(emptyMap(), usedDaysBySite(MobileCameraUsage.NONE, sites, HotspotWindow.MONTHS_12))
    }

    @Test
    fun saSitesKnowTheirLocationCodes() {
        val csv = "Location Code,Street,Suburb\n1,ADAM ST,HINDMARSH\n2,ADAM ST,HINDMARSH\n3,ADAMS RD,TROTT PARK\n4,,NOWHERE\n"
        assertEquals(
            mapOf("sa-mobile:ADAM ST|HINDMARSH" to listOf("1", "2"), "sa-mobile:ADAMS RD|TROTT PARK" to listOf("3")),
            SaCameraReader.codesBySite(csv.toByteArray()),
        )
    }

    private fun site(id: String, source: AlertSource, type: AlertType = AlertType.MOBILE_APPROVED_SITE) = Alert(
        id = id, type = type, shape = AlertShape.RoadSection(listOf(LatLng(-34.9, 138.6), LatLng(-34.91, 138.6))),
        validity = Validity.ALWAYS, source = source, licence = Licence.CC_BY, fetchedAt = now,
    )

    private val alerts = listOf(
        site("sa-mobile:OSMOND TCE|NORWOOD#1", AlertSource.SA),
        site("sa-mobile:OSMOND TCE|NORWOOD#2", AlertSource.SA),
        site("sa-mobile:ADAM ST|HINDMARSH#1", AlertSource.SA),
        site("sa-fixed", AlertSource.SA, AlertType.FIXED),
        site("vic-mobile:Adam Street|Golden Square#1", AlertSource.VIC),
    )
    private val used = mapOf(AlertSource.SA to mapOf("sa-mobile:OSMOND TCE|NORWOOD" to 12))

    @Test
    fun onlySitesUsedInTheWindowStayAndCarryTheirDaysStatesWithoutUsageAreUntouched() {
        val shown = withCameraUsage(alerts, used, HotspotWindow.MONTHS_12, showAllApproved = false)
        assertEquals(
            listOf("sa-mobile:OSMOND TCE|NORWOOD#1", "sa-mobile:OSMOND TCE|NORWOOD#2", "sa-fixed", "vic-mobile:Adam Street|Golden Square#1"),
            shown.map { it.id },
        )
        // 12 days in 12 months is the strongest shading.
        val strong = HotspotUse(12, HotspotShade.STRONG)
        assertEquals(listOf(strong, strong, null, null), shown.map { it.hotspot })
    }

    @Test
    fun showAllApprovedKeepsUnusedSitesAtZeroDaysAndTheyNeverAlert() {
        val shown = withCameraUsage(alerts, used, HotspotWindow.MONTHS_12, showAllApproved = true)
        assertEquals(HotspotUse(0, HotspotShade.UNUSED), shown.first { it.id == "sa-mobile:ADAM ST|HINDMARSH#1" }.hotspot)
        assertEquals(
            listOf("sa-mobile:OSMOND TCE|NORWOOD#1", "sa-mobile:OSMOND TCE|NORWOOD#2", "sa-fixed", "vic-mobile:Adam Street|Golden Square#1"),
            alertsForDrive(shown, mobileSiteAlerts = true).map { it.id },
        )
    }

    @Test
    fun shadeComesFromDaysUsedInThreeSteps() {
        // Over 12 months: 1-4 days light, 5-11 medium, 12 or more (about monthly) strong.
        val w = HotspotWindow.MONTHS_12
        assertEquals(HotspotShade.APPROVED_ONLY, hotspotShade(null, w))
        assertEquals(HotspotShade.UNUSED, hotspotShade(0, w))
        assertEquals(HotspotShade.LIGHT, hotspotShade(1, w))
        assertEquals(HotspotShade.LIGHT, hotspotShade(4, w))
        assertEquals(HotspotShade.MEDIUM, hotspotShade(5, w))
        assertEquals(HotspotShade.MEDIUM, hotspotShade(11, w))
        assertEquals(HotspotShade.STRONG, hotspotShade(12, w))
        assertEquals(HotspotShade.STRONG, hotspotShade(47, w))
        // Over 5 days: 1, 2, 3.
        assertEquals(HotspotShade.LIGHT, hotspotShade(1, HotspotWindow.DAYS_5))
        assertEquals(HotspotShade.MEDIUM, hotspotShade(2, HotspotWindow.DAYS_5))
        assertEquals(HotspotShade.STRONG, hotspotShade(3, HotspotWindow.DAYS_5))
    }

    @Test
    fun shortWindowsStillHaveThreeSteps() {
        for (w in HotspotWindow.entries) {
            assert(1 < w.mediumFrom && w.mediumFrom < w.strongFrom) { "$w: ${w.mediumFrom}, ${w.strongFrom}" }
        }
    }

    @Test
    fun onlySaSaysWhereCamerasWereUsedAndItsCodesBelongToItsMobileList() {
        val withUsage = app.calm.maps.core.geo.AuState.entries.filter { CameraFeeds.forState(it).usage != null }
        assertEquals(listOf(app.calm.maps.core.geo.AuState.SA), withUsage)
        val sa = CameraFeeds.forState(app.calm.maps.core.geo.AuState.SA)
        assertEquals(listOf("sa-mobile"), sa.feeds.map { it.id }.filter { it == sa.usage!!.sitesFeed })
    }
}
