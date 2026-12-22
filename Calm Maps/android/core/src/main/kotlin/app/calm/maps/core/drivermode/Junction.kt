package app.calm.maps.core.drivermode

/**
 * How a route's junction turn is called (ADR 0009 amendment 2026-12-19): by how far it turns, not by a radius, since
 * a junction has no radius worth the name. Bends between junctions are graded as on a course.
 */
enum class Junction(val word: String) {
    /** A fork, ramp or slight turn: under [EASY_DEGREES]. */
    KEEP("keep"),
    EASY("easy"),
    /** About a right angle. */
    SQUARE("square"),
    /** Sharper than a right angle. */
    ACUTE("acute"),
    /** Nearly doubling back. */
    HAIRPIN("hairpin"),
    ROUNDABOUT("roundabout"),
    UTURN("U-turn"),
    ;

    companion object {
        const val EASY_DEGREES = 40.0
        const val SQUARE_DEGREES = 75.0
        const val ACUTE_DEGREES = 115.0
        const val HAIRPIN_DEGREES = 150.0

        /** A turn of [degrees] (either way) at a junction. */
        fun byAngle(degrees: Double): Junction = when {
            degrees < EASY_DEGREES -> KEEP
            degrees < SQUARE_DEGREES -> EASY
            degrees < ACUTE_DEGREES -> SQUARE
            degrees < HAIRPIN_DEGREES -> ACUTE
            else -> HAIRPIN
        }
    }
}
