package app.calm.maps.ui.navigation

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType

/**
 * Line icons for mockup 06, from the `<symbol>`s in `Calm Maps/design/mockups.html`. The turn arrows come in the
 * stroke widths the mockup uses (2.8 on the turn card and Then tile, 2.6 on lanes). Private to this screen because
 * the shared `CalmIcons` doesn't have them yet.
 *
 * The mockup has only right, left and straight arrows (and a flag). Bear, sharp, U-turn and roundabout arrows are
 * drawn here in the same style; they aren't from the mockup.
 */
internal object NavigationIcons {
    private val TURN_RIGHT = arrayOf("M7.5 21v-8a4.5 4.5 0 0 1 4.5-4.5h8", "m16 4.5 4 4-4 4")
    private val TURN_LEFT = arrayOf("M16.5 21v-8A4.5 4.5 0 0 0 12 8.5H4", "m8 4.5-4 4 4 4")
    private val UP = arrayOf("M12 21V4M6.5 9.5 12 4l5.5 5.5")
    private val BEAR_RIGHT = arrayOf("M9 21v-6.5a4 4 0 0 1 1.2-2.8L17.5 4.5", "M12 4.5h5.5V10")
    private val BEAR_LEFT = arrayOf("M15 21v-6.5a4 4 0 0 0-1.2-2.8L6.5 4.5", "M12 4.5H6.5V10")
    private val SHARP_RIGHT = arrayOf("M7.5 21V8a4.5 4.5 0 0 1 8.2-2.5L19 11", "M19 5.5V11h-5.5")
    private val SHARP_LEFT = arrayOf("M16.5 21V8a4.5 4.5 0 0 0-8.2-2.5L5 11", "M5 5.5V11h5.5")
    private val U_TURN = arrayOf("M16 21V9.5a4.5 4.5 0 0 0-9 0V17", "m3 13 4 4 4-4")
    private val ROUNDABOUT = arrayOf("M12 21v-5.5", "M8.6 13.4a4.8 4.8 0 1 1 6.8 0", "m12.2 4.4 3.2 1-1 3.2")
    private val FLAG = arrayOf("M5.5 21V3.8M5.5 4.5h11.5l-2.4 4 2.4 4H5.5")

    val Close = line(2f, "M18 6 6 18M6 6l12 12")
    val Volume = line(2f, "M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16 9a4.2 4.2 0 0 1 0 6M18.8 6.2a8.2 8.2 0 0 1 0 11.6")
    /** Not in the mockup: the speaker with one wave, for the Important voice level (ADR 0010 decision 10). */
    val VolumeLow = line(2f, "M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16 9a4.2 4.2 0 0 1 0 6")

    /** Not in the mockup: the speaker with a cross, for muted voice. */
    val Muted = line(2f, "M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16.5 9.5l5 5M21.5 9.5l-5 5")
    val Search = line(2f, circle(10.5f, 10.5f, 6.5f), "M15.5 15.5 20.5 20.5")
    val Route = line(2f, circle(6f, 19f, 2.2f), circle(18f, 5f, 2.2f), "M8.2 19h7.3a3.5 3.5 0 0 0 0-7h-7a3.5 3.5 0 0 1 0-7h7.3")
    val Camera = line(2f, "M4 8.2h3.2L8.8 5.5h6.4l1.6 2.7H20v11H4z", circle(12f, 13.2f, 3.3f))
    val Hazard = line(2f, "M12 4 21.5 20h-19z", "M12 10v4.5M12 17.3v.2")

    /** Not in the mockup: the along-the-route chips' toilet (two figures) and food (knife and fork), in the same line style. */
    val Toilets = line(2f, circle(7f, 5f, 1.8f), circle(17f, 5f, 1.8f), "M5 9h4l.8 6H8.6v5.5h-3.2V15H4.2z", "M15.4 9h3.2l2 7h-2V20.5h-3.2V16h-2z")
    val Food = line(2f, "M7 3.5v17M4.5 3.5v5a2.5 2.5 0 0 0 5 0v-5", "M17 20.5V3.5c-2 1-3 3.5-3 6.5v3h3")

    private val cache = HashMap<Pair<String, Float>, ImageVector>()

    /** The arrow for a manoeuvre, at [stroke] width in the 24-unit grid. */
    fun arrow(maneuver: Maneuver, stroke: Float): ImageVector = arrow(arrowKind(maneuver.type, maneuver.modifier), stroke)

    /** The arrow for one lane direction. */
    fun lane(direction: ManeuverModifier?, stroke: Float): ImageVector = arrow(arrowKind(ManeuverType.TURN, direction), stroke)

    private fun arrow(kind: String, stroke: Float): ImageVector = synchronized(cache) {
        cache.getOrPut(kind to stroke) {
            val paths = when (kind) {
                "right" -> TURN_RIGHT
                "left" -> TURN_LEFT
                "bear-right" -> BEAR_RIGHT
                "bear-left" -> BEAR_LEFT
                "sharp-right" -> SHARP_RIGHT
                "sharp-left" -> SHARP_LEFT
                "u-turn" -> U_TURN
                "roundabout" -> ROUNDABOUT
                "flag" -> FLAG
                else -> UP
            }
            line(stroke, *paths)
        }
    }

    private fun arrowKind(type: ManeuverType, modifier: ManeuverModifier?): String = when (type) {
        ManeuverType.ARRIVE -> "flag"
        ManeuverType.ROUNDABOUT, ManeuverType.EXIT_ROUNDABOUT -> "roundabout"
        ManeuverType.DEPART, ManeuverType.NEW_NAME, ManeuverType.FERRY -> "up"
        else -> when (modifier) {
            ManeuverModifier.RIGHT -> "right"
            ManeuverModifier.LEFT -> "left"
            ManeuverModifier.SLIGHT_RIGHT -> "bear-right"
            ManeuverModifier.SLIGHT_LEFT -> "bear-left"
            ManeuverModifier.SHARP_RIGHT -> "sharp-right"
            ManeuverModifier.SHARP_LEFT -> "sharp-left"
            ManeuverModifier.UTURN -> "u-turn"
            ManeuverModifier.STRAIGHT, null -> "up"
        }
    }

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r},$cy a$r,$r 0 1,0 ${2 * r},0 a$r,$r 0 1,0 ${-2 * r},0"

    private fun line(stroke: Float, vararg paths: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            for (d in paths) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}
