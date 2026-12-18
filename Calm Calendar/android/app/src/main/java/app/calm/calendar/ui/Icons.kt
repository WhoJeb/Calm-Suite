package app.calm.calendar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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

/** Line icons in the Material Symbols manner, drawn on a 24-unit grid (no icon font needed). */
enum class Ic {
    SEARCH, TUNE, PLUS, MINUS, BACK, CLOSE, CHECK, CHEVRON_RIGHT, DROPDOWN,
    MONTH, WEEK, DAY, AGENDA, CALENDAR, CLOCK, GLOBE, REPEAT, PIN, BELL, PEOPLE, NOTES,
    EDIT, COPY, SHARE, TRASH, LOCK, GEAR, SYNC, INFO, LINK,
}

@Composable
fun Icon(icon: Ic, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp, filled: Boolean = false) {
    Canvas(modifier.size(size)) { drawIcon(icon, tint, filled) }
}

private class Pen(val scope: DrawScope, val tint: Color) {
    val u = scope.size.width / 24f
    val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        scope.drawLine(tint, o(x1, y1), o(x2, y2), stroke.width, cap = StrokeCap.Round)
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
    fun circle(cx: Float, cy: Float, r: Float, fill: Boolean = false) =
        scope.drawCircle(tint, r * u, o(cx, cy), style = if (fill) Fill else stroke)
    fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float) =
        scope.drawArc(tint, start, sweep, false, o(l, t), Size((r - l) * u, (b - t) * u), style = stroke)
    fun path(fill: Boolean = false, build: Path.(Float) -> Unit) =
        scope.drawPath(Path().apply { build(u) }, tint, style = if (fill) Fill else stroke)
}

