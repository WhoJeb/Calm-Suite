package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ADR 0008 amendment 2026-12-20 (3): a camera chimes once, when its chip first appears. */
class CameraChimeTest {
    private val now = Instant.parse("2026-12-20T00:00:00Z")

    private fun chip(id: String, type: AlertType = AlertType.FIXED, metres: Double = 400.0, limit: Int? = 60) = AlertChip(
        alert = Alert(
            id = id,
            type = type,
            shape = AlertShape.Point(LatLng(-34.92, 138.60)),
            validity = Validity.ALWAYS,
            source = AlertSource.SA,
            licence = Licence.CC_BY_4_0,
            fetchedAt = now,
        ),
        distanceMetres = metres,
        limitKmh = limit,
        text = "${type.chipLabel} ${formatAlertDistance(metres)}",
    )

    /** Runs [chips] through the rule from the start and says which steps chimed. */
    private fun chimes(vararg chips: AlertChip?): List<Boolean> {
        var state = CameraChime.START
        return chips.map { c ->
            val step = state.update(c)
            state = step.state
            step.chime
        }
    }

    @Test
    fun aNewCameraChipChimes() {
        assertEquals(listOf(false, true), chimes(null, chip("a")))
    }

    @Test
    fun theSameChipGettingCloserDoesNotChimeAgain() {
        assertEquals(
            listOf(true, false, false, false),
            chimes(chip("a", metres = 950.0), chip("a", metres = 700.0), chip("a", metres = 300.0), chip("a", metres = 50.0)),
        )
    }

    @Test
    fun aCameraWhoseChipComesBackDoesNotChimeTwice() {
        // Gone for a moment (a reroute), then another camera in between, then the first again.
        assertEquals(listOf(true, false, false, true, false), chimes(chip("a"), null, chip("a"), chip("b"), chip("a")))
    }

    @Test
    fun eachNewCameraChimesOnce() {
        assertEquals(listOf(true, false, true, false), chimes(chip("a"), null, chip("b"), chip("b")))
    }

    @Test
    fun hazardsAndRbtMarkersStaySilent() {
        assertEquals(
            listOf(false, false, false),
            chimes(chip("rbt", AlertType.RBT_MARKER), chip("crash", AlertType.CRASH), chip("works", AlertType.ROADWORKS)),
        )
    }

    @Test
    fun everyKindOfCameraChimes() {
        val cameras = listOf(
            AlertType.FIXED, AlertType.RED_LIGHT, AlertType.RED_LIGHT_SPEED, AlertType.POINT_TO_POINT_ZONE,
            AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE, AlertType.PHONE_DETECTION_CAMERA,
        )
        for (type in cameras) assertTrue(CameraChime.START.update(chip("x", type)).chime, "$type")
        assertFalse(CameraChime.START.update(null).chime)
    }

    @Test
    fun theSpokenLineSaysTheLimitWhenKnown() {
        assertEquals("Camera ahead, 60", CameraChime.spokenLine(chip("a", limit = 60)))
        assertEquals("Camera ahead", CameraChime.spokenLine(chip("a", limit = null)))
        assertEquals("Red-light camera ahead", CameraChime.spokenLine(chip("r", AlertType.RED_LIGHT, limit = null)))
        assertEquals("Point-to-point zone ahead, 110", CameraChime.spokenLine(chip("p", AlertType.POINT_TO_POINT_ZONE, limit = 110)))
        assertEquals("Phone camera ahead", CameraChime.spokenLine(chip("m", AlertType.PHONE_DETECTION_CAMERA, limit = null)))
    }
}
