package app.calm.maps.core.guidance

import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType

/** What the navigation screen shows for the current manoeuvre: the Turn card and, sometimes, a Then card. */
data class GuidanceCards(val turn: TurnCard, val then: ThenCard?)

/** The next manoeuvre and how far away it is (GLOSSARY "Turn card"). */
data class TurnCard(val maneuver: Maneuver, val distanceMetres: Double)

/**
 * The turns that follow close behind the Turn card's (GLOSSARY "Then card"): one or two.
 * The first is the Then line; the second, if any, is the "after that" line.
 */
data class ThenCard(val turns: List<ThenTurn>)

/** A chained turn and its gap: the distance from the manoeuvre before it in the chain. */
data class ThenTurn(val maneuver: Maneuver, val gapMetres: Double)

/**
 * Decides which turns the Then card lists (ADR 0007 decision 7). Stateless: for the "stays until
 * passed" behaviour, drive it through [ThenCardState].
 */
object ThenCardRule {
    /** A following turn this close is always chained (governs in town). Tune on real drives. */
    const val MIN_GAP_METRES = 150.0

    /** ...or this many seconds ahead at the current speed (takes over above about 54 km/h). */
    const val LOOKAHEAD_SECONDS = 10.0

    /** The Then line plus at most one "after that" line. */
    const val MAX_THEN_TURNS = 2

    /** How close a following turn must be to chain: max(150 m, 10 s at [speedMps]). Bad speeds count as 0. */
    fun thresholdMetres(speedMps: Double): Double {
        val speed = if (speedMps.isNaN() || speedMps < 0.0) 0.0 else speedMps
        return maxOf(MIN_GAP_METRES, LOOKAHEAD_SECONDS * speed)
    }

    fun cards(
        maneuvers: List<Maneuver>,
        currentIndex: Int,
        distanceToCurrentMetres: Double,
        speedMps: Double,
    ): GuidanceCards {
        if (currentIndex !in maneuvers.indices) {
            throw IndexOutOfBoundsException("No manoeuvre $currentIndex in a route of ${maneuvers.size}")
        }
        val chain = chain(maneuvers, currentIndex, thresholdMetres(speedMps))
        return GuidanceCards(
            turn = TurnCard(maneuvers[currentIndex], distanceToCurrentMetres),
            then = if (chain.isEmpty()) null else ThenCard(chain),
        )
    }

    private fun chain(maneuvers: List<Maneuver>, from: Int, threshold: Double): List<ThenTurn> {
        val turns = mutableListOf<ThenTurn>()
        var at = from
        while (turns.size < MAX_THEN_TURNS && maneuvers[at].type != ManeuverType.ARRIVE) {
            val (next, gap) = nextTurn(maneuvers, at) ?: break
            if (gap > threshold) break
            turns += ThenTurn(maneuvers[next], gap)
            at = next
        }
        return turns
    }

    /** The next manoeuvre after [from] that is a real turn, and the distance to it (non-turns add up). */
    private fun nextTurn(maneuvers: List<Maneuver>, from: Int): Pair<Int, Double>? {
        var gap = 0.0
        for (i in from + 1..maneuvers.lastIndex) {
            gap += maneuvers[i - 1].distanceToNextMetres
            if (maneuvers[i].isTurn()) return i to gap
        }
        return null
    }

    private fun Maneuver.isTurn(): Boolean = when (type) {
        ManeuverType.NEW_NAME -> false
        ManeuverType.CONTINUE -> modifier != null && modifier != ManeuverModifier.STRAIGHT
        else -> true
    }
}
