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
 * round strokes, no fill. Tint them with Material's `Icon(imageVector, tint = ...)`.
 * Add more here from the same file as screens need them.
 */
object CalmIcons {
    val Search = line("M4,10.5 a6.5,6.5 0 1,0 13,0 a6.5,6.5 0 1,0 -13,0", "M15.5,15.5 L20.5,20.5")
    val Mic = line("M9,6 a3,3 0 0 1 6,0 v5 a3,3 0 0 1 -6,0 z", "M5.5,11 a6.5,6.5 0 0 0 13,0 M12,17.5 V21")
    val Bookmark = line("M6.5,3.5 h11 v17 l-5.5,-3.8 -5.5,3.8 z")
    /** `#i-layers`: the third sheet is drawn at 55% (the mockup's `opacity=".55"`). */
    val Layers = line("M12,3 L21,8 L12,13 L3,8 Z", "M3,12.5 L12,17.5 L21,12.5", faded = listOf("M3,16.5 L12,21.5 L21,16.5"))
    val Locate = line("M3.5,10.8 L20.5,3.5 L13.2,20.5 L11.2,12.3 Z")

    private fun line(vararg paths: String, faded: List<String> = emptyList()): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            for ((d, alpha) in paths.map { it to 1f } + faded.map { it to 0.55f }) addPath(
                pathData = addPathNodes(d),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeAlpha = alpha,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
}
