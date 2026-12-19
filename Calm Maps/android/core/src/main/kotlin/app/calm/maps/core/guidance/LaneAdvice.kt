package app.calm.maps.core.guidance

import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier

/**
 * Which lanes to light under the Turn card (ADR 0007 decision 6). Normally the route's own `valid` lanes. When a Then
 * turn is chained close behind, the valid lanes on the side of that next turn are preferred, so you come out of this
 * turn already placed for the next one: the outer half of them (at least one), the rest shown as not to use.
 *
 * A hook turn next counts as a left: it is made from the left lane. A next manoeuvre that goes straight or gives no
 * direction changes nothing. ROUGH RULE, TO SETTLE against real Melbourne lane data on drives: OSM's lanes for this
 * road say nothing about the next road, so "the side of the next turn" is the best that can be done from route data.
 */
object LaneAdvice {
    fun lanes(cards: GuidanceCards, hookTurns: HookTurnList = HookTurnList.NONE): List<Lane> {
        val lanes = cards.turn.maneuver.lanes
        val next = cards.then?.turns?.firstOrNull()?.maneuver ?: return lanes
        val valid = lanes.indices.filter { lanes[it].valid }
        if (valid.size < 2) return lanes
        val side = sideOf(next, hookTurns) ?: return lanes
        val keepCount = maxOf(1, valid.size / 2)
        val keep = (if (side == Side.LEFT) valid.take(keepCount) else valid.takeLast(keepCount)).toSet()
        return lanes.mapIndexed { i, lane -> if (lane.valid && i !in keep) lane.copy(valid = false) else lane }
    }

    private enum class Side { LEFT, RIGHT }

    private fun sideOf(m: Maneuver, hookTurns: HookTurnList): Side? {
        if (hookTurns.isHookTurn(m)) return Side.LEFT
        return when (m.modifier) {
            ManeuverModifier.LEFT, ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.SHARP_LEFT -> Side.LEFT
            ManeuverModifier.RIGHT, ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.SHARP_RIGHT, ManeuverModifier.UTURN -> Side.RIGHT
            ManeuverModifier.STRAIGHT, null -> null
        }
    }
}
