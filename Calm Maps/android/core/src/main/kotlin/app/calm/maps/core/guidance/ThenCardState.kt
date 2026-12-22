package app.calm.maps.core.guidance

import app.calm.maps.core.trip.Maneuver

/** One step of [ThenCardState]: the state to keep and the cards to draw. */
data class ThenCardStep(val state: ThenCardState, val cards: GuidanceCards)

/**
 * Makes the Then card sticky: once shown for a manoeuvre, it stays until that manoeuvre is passed,
 * so it doesn't flicker as speed changes (ADR 0007 decision 7). It can gain an "after that" line
 * if speed rises, but never loses a line it has shown.
 *
 * Immutable: each [update] returns the next state. Start from [START]; a new route (reroute) or
 * a new current manoeuvre lets go of what was kept.
 */
data class ThenCardState private constructor(
    private val heldFor: Maneuver?,
    private val heldIndex: Int,
    private val held: ThenCard?,
) {
    fun update(
        maneuvers: List<Maneuver>,
        currentIndex: Int,
        distanceToCurrentMetres: Double,
        speedMps: Double,
    ): ThenCardStep {
        val fresh = ThenCardRule.cards(maneuvers, currentIndex, distanceToCurrentMetres, speedMps)
        val sameManeuver = currentIndex == heldIndex && maneuvers[currentIndex] == heldFor
        val kept = if (sameManeuver) held else null
        val then = when {
            kept == null -> fresh.then
            fresh.then == null || fresh.then.turns.size <= kept.turns.size -> kept
            else -> fresh.then
        }
        return ThenCardStep(
            state = ThenCardState(maneuvers[currentIndex], currentIndex, then),
            cards = fresh.copy(then = then),
        )
    }

    companion object {
        val START = ThenCardState(heldFor = null, heldIndex = -1, held = null)
    }
}
