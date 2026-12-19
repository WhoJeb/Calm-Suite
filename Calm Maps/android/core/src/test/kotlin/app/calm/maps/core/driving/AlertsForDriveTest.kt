package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class AlertsForDriveTest {
    private val now = Instant.parse("2026-12-19T00:00:00Z")

    private fun alert(id: String, type: AlertType) = Alert(
        id = id,
        type = type,
        shape = AlertShape.Point(LatLng(-37.8, 144.96)),
        validity = Validity.ALWAYS,
        source = AlertSource.VIC,
        licence = Licence.CC_BY_4_0,
        fetchedAt = now,
    )

    private val all = listOf(
        alert("fixed", AlertType.FIXED),
        alert("red", AlertType.RED_LIGHT_SPEED),
        alert("p2p", AlertType.POINT_TO_POINT_ZONE),
        alert("site", AlertType.MOBILE_APPROVED_SITE),
        alert("sa", AlertType.MOBILE_SCHEDULED),
        alert("trailer", AlertType.TRAILER_SITE),
        alert("rbt", AlertType.RBT_MARKER),
    )

    @Test
    fun withMobileSiteAlertsOnEveryAlertCounts() {
        assertEquals(all.map { it.id }, alertsForDrive(all, mobileSiteAlerts = true).map { it.id })
    }

    @Test
    fun withMobileSiteAlertsOffOnlyTheMobileKindsAreDropped() {
        assertEquals(
            listOf("fixed", "red", "p2p", "rbt"),
            alertsForDrive(all, mobileSiteAlerts = false).map { it.id },
        )
    }
}
