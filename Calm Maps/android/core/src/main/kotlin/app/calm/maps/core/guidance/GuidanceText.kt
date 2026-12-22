package app.calm.maps.core.guidance

import app.calm.maps.core.trip.Lane
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverModifier.LEFT
import app.calm.maps.core.trip.ManeuverModifier.RIGHT
import app.calm.maps.core.trip.ManeuverModifier.SHARP_LEFT
import app.calm.maps.core.trip.ManeuverModifier.SHARP_RIGHT
import app.calm.maps.core.trip.ManeuverModifier.SLIGHT_LEFT
import app.calm.maps.core.trip.ManeuverModifier.SLIGHT_RIGHT
import app.calm.maps.core.trip.ManeuverModifier.STRAIGHT
import app.calm.maps.core.trip.ManeuverModifier.UTURN
import app.calm.maps.core.trip.ManeuverType

/**
 * The one formatter for manoeuvre wording (ADR 0007 decisions 6 and 8): the Turn card, the turn
 * list and the voice all use these words, so they never disagree. Built from route data, not from
 * the router's own instruction strings.
 */
class GuidanceText(private val hookTurns: HookTurnList = HookTurnList.NONE) {

    /** Words for a card or the turn list, with the street as the map names it: "Turn right onto King St". */
    fun cardText(maneuver: Maneuver): String =
        if (hookTurns.isHookTurn(maneuver)) HOOK_TURN_CARD else instruction(maneuver) { it }

    /**
     * One spoken line for the Turn card and its Then card:
     * "In 300 metres, turn right onto King Street, then immediately turn left onto Church Street."
     */
    fun spokenLine(cards: GuidanceCards): String = buildString {
        append("In ").append(Speech.distance(cards.turn.distanceMetres)).append(", ")
        append(spoken(cards.turn.maneuver))
        cards.then?.turns?.forEach { then ->
            append(", then ")
            if (then.gapMetres <= IMMEDIATE_GAP_METRES) {
                append("immediately ")
            } else {
                append("in ").append(Speech.distance(then.gapMetres)).append(", ")
            }
            append(spoken(then.maneuver))
        }
        append('.')
    }

    /** The lanes to light under the Turn card, placed for a chained Then turn ([LaneAdvice]). */
    fun lanes(cards: GuidanceCards): List<Lane> = LaneAdvice.lanes(cards, hookTurns)

    private fun spoken(maneuver: Maneuver): String {
        if (hookTurns.isHookTurn(maneuver)) {
            val onto = maneuver.streetName?.let { " onto " + Speech.street(it) } ?: ""
            return "hook turn right$onto: keep left, and turn right when the lights change"
        }
        return instruction(maneuver, Speech::street).replaceFirstChar { it.lowercaseChar() }
    }

    private fun instruction(m: Maneuver, street: (String) -> String): String {
        if (m.type == ManeuverType.ARRIVE) return "Arrive at ${m.stopName ?: "your destination"}"
        val onto = m.streetName?.let { (if (m.type == ManeuverType.DEPART) " on " else " onto ") + street(it) } ?: ""
        return action(m) + onto
    }

    private fun action(m: Maneuver): String = when (m.type) {
        ManeuverType.DEPART -> "Start"
        ManeuverType.ARRIVE -> "Arrive"
        ManeuverType.TURN -> turn(m.modifier)
        ManeuverType.CONTINUE -> if (m.modifier == null || m.modifier == STRAIGHT) "Continue" else turn(m.modifier)
        ManeuverType.NEW_NAME -> "Continue"
        ManeuverType.MERGE -> "Merge" + side(m.modifier).let { if (it == null) "" else " $it" }
        ManeuverType.ON_RAMP -> "Take the ramp"
        ManeuverType.OFF_RAMP -> m.exitNumber?.let { "Take exit $it" } ?: "Take the exit"
        ManeuverType.FORK -> "Keep " + (side(m.modifier) ?: "straight")
        ManeuverType.END_OF_ROAD -> "At the end of the road, " + turn(m.modifier).replaceFirstChar { it.lowercaseChar() }
        ManeuverType.ROUNDABOUT -> m.exitNumber?.let { "At the roundabout, take the ${ordinal(it)} exit" } ?: "Enter the roundabout"
        ManeuverType.EXIT_ROUNDABOUT -> "Exit the roundabout"
        ManeuverType.FERRY -> "Take the ferry"
    }

    private fun turn(modifier: ManeuverModifier?): String = when (modifier) {
        null -> "Turn"
        UTURN -> "Make a U-turn"
        STRAIGHT -> "Go straight"
        SLIGHT_LEFT, SLIGHT_RIGHT -> "Bear ${side(modifier)}"
        SHARP_LEFT, SHARP_RIGHT -> "Turn sharp ${side(modifier)}"
        LEFT, RIGHT -> "Turn ${side(modifier)}"
    }

    private fun side(modifier: ManeuverModifier?): String? = when (modifier) {
        LEFT, SLIGHT_LEFT, SHARP_LEFT -> "left"
        RIGHT, SLIGHT_RIGHT, SHARP_RIGHT -> "right"
        else -> null
    }

    private fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    companion object {
        const val HOOK_TURN_CARD = "Hook turn: keep left, turn right when the lights change"

        /** A Then turn this close is said as "then immediately"; further off, "then in 120 metres". Tune on real drives. */
        const val IMMEDIATE_GAP_METRES = 50.0
    }
}
