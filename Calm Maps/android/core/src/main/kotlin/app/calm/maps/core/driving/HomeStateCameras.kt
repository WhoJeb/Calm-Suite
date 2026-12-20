package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState

/**
 * When the home state's cameras turn on by themselves (ADR 0008 amendment 2026-12-20 (4)): once for each new home
 * state, while the user has never switched a state by hand. Nothing here ever turns a state off.
 */
object HomeStateCameras {
    /**
     * What to do for the home state now. [turnOn] is the state to switch on, if any; [applied] is the home state to
     * remember as dealt with, so it isn't turned on again after the user turns it off.
     */
    data class Step(val turnOn: AuState?, val applied: AuState?)

    /** Before home states, a fresh install had only Victoria's cameras on. Only used to read older installs. */
    private val OLD_DEFAULT: Set<AuState> = setOf(AuState.VIC)

    /**
     * @param home the home state, or null when it isn't known.
     * @param enabled the states on now.
     * @param byHand whether the user has ever switched a state on or off in Driving data.
     * @param lastApplied the last home state dealt with.
     */
    fun step(home: AuState?, enabled: Set<AuState>, byHand: Boolean, lastApplied: AuState?): Step {
        if (home == null || home == lastApplied) return Step(null, lastApplied)
        val readable = CameraFeeds.forState(home).feeds.isNotEmpty()
        val turnOn = home.takeIf { !byHand && readable && it !in enabled }
        return Step(turnOn, home)
    }

    /**
     * Whether an install from before this rule had its states switched by hand, read from what it saved: [saved] is
     * the states on (null if never saved), [fromDownloads] those a city download turned on. Anything on beyond the old
     * default and the downloads' states, or the old default switched off, was the user's doing.
     */
    fun setByHandBefore(saved: Set<AuState>?, fromDownloads: Set<AuState>): Boolean {
        if (saved == null) return false
        return saved - fromDownloads != OLD_DEFAULT
    }
}
