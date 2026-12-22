package app.calm.maps.core.drivermode

/** What a line said during a drive with pace notes on is. */
enum class VoiceLine {
    /** A pace call. */
    PACE,
    /** A turn-by-turn prompt ("In 500 metres, turn left onto King Street"). */
    TURN,
    /** Anything else the drive says: a stop reached, the arrival. */
    OTHER,
}

/** What to do with a line: say it now (cutting off anything being said), after what's being said, or not at all. */
enum class VoiceAction { NOW, AFTER, DROP }

/**
 * One voice for a drive with pace notes on (ADR 0009 amendment 2026-12-19), so turn prompts and pace calls never talk
 * over each other:
 *
 * - **Pace calls replace the turn prompt at the turn.** A turn prompt is kept only as a heads-up, while the turn is
 *   at least [HEADS_UP_SECONDS] away (and [HEADS_UP_METRES]); nearer, the pace call ("square left") says it. Street
 *   names stay on the turn card.
 * - **A pace call is never late or cut off.** It cuts a turn heads-up short, but waits for another call or a stop
 *   or arrival line to finish.
 * - **Everything else waits its turn** behind whatever is being said.
 *
 * With pace notes off, the drive speaks as it always has.
 */
object VoiceMerge {
    const val HEADS_UP_SECONDS = 10.0
    const val HEADS_UP_METRES = 150.0

    /**
     * What to do with [line] while [speaking] is being said (null: nothing is). A turn prompt needs how far its turn
     * is ([turnDistanceMetres]) and the car's speed.
     */
    fun decide(line: VoiceLine, speaking: VoiceLine?, turnDistanceMetres: Double? = null, speedMps: Double = 0.0): VoiceAction =
        when (line) {
            VoiceLine.PACE -> if (speaking == null || speaking == VoiceLine.TURN) VoiceAction.NOW else VoiceAction.AFTER
            VoiceLine.TURN -> when {
                !isHeadsUp(turnDistanceMetres, speedMps) -> VoiceAction.DROP
                speaking == null -> VoiceAction.NOW
                else -> VoiceAction.AFTER
            }
            VoiceLine.OTHER -> if (speaking == null) VoiceAction.NOW else VoiceAction.AFTER
        }

    /** Whether a turn [distanceMetres] away is far enough off for its prompt to be a heads-up. */
    fun isHeadsUp(distanceMetres: Double?, speedMps: Double): Boolean {
        val distance = distanceMetres ?: return true
        val speed = if (speedMps.isNaN() || speedMps < 0) 0.0 else speedMps
        return distance >= maxOf(speed * HEADS_UP_SECONDS, HEADS_UP_METRES)
    }
}
