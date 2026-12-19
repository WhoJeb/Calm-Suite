package app.calm.maps.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Line icons copied from the `<symbol>`s in `Calm Maps/design/mockups.html`: 24-unit grid, 2-unit
 * round strokes, no fill. Tint them with Material's `Icon(imageVector, tint = ...)`. Circles and rounded rects are
 * written as paths. Add more here from the same file as screens need them.
 */
object CalmIcons {
    val Search = line("M4,10.5 a6.5,6.5 0 1,0 13,0 a6.5,6.5 0 1,0 -13,0", "M15.5,15.5 L20.5,20.5")
    val Mic = line("M9,6 a3,3 0 0 1 6,0 v5 a3,3 0 0 1 -6,0 z", "M5.5,11 a6.5,6.5 0 0 0 13,0 M12,17.5 V21")
    val Bookmark = line("M6.5,3.5 h11 v17 l-5.5,-3.8 -5.5,3.8 z")
    /** `#i-layers`: the third sheet is drawn at 55% (the mockup's `opacity=".55"`). */
    val Layers = line("M12,3 L21,8 L12,13 L3,8 Z", "M3,12.5 L12,17.5 L21,12.5", faded = listOf("M3,16.5 L12,21.5 L21,16.5"))
    val Locate = line("M3.5,10.8 L20.5,3.5 L13.2,20.5 L11.2,12.3 Z")

    // Navigation within the app.
    val Back = line("M19 12H5M11 18l-6-6 6-6")
    val Close = line("M18 6 6 18M6 6l12 12")
    val Chevron = line("M9,5.5 L15.5,12 L9,18.5")
    val ChevronDown = line("m5.5 9 6.5 6.5L18.5 9")
    val Dots = line(circle(12f, 5.5f, 0.9f), circle(12f, 12f, 0.9f), circle(12f, 18.5f, 0.9f))
    val Plus = line("M12 5v14M5 12h14")
    val Check = line("M5,12.5 L9.5,17 L19,7.5")
    val Map = line("M3.5 6.5 9 4l6 2.5L20.5 4v13.5L15 20l-6-2.5L3.5 20z", "M9 4v13.5M15 6.5V20")
    /** `#i-fillq`: the ↖ arrow that copies a result into the search box. */
    val FillQuery = line("M17.5 17.5 7 7M7 15V7h8")

    // Actions on a place.
    val Directions = line("M12 2.5 21.5 12 12 21.5 2.5 12z", "M8.8 14.5v-2.2a1.6 1.6 0 0 1 1.6-1.6h5M13.3 8.5l2.2 2.2-2.2 2.2")
    val Share = line("M12 3.5v11M7.5 8 12 3.5 16.5 8M5 13.5v5a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-5")
    val Phone = line(
        "M5.5 3.8h3.3l1.7 4.4-2.2 1.4a10.5 10.5 0 0 0 6.1 6.1l1.4-2.2 4.4 1.7v3.3a1.8 1.8 0 0 1-1.9 1.8A15.6 15.6 0 0 1 3.7 5.7a1.8 1.8 0 0 1 1.8-1.9z",
    )
    val Globe = line(
        circle(12f, 12f, 8.8f),
        "M3.2 12h17.6M12 3.2c2.6 2.6 3.7 5.6 3.7 8.8s-1.1 6.2-3.7 8.8c-2.6-2.6-3.7-5.6-3.7-8.8s1.1-6.2 3.7-8.8z",
    )
    val Copy = line(roundRect(8.5f, 8.5f, 11.5f, 11.5f, 2.4f), "M15.5 8.5V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7.5a2 2 0 0 0 2 2h2.5")
    val Move = line("M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3")
    val Edit = line("M4.5 19.5h4l10.2-10.2a2.4 2.4 0 0 0-4-4L4.5 15.5z")
    val Note = line("M5,4.5 h14 v11 l-4.5,4.5 H5 Z", "M14.5,20 v-4.5 H19 M8.5,9 h7 M8.5,12.5 h4")

