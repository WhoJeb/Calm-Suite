package app.calm.maps.core.speech

import app.calm.maps.core.guidance.VoiceCues

/** How much the voice says: everything, only what matters, or nothing (ADR 0010 decision 10). One setting for drives and Driver mode. */
enum class VoiceLevel(val label: String, val note: String) {
    ALL("All", "Voice: everything"),
    IMPORTANT("Important", "Voice: important only"),
    OFF("Off", "Voice off");

    /** The mute button's next level: All → Important → Off → All. */
    fun next(): VoiceLevel = entries[(ordinal + 1) % entries.size]

    companion object {
        val DEFAULT = ALL

        fun fromStored(name: String?): VoiceLevel = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** What a spoken line is, for [VoiceLevels]. */
enum class SpokenKind {
    /** The first instruction as a drive starts. */
    START,
    /** A turn prompt well before the turn (1 km, 500 m, or 200 m when a closer cue is still to come). */
    TURN_HEADS_UP,
    /** A turn prompt close to the turn: the one that matters. */
    TURN_CLOSE,
    /** "You've reached Servo. Next, Mum's." */
    STOP_REACHED,
    /** "You've arrived." */
    ARRIVAL,
    /** The spoken camera line ("Camera ahead, 60"). */
    CAMERA,
    /** A pace call, on the road or on a course. */
    PACE_CALL,
    /** Driver mode's own lines: "Recording. Drive the course slowly.", "Lap closed." */
    DRIVER_STATUS,
}

/** Which lines each [VoiceLevel] says. */
object VoiceLevels {
    /** A turn prompt this close to the turn (after the speech lead) is [SpokenKind.TURN_CLOSE]: the last cue on fast roads. */
    const val CLOSE_METRES = 200.0

    /** Room for GPS jitter between the cue firing and the line being sorted. */
    const val CLOSE_SLACK_METRES = 25.0

    fun speaks(level: VoiceLevel, kind: SpokenKind): Boolean = when (level) {
        VoiceLevel.ALL -> true
        VoiceLevel.IMPORTANT -> kind != SpokenKind.TURN_HEADS_UP
        VoiceLevel.OFF -> false
    }

    /** The camera chime is important; only Off silences it. */
    fun chimes(level: VoiceLevel): Boolean = level != VoiceLevel.OFF

    /**
     * Whether a turn prompt said [distanceMetres] from its turn at [speedMps] is close or a heads-up. [VoiceCues] fires
     * each cue [VoiceCues.SPEECH_LEAD_SECONDS] of travel early, so that lead is taken off first. One distance, so it
     * can't disagree with the drive's fast-road or town cues: town's 200 m and 50 m are both close, a fast road's 200 m
     * is, and every road's last cue is. Unknown distances count as close.
     */
    fun turnKind(distanceMetres: Double, speedMps: Double): SpokenKind {
        if (distanceMetres.isNaN()) return SpokenKind.TURN_CLOSE
        val speed = if (speedMps.isNaN() || speedMps < 0.0) 0.0 else speedMps
        val effective = distanceMetres - speed * VoiceCues.SPEECH_LEAD_SECONDS
        return if (effective <= CLOSE_METRES + CLOSE_SLACK_METRES) SpokenKind.TURN_CLOSE else SpokenKind.TURN_HEADS_UP
    }
}
