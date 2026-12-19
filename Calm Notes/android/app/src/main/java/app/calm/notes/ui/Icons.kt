package app.calm.notes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Line icons drawn on a 24-unit grid (no icon font), as in Calm Calendar; the paths follow the mockup's SVGs. */
enum class Ic { SEARCH, TUNE, PLUS, BACK, STAR, MORE, HOME, PAGE, DATABASE, TODAY, CALENDAR, FILTER, TRASH, GEAR }

@Composable
fun Icon(icon: Ic, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp, filled: Boolean = false) {
    Canvas(modifier.size(size)) { drawIcon(icon, tint, filled) }
}

private class Pen(val scope: DrawScope, val tint: Color, width: Float = 1.9f) {
    val u = scope.size.width / 24f
    val stroke = Stroke(width = width * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = scope.drawLine(tint, o(x1, y1), o(x2, y2), stroke.width, cap = StrokeCap.Round)
    fun poly(vararg p: Float, close: Boolean = false, fill: Boolean = false) {
        val path = Path().apply {
            moveTo(p[0] * u, p[1] * u)
            var i = 2
            while (i < p.size) { lineTo(p[i] * u, p[i + 1] * u); i += 2 }
            if (close) close()
        }
        scope.drawPath(path, tint, style = if (fill) Fill else stroke)
    }
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 2f, fill: Boolean = false) =
        scope.drawRoundRect(tint, o(x, y), Size(w * u, h * u), CornerRadius(r * u), style = if (fill) Fill else stroke)
    fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) = scope.drawCircle(tint, r * u, o(cx, cy), style = if (fill) Fill else stroke)
}

private fun DrawScope.drawIcon(icon: Ic, tint: Color, filled: Boolean) {
    val p = Pen(this, tint)
    when (icon) {
        Ic.SEARCH -> { p.circle(10.5f, 10.5f, 6.5f); p.line(15.5f, 15.5f, 21f, 21f) }
        // The mockup's sliders: three rules with a knob gap each.
        Ic.TUNE -> {
            p.line(4f, 6f, 13f, 6f); p.line(17f, 6f, 20f, 6f); p.line(4f, 12f, 7f, 12f); p.line(11f, 12f, 20f, 12f)
            p.line(4f, 18f, 15f, 18f); p.line(19f, 18f, 20f, 18f); p.line(15f, 4f, 15f, 8f); p.line(9f, 10f, 9f, 14f); p.line(17f, 16f, 17f, 20f)
        }
        Ic.PLUS -> { p.line(12f, 5f, 12f, 19f); p.line(5f, 12f, 19f, 12f) }
        Ic.BACK -> p.poly(15f, 5f, 8f, 12f, 15f, 19f)
        Ic.STAR -> p.poly(12f, 3.5f, 14.6f, 8.8f, 20.5f, 9.7f, 16.2f, 13.8f, 17.2f, 19.6f, 12f, 16.8f, 6.8f, 19.6f, 7.8f, 13.8f, 3.5f, 9.7f, 9.4f, 8.8f,
            close = true, fill = filled)
        Ic.MORE -> { p.circle(5f, 12f, 2f, fill = true); p.circle(12f, 12f, 2f, fill = true); p.circle(19f, 12f, 2f, fill = true) }
        Ic.HOME -> p.poly(4f, 10.5f, 12f, 4f, 20f, 10.5f, 20f, 20f, 4f, 20f, close = true, fill = filled)
        Ic.PAGE -> if (filled) p.poly(6f, 3.5f, 14f, 3.5f, 18f, 7.5f, 18f, 20.5f, 6f, 20.5f, close = true, fill = true)
            else { p.poly(6f, 3.5f, 14f, 3.5f, 18f, 7.5f, 18f, 20.5f, 6f, 20.5f, close = true); p.poly(14f, 3.5f, 14f, 7.5f, 18f, 7.5f) }
        Ic.DATABASE -> if (filled) p.rect(3.5f, 4f, 17f, 16f, 2f, fill = true)
            else { p.rect(3.5f, 4f, 17f, 16f, 2f); p.line(3.5f, 9.5f, 20.5f, 9.5f); p.line(9.5f, 9.5f, 9.5f, 20f) }
        Ic.TODAY -> {
            p.rect(3.5f, 5f, 17f, 15.5f, 2.5f, fill = false); p.line(8f, 3f, 8f, 6.5f); p.line(16f, 3f, 16f, 6.5f)
            if (filled) p.rect(3.5f, 5f, 17f, 4.5f, 2f, fill = true) else p.line(3.5f, 9.5f, 20.5f, 9.5f)
            p.rect(7.5f, 12.5f, 4f, 4f, 1f, fill = true)
        }
        Ic.CALENDAR -> { p.rect(3.5f, 5f, 17f, 15.5f, 2f); p.line(8f, 3f, 8f, 7f); p.line(16f, 3f, 16f, 7f); p.line(3.5f, 9.5f, 20.5f, 9.5f) }
        Ic.FILTER -> { p.line(4f, 6f, 20f, 6f); p.line(7f, 12f, 17f, 12f); p.line(10f, 18f, 14f, 18f) }
        Ic.TRASH -> {
            p.line(4f, 6.5f, 20f, 6.5f); p.poly(9f, 6.5f, 9f, 4f, 15f, 4f, 15f, 6.5f)
            p.poly(6.2f, 6.5f, 7.2f, 20f, 16.8f, 20f, 17.8f, 6.5f)
        }
        Ic.GEAR -> {
            p.circle(12f, 12f, 3f); p.circle(12f, 12f, 6.8f)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val cx = kotlin.math.cos(a).toFloat(); val sx = kotlin.math.sin(a).toFloat()
                p.line(12f + cx * 6.8f, 12f + sx * 6.8f, 12f + cx * 9f, 12f + sx * 9f)
            }
        }
    }
}