private fun DrawScope.drawIcon(icon: Ic, tint: Color, filled: Boolean) {
    val p = Pen(this, tint)
    when (icon) {
        Ic.SEARCH -> { p.circle(10.5f, 10.5f, 6.2f); p.line(15.2f, 15.2f, 20f, 20f) }
        Ic.TUNE -> {
            p.line(3.5f, 6f, 20.5f, 6f); p.line(3.5f, 12f, 20.5f, 12f); p.line(3.5f, 18f, 20.5f, 18f)
            p.rect(13.2f, 3.6f, 3.2f, 4.8f, 1f, fill = true); p.rect(6.8f, 9.6f, 3.2f, 4.8f, 1f, fill = true)
            p.rect(11.2f, 15.6f, 3.2f, 4.8f, 1f, fill = true)
        }
        Ic.PLUS -> { p.line(12f, 4.5f, 12f, 19.5f); p.line(4.5f, 12f, 19.5f, 12f) }
        Ic.MINUS -> p.line(5f, 12f, 19f, 12f)
        Ic.BACK -> { p.line(4.5f, 12f, 20f, 12f); p.poly(11f, 5.5f, 4.5f, 12f, 11f, 18.5f) }
        Ic.CLOSE -> { p.line(5.5f, 5.5f, 18.5f, 18.5f); p.line(18.5f, 5.5f, 5.5f, 18.5f) }
        Ic.CHECK -> p.poly(4.5f, 12.5f, 9.5f, 17.5f, 19.5f, 7f)
        Ic.CHEVRON_RIGHT -> p.poly(9.5f, 6f, 15.5f, 12f, 9.5f, 18f)
        Ic.DROPDOWN -> p.poly(7f, 10f, 17f, 10f, 12f, 15f, close = true, fill = true)
        Ic.MONTH -> {
            p.rect(3.5f, 5f, 17f, 15.5f, 2.5f, fill = false); p.line(8f, 3f, 8f, 6.5f); p.line(16f, 3f, 16f, 6.5f)
            if (filled) p.rect(3.5f, 5f, 17f, 4.5f, 2f, fill = true) else p.line(3.5f, 9.5f, 20.5f, 9.5f)
            for (r in 0..1) for (c in 0..2) p.circle(8f + c * 4f, 13f + r * 3.8f, 1.05f, fill = true)
        }
        Ic.WEEK -> for (i in 0..2) p.rect(3.5f + i * 6f, 5f, 5f, 14f, 1.6f, fill = filled)
        Ic.DAY -> if (filled) {
            p.rect(3.5f, 4.5f, 17f, 3.5f, 1.4f, fill = true); p.rect(3.5f, 10.2f, 17f, 3.6f, 1.4f, fill = true)
            p.rect(3.5f, 16f, 17f, 3.5f, 1.4f, fill = true)
        } else {
            p.rect(3.5f, 5f, 17f, 14f, 2f); p.line(3.5f, 9.7f, 20.5f, 9.7f); p.line(3.5f, 14.3f, 20.5f, 14.3f)
        }
        Ic.AGENDA -> { p.rect(3.5f, 4.5f, 17f, 6.5f, 2f, fill = filled); p.rect(3.5f, 13f, 17f, 6.5f, 2f, fill = filled) }
        Ic.CALENDAR -> {
            p.rect(3.5f, 5f, 17f, 15.5f, 2.5f); p.line(3.5f, 10f, 20.5f, 10f)
            p.line(8f, 3f, 8f, 6.5f); p.line(16f, 3f, 16f, 6.5f)
        }
        Ic.CLOCK -> { p.circle(12f, 12f, 8.5f); p.poly(12f, 7f, 12f, 12f, 15.5f, 14.2f) }
        Ic.GLOBE -> {
            p.circle(12f, 12f, 8.5f); p.line(3.5f, 12f, 20.5f, 12f)
            scope(p) { drawOval(tint, Offset(8f * p.u, 3.5f * p.u), Size(8f * p.u, 17f * p.u), style = p.stroke) }
        }
        Ic.REPEAT -> {
            p.path { u -> moveTo(5f * u, 11f * u); lineTo(5f * u, 8.5f * u); quadraticTo(5f * u, 7f * u, 6.5f * u, 7f * u); lineTo(18f * u, 7f * u) }
            p.poly(15.5f, 4.5f, 18f, 7f, 15.5f, 9.5f)
            p.path { u -> moveTo(19f * u, 13f * u); lineTo(19f * u, 15.5f * u); quadraticTo(19f * u, 17f * u, 17.5f * u, 17f * u); lineTo(6f * u, 17f * u) }
            p.poly(8.5f, 14.5f, 6f, 17f, 8.5f, 19.5f)
        }
        Ic.PIN -> {
            p.path { u ->
                moveTo(12f * u, 21f * u); lineTo(6.2f * u, 13.4f * u)
                arcTo(Rect(5.2f * u, 3f * u, 18.8f * u, 16.6f * u), 149f, 242f, false); close()
            }
            p.circle(12f, 9.8f, 2.3f)
        }
        Ic.BELL -> {
            p.path { u ->
                moveTo(6f * u, 16.5f * u); lineTo(6f * u, 11f * u)
                arcTo(Rect(6f * u, 5f * u, 18f * u, 17f * u), 180f, 180f, false); lineTo(18f * u, 16.5f * u)
            }
            p.line(4.5f, 16.8f, 19.5f, 16.8f); p.line(10f, 20f, 14f, 20f); p.line(12f, 3f, 12f, 5f)
        }
        Ic.PEOPLE -> {
            p.circle(9f, 8.5f, 3.2f); p.arc(3f, 14.5f, 15f, 26.5f, 180f, 180f)
            p.path { u -> moveTo(15.2f * u, 5.6f * u); quadraticTo(18.4f * u, 6.2f * u, 18.2f * u, 9f * u); quadraticTo(18f * u, 11.4f * u, 15.6f * u, 11.8f * u) }
            p.path { u -> moveTo(17f * u, 14.6f * u); quadraticTo(21.2f * u, 15.6f * u, 21.2f * u, 20.5f * u) }
        }
        Ic.NOTES -> { p.line(4f, 7f, 20f, 7f); p.line(4f, 12f, 20f, 12f); p.line(4f, 17f, 14f, 17f) }
        Ic.EDIT -> { p.poly(4.5f, 19.5f, 4.5f, 15.8f, 15.3f, 5f, 19f, 8.7f, 8.2f, 19.5f, close = true); p.line(12.8f, 7.5f, 16.5f, 11.2f) }
        Ic.COPY -> {
            p.rect(9f, 8.5f, 11f, 12f, 2f)
            p.path { u -> moveTo(5f * u, 16f * u); lineTo(5f * u, 5.5f * u); quadraticTo(5f * u, 4f * u, 6.5f * u, 4f * u); lineTo(15f * u, 4f * u) }
        }
        Ic.SHARE -> {
            p.poly(8.5f, 9.5f, 6f, 9.5f, 6f, 20.5f, 18f, 20.5f, 18f, 9.5f, 15.5f, 9.5f)
            p.line(12f, 3.5f, 12f, 14f); p.poly(8.5f, 7f, 12f, 3.5f, 15.5f, 7f)
        }
        Ic.TRASH -> {
            p.line(4f, 6.5f, 20f, 6.5f); p.poly(9f, 6.5f, 9f, 4f, 15f, 4f, 15f, 6.5f)
            p.poly(6.2f, 6.5f, 7.2f, 20f, 16.8f, 20f, 17.8f, 6.5f); p.line(10f, 10.5f, 10f, 16.5f); p.line(14f, 10.5f, 14f, 16.5f)
        }
        Ic.LOCK -> {
            p.rect(5.5f, 10.5f, 13f, 10f, 2f)
            p.path { u -> moveTo(8.5f * u, 10.5f * u); lineTo(8.5f * u, 7.5f * u); arcTo(Rect(8.5f * u, 4f * u, 15.5f * u, 11f * u), 180f, 180f, false); lineTo(15.5f * u, 10.5f * u) }
        }
        Ic.GEAR -> {
            p.circle(12f, 12f, 3f); p.circle(12f, 12f, 6.8f)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
                p.line(12f + c * 6.8f, 12f + s * 6.8f, 12f + c * 9f, 12f + s * 9f)
            }
        }
        Ic.SYNC -> {
            p.arc(5f, 5f, 19f, 19f, 200f, 140f); p.poly(17.6f, 4.2f, 18.6f, 8.2f, 14.6f, 8.8f)
            p.arc(5f, 5f, 19f, 19f, 20f, 140f); p.poly(6.4f, 19.8f, 5.4f, 15.8f, 9.4f, 15.2f)
        }
        Ic.INFO -> { p.circle(12f, 12f, 8.5f); p.line(12f, 11f, 12f, 16.5f); p.circle(12f, 7.8f, 0.6f, fill = true) }
        Ic.LINK -> {
            p.rect(2.5f, 8.5f, 11f, 7f, 3.5f); p.rect(10.5f, 8.5f, 11f, 7f, 3.5f)
        }
    }
}

private inline fun DrawScope.scope(@Suppress("UNUSED_PARAMETER") p: Pen, block: DrawScope.() -> Unit) = block()