    // Place details.
    val Clock = line(circle(12f, 12f, 8.8f), "M12 7.2V12l3.2 2")
    val Access = line(circle(12f, 4.5f, 1.6f), "M6 8.5h12M12 8.5v5.5l-3 6.5M12 14l3 6.5")

    // Places, lists and categories.
    val Pin = line("M12 21s-7-6.2-7-12a7 7 0 0 1 14 0c0 5.8-7 12-7 12z", circle(12f, 9f, 2.6f))
    val Home = line("M4 10.8 12 4l8 6.8V20h-5.2v-5.8H9.2V20H4z")
    val Brief = line(
        "M5.9,7.5 h12.2 a2.4,2.4 0 0 1 2.4,2.4 v7.7 a2.4,2.4 0 0 1 -2.4,2.4 h-12.2 a2.4,2.4 0 0 1 -2.4,-2.4 v-7.7 a2.4,2.4 0 0 1 2.4,-2.4 Z",
        "M9,7.5 V5.6 c0,-0.6 0.5,-1.1 1.1,-1.1 h3.8 c0.6,0 1.1,0.5 1.1,1.1 v1.9 M3.5,12.8 h17",
    )
    val Heart = line("M12,20 C12,20 4.5,15.4 4.5,9.8 A4.2,4.2 0 0 1 12,7.3 a4.2,4.2 0 0 1 7.5,2.5 C19.5,15.4 12,20 12,20 Z")
    val Star = line("m12 3.5 2.6 5.5 6 .7-4.5 4.1 1.2 6L12 16.8l-5.3 3 1.2-6-4.5-4.1 6-.7z")
    val Flag = line("M5.5,21 V3.8 M5.5,4.5 h11.5 l-2.4,4 l2.4,4 H5.5")
    val Cup = line("M4.5 9h11.5v5.2a5 5 0 0 1-5 5h-1.5a5 5 0 0 1-5-5z", "M16 10.5h1.7a2.3 2.3 0 0 1 0 4.6H16M8 3.5v2.2M12 3.5v2.2")
    val Fuel = line(
        "M4.5 20.5V5.5a1.5 1.5 0 0 1 1.5-1.5h6.5a1.5 1.5 0 0 1 1.5 1.5v15M3 20.5h12.5M4.5 10.5H14M14 8.5l3.6 2.9v6.3a1.4 1.4 0 0 0 2.8 0V9.5l-3-3",
    )
    val Basket = line("M3.5 9.5h17l-2 10.5h-13z", "m8.5 9.5 3.5-5.5 3.5 5.5M9.5 13.5v3M14.5 13.5v3")

    // Home's corners.
    val Sun = line(circle(12f, 12f, 4f), "M12,2.5 v2 M12,19.5 v2 M2.5,12 h2 M19.5,12 h2 M5.3,5.3 l1.4,1.4 M17.3,17.3 l1.4,1.4 M5.3,18.7 l1.4,-1.4 M17.3,6.7 l1.4,-1.4")
    val User = line(circle(12f, 8.3f, 3.8f), "M4.8,20.5 a7.2,7.2 0 0 1 14.4,0")

    /** An SVG `<circle>` as a path. */
    internal fun circle(cx: Float, cy: Float, r: Float): String =
        "M${cx - r},$cy a$r,$r 0 1,0 ${2 * r},0 a$r,$r 0 1,0 ${-2 * r},0 Z"

    /** An SVG `<rect rx>` as a path. */
    internal fun roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) =
        "M${x + r},$y h${w - 2 * r} a$r,$r 0 0 1 $r,$r v${h - 2 * r} a$r,$r 0 0 1 ${-r},$r h${-(w - 2 * r)} " +
            "a$r,$r 0 0 1 ${-r},${-r} v${-(h - 2 * r)} a$r,$r 0 0 1 $r,${-r} z"

    /** Round 2-unit strokes (or [width]); [faded] paths at 55%. */
    internal fun line(vararg paths: String, faded: List<String> = emptyList(), width: Float = 2f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            for ((d, alpha) in paths.map { it to 1f } + faded.map { it to 0.55f }) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeAlpha = alpha,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    /** A filled shape (the mockups' one filled icon is `#i-play`). */
    internal fun filled(d: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
            .build()
}
