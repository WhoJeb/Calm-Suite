package app.calm.maps.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * More line icons from the `<symbol>`s in `Calm Maps/design/mockups.html`, drawn the same way as
 * [app.calm.maps.ui.theme.CalmIcons] (24-unit grid, 2-unit round strokes, no fill), for Home, Layers and Saved
 * lists. Circles and rounded rects are written as paths. TODO(merge): move these into `CalmIcons`; they live here
 * only because this change may not edit the shared theme.
 */
internal object MoreIcons {
    val Sun = line(circle(12f, 12f, 4f), "M12,2.5 v2 M12,19.5 v2 M2.5,12 h2 M19.5,12 h2 M5.3,5.3 l1.4,1.4 M17.3,17.3 l1.4,1.4 M5.3,18.7 l1.4,-1.4 M17.3,6.7 l1.4,-1.4")
    val User = line(circle(12f, 8.3f, 3.8f), "M4.8,20.5 a7.2,7.2 0 0 1 14.4,0")
    val Home = line("M4,10.8 L12,4 L20,10.8 V20 h-5.2 v-5.8 H9.2 V20 H4 Z")
    val Brief = line(
        "M5.9,7.5 h12.2 a2.4,2.4 0 0 1 2.4,2.4 v7.7 a2.4,2.4 0 0 1 -2.4,2.4 h-12.2 a2.4,2.4 0 0 1 -2.4,-2.4 v-7.7 a2.4,2.4 0 0 1 2.4,-2.4 Z",
        "M9,7.5 V5.6 c0,-0.6 0.5,-1.1 1.1,-1.1 h3.8 c0.6,0 1.1,0.5 1.1,1.1 v1.9 M3.5,12.8 h17",
    )
    val Cup = line(
        "M4.5,9 h11.5 v5.2 a5,5 0 0 1 -5,5 h-1.5 a5,5 0 0 1 -5,-5 Z",
        "M16,10.5 h1.7 a2.3,2.3 0 0 1 0,4.6 H16 M8,3.5 v2.2 M12,3.5 v2.2",
    )
    val Fuel = line(
        "M4.5,20.5 V5.5 a1.5,1.5 0 0 1 1.5,-1.5 h6.5 a1.5,1.5 0 0 1 1.5,1.5 v15 M3,20.5 h12.5 M4.5,10.5 H14 " +
            "M14,8.5 l3.6,2.9 v6.3 a1.4,1.4 0 0 0 2.8,0 V9.5 l-3,-3",
    )
    val Close = line("M18,6 L6,18 M6,6 L18,18")
    /** `#i-check` at the mockup's `stroke-width:3` (the base map thumbnail's tick). */
    val CheckBold = line("M5,12.5 L9.5,17 L19,7.5", width = 3f)
    val Rain = line(
        "M7,15.5 a4,4 0 0 1 0.4,-8 a5.6,5.6 0 0 1 10.7,1.6 a3.3,3.3 0 0 1 -0.6,6.4 Z",
        "M8.5,18.5 l-1,2.3 M12.5,18.5 l-1,2.3 M16.5,18.5 l-1,2.3",
    )
    val Cloud = line("M7,17.5 a4,4 0 0 1 0.4,-8 a5.6,5.6 0 0 1 10.7,1.6 a3.3,3.3 0 0 1 -0.6,6.4 Z")
    val Pin = line("M12,21 C12,21 5,14.8 5,9 a7,7 0 0 1 14,0 C19,14.8 12,21 12,21 Z", circle(12f, 9f, 2.6f))
    val Camera = line("M4,8.2 h3.2 L8.8,5.5 h6.4 l1.6,2.7 H20 v11 H4 Z", circle(12f, 13.2f, 3.3f))
    val Hotspot = line("M5,20 L9,4 M19,20 L15,4", "M12,9.5 c1.6,1.4 2.4,2.7 2.4,4 a2.4,2.4 0 0 1 -4.8,0 c0,-1.3 0.8,-2.6 2.4,-4 Z")
    val Hazard = line("M12,4 L21.5,20 h-19 Z", "M12,10 v4.5 M12,17.3 v0.2")
    val Flag = line("M5.5,21 V3.8 M5.5,4.5 h11.5 l-2.4,4 l2.4,4 H5.5")
    /** `#i-play`: the one filled icon. */
    val Play = filled("M8,5.5 v13 l10.5,-6.5 Z")
    val Heart = line("M12,20 C12,20 4.5,15.4 4.5,9.8 A4.2,4.2 0 0 1 12,7.3 a4.2,4.2 0 0 1 7.5,2.5 C19.5,15.4 12,20 12,20 Z")
    val Star = line("M12,3.5 l2.6,5.5 l6,0.7 l-4.5,4.1 l1.2,6 L12,16.8 l-5.3,3 l1.2,-6 l-4.5,-4.1 l6,-0.7 Z")
    val Plus = line("M12,5 v14 M5,12 h14")
    val Chevron = line("M9,5.5 L15.5,12 L9,18.5")
    val ChevronDown = line("M5.5,9 L12,15.5 L18.5,9")
    val Dots = line(circle(12f, 5.5f, 0.9f), circle(12f, 12f, 0.9f), circle(12f, 18.5f, 0.9f))
    val Note = line("M5,4.5 h14 v11 l-4.5,4.5 H5 Z", "M14.5,20 v-4.5 H19 M8.5,9 h7 M8.5,12.5 h4")

    private fun circle(cx: Float, cy: Float, r: Float): String =
        "M${cx - r},$cy a$r,$r 0 1,0 ${2 * r},0 a$r,$r 0 1,0 ${-2 * r},0 Z"

    private fun line(vararg paths: String, width: Float = 2f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            for (d in paths) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    private fun filled(d: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
            .build()
}
