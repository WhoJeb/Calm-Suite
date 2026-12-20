package app.calm.maps.core.driving

/**
 * When a camera alert chimes (ADR 0008 amendment 2026-12-20 (3)): once, when a camera's chip first appears. A chip that
 * only updates as the car gets closer doesn't chime again, and neither does a camera whose chip comes back later in the
 * same drive (after a reroute, or another chip in between). Hazards and RBT markers stay silent.
 *
 * One value per drive; step it with every chip the drive shows ([update]).
 *
 * @property heard the ids of the cameras that have chimed this drive.
 */
data class CameraChime(val heard: Set<String> = emptySet()) {
    /** What one chip did: the state to keep, and whether to chime now. */
    data class Step(val state: CameraChime, val chime: Boolean)

    /** The rule applied to the chip shown now ([chip] null when none shows). */
    fun update(chip: AlertChip?): Step {
        val alert = chip?.alert ?: return Step(this, chime = false)
        if (alert.type !in CAMERA_TYPES || alert.id in heard) return Step(this, chime = false)
        return Step(CameraChime(heard + alert.id), chime = true)
    }

    companion object {
        /** A drive starts with nothing heard. */
        val START = CameraChime()

        /** Every kind of camera; the other alert types never chime. */
        val CAMERA_TYPES: Set<AlertType> = setOf(
            AlertType.FIXED,
            AlertType.RED_LIGHT,
            AlertType.RED_LIGHT_SPEED,
            AlertType.POINT_TO_POINT_ZONE,
            AlertType.MOBILE_APPROVED_SITE,
            AlertType.MOBILE_SCHEDULED,
            AlertType.TRAILER_SITE,
            AlertType.PHONE_DETECTION_CAMERA,
        )

        /** The optional spoken line after the chime: "Camera ahead, 60", or "Camera ahead" with no limit known. */
        fun spokenLine(chip: AlertChip): String {
            val what = when (chip.alert.type) {
                AlertType.POINT_TO_POINT_ZONE -> "Point-to-point zone"
                else -> chip.alert.type.chipLabel
            }
            return "$what ahead" + (chip.limitKmh?.let { ", $it" } ?: "")
        }
    }
}
