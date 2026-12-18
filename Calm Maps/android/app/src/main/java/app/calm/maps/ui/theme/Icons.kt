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
