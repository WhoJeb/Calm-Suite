package app.calm.calendar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import app.calm.calendar.core.Calendar
import kotlin.math.hypot

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Calm.colors.hairline))
}

/** A flat text action: no fill, no shadow. */
@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, strong: Boolean = false, onClick: () -> Unit) {
    val c = Calm.colors
    Text(
        text,
        style = Calm.type.line.copy(
            color = if (enabled) c.ink else c.ink2,
            fontWeight = if (strong) androidx.compose.ui.text.font.FontWeight.Bold else null,
        ),
        modifier = modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** Selection is inverted: an ink block with sand text. */
@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Calm.colors
    Text(
        text,
        style = Calm.type.line.copy(color = if (selected) c.background else c.ink),
        maxLines = 1,
        modifier = modifier
            .then(if (c.radius > 0.dp) Modifier.clip(c.shape) else Modifier)
            .clickable(onClick = onClick)
            .background(if (selected) c.ink else c.background, c.shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Calm.type.body,
    singleLine: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    val c = Calm.colors
    Column(modifier) {
        BasicTextField(
            value = value, onValueChange = onChange, textStyle = style, singleLine = singleLine,
            cursorBrush = SolidColor(c.ink), keyboardOptions = keyboard,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(placeholder, style = style.copy(color = c.ink2))
                    inner()
                }
            },
        )
        Hairline()
    }
}

/** A labelled row in forms: label on the left in secondary ink, content on the right. */
@Composable
fun FormRow(label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = Calm.type.small, modifier = Modifier.width(112.dp))
            Box(Modifier.weight(1f)) { content() }
        }
        Hairline()
    }
}

@Composable
fun GlyphText(cal: Calendar?, modifier: Modifier = Modifier, style: TextStyle = Calm.type.line) {
    Text(cal?.glyph ?: "●", style = style.copy(color = Calm.colors.glyphColour(cal)), modifier = modifier)
}

/** "glyph title" with the glyph in the calendar's colour (ink on Paper). */
@Composable
fun glyphTitle(cal: Calendar?, title: String, bold: Boolean = false): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = Calm.colors.glyphColour(cal))) { append(cal?.glyph ?: "●") }
    append(" ")
    if (bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(title) } else append(title)
}

/** Daylight's frosted event card: translucent fill, faint 1dp edge, rounded. */
fun Modifier.eventCard(c: CalmColors, shape: Shape): Modifier =
    clip(shape).background(c.eventFill, shape).border(1.dp, c.eventBorder, shape)

/** The "now" sun: an amber disc with a soft halo. [size] is the whole thing, halo included. */
@Composable
fun SunDisc(modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val a = Calm.colors.accent
    Box(modifier.size(size).background(a.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 0.58f).background(a, CircleShape))
    }
}

@Composable
fun OneLine(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

@Composable
fun OneLine(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) =
    Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)

/** Simple line icons drawn in ink (no icon font needed). */
enum class CalmIcon { SEARCH, SETTINGS, BACK, CLOSE, PLUS, CHEVRON_LEFT, CHEVRON_RIGHT }

@Composable
fun IconAction(icon: CalmIcon, description: String, size: Dp = 24.dp, onClick: () -> Unit) {
    val ink = Calm.colors.ink
    Box(
        Modifier.clickable(onClickLabel = description, onClick = onClick).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width
            val s = Stroke(width = 1.6.dp.toPx())
            when (icon) {
                CalmIcon.SEARCH -> {
                    drawCircle(ink, radius = w * 0.3f, center = Offset(w * 0.42f, w * 0.42f), style = s)
                    drawLine(ink, Offset(w * 0.64f, w * 0.64f), Offset(w * 0.9f, w * 0.9f), s.width)
                }
                CalmIcon.SETTINGS -> for (i in 0..2) {
                    val y = w * (0.25f + i * 0.25f)
                    drawLine(ink, Offset(w * 0.1f, y), Offset(w * 0.9f, y), s.width)
                    val x = w * (if (i == 1) 0.65f else 0.35f)
                    drawCircle(ink, radius = w * 0.08f, center = Offset(x, y))
                }
                CalmIcon.BACK, CalmIcon.CHEVRON_LEFT -> {
                    drawLine(ink, Offset(w * 0.62f, w * 0.18f), Offset(w * 0.3f, w * 0.5f), s.width)
                    drawLine(ink, Offset(w * 0.3f, w * 0.5f), Offset(w * 0.62f, w * 0.82f), s.width)
                }
                CalmIcon.CHEVRON_RIGHT -> {
                    drawLine(ink, Offset(w * 0.38f, w * 0.18f), Offset(w * 0.7f, w * 0.5f), s.width)
                    drawLine(ink, Offset(w * 0.7f, w * 0.5f), Offset(w * 0.38f, w * 0.82f), s.width)
                }
                CalmIcon.CLOSE -> {
                    drawLine(ink, Offset(w * 0.22f, w * 0.22f), Offset(w * 0.78f, w * 0.78f), s.width)
                    drawLine(ink, Offset(w * 0.78f, w * 0.22f), Offset(w * 0.22f, w * 0.78f), s.width)
                }
                CalmIcon.PLUS -> {
                    drawLine(ink, Offset(w * 0.5f, w * 0.12f), Offset(w * 0.5f, w * 0.88f), s.width)
                    drawLine(ink, Offset(w * 0.12f, w * 0.5f), Offset(w * 0.88f, w * 0.5f), s.width)
                }
            }
        }
    }
}

/**
 * Two-finger pinch detection that never consumes events, so scrolling and taps
 * underneath keep working. Fires once per gesture when the finger distance
 * grows (out) or shrinks (in) past the threshold.
 */
fun Modifier.pinch(onPinchOut: () -> Unit, onPinchIn: () -> Unit, threshold: Float = 1.35f): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var startDist = 0f
            var fired = false
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2 && !fired) {
                    val (a, b) = pressed[0].position to pressed[1].position
                    val d = hypot(a.x - b.x, a.y - b.y)
                    if (startDist == 0f) startDist = d
                    else if (d / startDist > threshold) { fired = true; onPinchOut() }
                    else if (d / startDist < 1f / threshold) { fired = true; onPinchIn() }
                }
            }
        }
    }

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))
