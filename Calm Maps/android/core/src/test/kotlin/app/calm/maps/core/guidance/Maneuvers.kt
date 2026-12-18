package app.calm.maps.core.guidance

import app.calm.maps.core.trip.LatLng
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType

/** Test helpers: build a run of manoeuvres where each step names the distance to the next one. */
internal data class Step(
    val type: ManeuverType,
    val modifier: ManeuverModifier? = null,
    val street: String? = null,
    val toNext: Double = 0.0,
    val at: LatLng = LatLng(-37.8, 144.9),
    val stopName: String? = null,
    val exit: Int? = null,
)

internal fun depart(street: String, toNext: Double) = Step(ManeuverType.DEPART, null, street, toNext)
internal fun right(street: String?, toNext: Double, at: LatLng = LatLng(-37.8, 144.9)) =
    Step(ManeuverType.TURN, ManeuverModifier.RIGHT, street, toNext, at)
internal fun left(street: String?, toNext: Double) = Step(ManeuverType.TURN, ManeuverModifier.LEFT, street, toNext)
internal fun newName(street: String, toNext: Double) = Step(ManeuverType.NEW_NAME, ManeuverModifier.STRAIGHT, street, toNext)
internal fun arrive(stopName: String? = null) = Step(ManeuverType.ARRIVE, stopName = stopName)

internal fun maneuvers(vararg steps: Step): List<Maneuver> {
    var along = 0.0
    return steps.map { s ->
        Maneuver(s.type, s.modifier, s.street, s.toNext, along, s.at, exitNumber = s.exit, stopName = s.stopName)
            .also { along += s.toNext }
    }
}
