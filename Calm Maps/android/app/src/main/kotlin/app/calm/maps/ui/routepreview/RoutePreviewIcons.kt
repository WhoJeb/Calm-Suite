package app.calm.maps.ui.routepreview

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Line icons for mockup 05, copied from the `<symbol>`s in `Calm Maps/design/mockups.html` (circles written as two
 * arcs). Private to this screen because the shared `CalmIcons` doesn't have them yet; they belong there.
 */
internal object RoutePreviewIcons {
    val Back = line("M19 12H5M11 18l-6-6 6-6")
    val Swap = line("M8 20V5M4 9l4-4 4 4M16 4v15M12 15l4 4 4-4")
    val Pin = line("M12 21s-7-6.2-7-12a7 7 0 0 1 14 0c0 5.8-7 12-7 12z", circle(12f, 9f, 2.6f))
    val Car = line(
        "M4 16.5v-4.3L6.2 7h11.6l2.2 5.2v4.3z",
        "M4 12.2h16M7 16.5v2.3M17 16.5v2.3",
        circle(7.6f, 14.3f, 0.4f),
        circle(16.4f, 14.3f, 0.4f),
    )
    val Walk = line(circle(13f, 4.5f, 1.8f), "m9.5 21 2.3-6.2 2.7 2.7V21M8 11.5l2.8-3.3 3.6.9 1.6 3.1 2.5 1", "m10.8 8.2-.9 6.6")
    val Bike = line(circle(6f, 16.5f, 3.6f), circle(18f, 16.5f, 3.6f), "m6 16.5 3.8-7.5h5.4L18 16.5M9.8 9l2.6 7.5h-6M13.5 5.5h2.2")
    val Plus = line("M12 5v14M5 12h14")
    val Toll = line("M12 3.5v17M16 7.5h-5.2a2.8 2.8 0 0 0 0 5.6h2.4a2.8 2.8 0 0 1 0 5.6H7.5")
    val Motorway = line("M8 3.5 5 20.5M16 3.5l3 17M12 4.5v2.5M12 10.5v3M12 17v3")
    val RightTurn = line("M6 20v-7a4 4 0 0 1 4-4h9", "m15 5 4 4-4 4")
    val Check = line("m5 12.5 4.5 4.5L19 7.5")
    val Clock = line(circle(12f, 12f, 8.8f), "M12 7.2V12l3.2 2")
    val Close = line("M18 6 6 18M6 6l12 12")
    val Locate = line("M3.5 10.8 20.5 3.5l-7.3 17-2-8.2z")

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r},$cy a$r,$r 0 1,0 ${2 * r},0 a$r,$r 0 1,0 ${-2 * r},0"

    private fun line(vararg paths: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            for (d in paths) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}
