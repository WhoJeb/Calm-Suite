package app.calm.maps.core.guidance

/** One step of [VoiceCues]: the cues to keep, and whether to speak the current manoeuvre now. */
data class VoiceCueStep(val cues: VoiceCues, val speak: Boolean)

/**
 * When the voice speaks (ADR 0007 decision 8; ADR 0004 keeps this apart from the turn card so Driver mode can replace
 * it). What it says comes from [GuidanceText.spokenLine].
 *
 * Each manoeuvre is spoken as the car comes within each cue distance of it: 1 km, 500 m and 200 m on fast roads,
 * 200 m and 50 m in town. A manoeuvre that comes up already inside a cue distance is spoken once, straight away. The
 * cue fires a little early at speed, so the words are out by the time the distance is reached.
 *
 * Immutable: start from [START] and keep the [VoiceCueStep.cues] each [update] returns.
 */
data class VoiceCues private constructor(
    private val maneuverIndex: Int,
    /** The smallest cue distance already spoken for [maneuverIndex]; infinity when none has been. */
    private val spokenDownTo: Double,
) {
    fun update(maneuverIndex: Int, distanceMetres: Double, speedMps: Double, limitKmh: Int?): VoiceCueStep {
        val down = if (maneuverIndex == this.maneuverIndex) spokenDownTo else Double.POSITIVE_INFINITY
        val speed = if (speedMps.isNaN() || speedMps < 0.0) 0.0 else speedMps
        val effective = distanceMetres - speed * SPEECH_LEAD_SECONDS
        val cues = if (isFast(speed, limitKmh)) FAST_ROAD_CUES_METRES else TOWN_CUES_METRES
        // The cue distances reached and not yet spoken; the smallest is the one that counts.
        val reached = cues.filter { effective <= it && it < down }
        if (reached.isEmpty()) return VoiceCueStep(VoiceCues(maneuverIndex, down), speak = false)
        return VoiceCueStep(VoiceCues(maneuverIndex, reached.min()), speak = true)
    }

    companion object {
        val START = VoiceCues(maneuverIndex = -1, spokenDownTo = Double.POSITIVE_INFINITY)

        /** Cue distances on fast roads. Tune on real drives. */
        val FAST_ROAD_CUES_METRES = listOf(1_000.0, 500.0, 200.0)

        /** Cue distances in town. Tune on real drives. */
        val TOWN_CUES_METRES = listOf(200.0, 50.0)

        /** A road is fast at this limit or more... */
        const val FAST_LIMIT_KMH = 80

        /** ...or when the car is going at least this fast (70 km/h), whatever the limit. */
        const val FAST_SPEED_MPS = 70.0 / 3.6

        /** About how long a cue takes to say: it starts this many seconds of travel before its distance. */
        const val SPEECH_LEAD_SECONDS = 1.5

        /**
         * About where the current manoeuvre's next prompt will be said: the largest cue distance the car hasn't reached
         * yet, plus the speech lead at [speedMps]. Null once every cue is behind. Used to make that line ahead of time
         * (ADR 0010 decision 3); a guess, so a miss only means the line is made when it's due.
         */
        fun nextCueDistance(distanceMetres: Double, speedMps: Double, limitKmh: Int?): Double? {
            val speed = if (speedMps.isNaN() || speedMps < 0.0) 0.0 else speedMps
            val lead = speed * SPEECH_LEAD_SECONDS
            val cues = if (isFast(speed, limitKmh)) FAST_ROAD_CUES_METRES else TOWN_CUES_METRES
            val next = cues.filter { it < distanceMetres - lead }.maxOrNull() ?: return null
            return next + lead
        }

        fun isFast(speedMps: Double, limitKmh: Int?): Boolean =
            (limitKmh != null && limitKmh >= FAST_LIMIT_KMH) || speedMps >= FAST_SPEED_MPS
    }
}
