package app.calm.maps.ui.navigation

import android.graphics.BlurMaskFilter
import app.calm.maps.ui.theme.CalmShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.driving.SpeedRing
import app.calm.maps.core.driving.SpeedRingState
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M

/**
 * The speed ring's colours, exactly as `speedRings()` in the mockups draws them. Fixed in both palettes: it's a road
 * sign, so it reads the same day and night.
 */
private object Ring {
    val Ground = Color(0xFF0B1420)
    val Track = Color(0xFF293A4B)
    val Fill = Color(0xFF9DDCDE)
    val Red = Color(0xFFFF5F5F)
    val Face = Color(0xFFF3F0EC)
    val FaceOver = Color(0xFFFFE9E6)
    val Rim = Color(0xFFD9607F)
    val Number = Color(0xFF0B1420)
    val NumberOver = Color(0xFFE03E3E)
}

/**
 * The Speed ring (GLOSSARY "Speed ring"), drawn from `:core`'s [SpeedRing] only: the mockup's 76-unit SVG scaled to
 * [size]. A navy disc; a track ring that fills clockwise from the top in teal (full at the limit); a sign face with a
 * rose rim and the limit in heavy type. Over the limit the fill, rim and number turn red, the face blushes and the
 * badge glows red.
 *
 * School zones (not drawn in the mockup): an active zone shows its lower limit with a small "SCHOOL" over the number;
 * a zone that can't be read shows "?" (the chip beside the ring says "School zone · check signs"). An unknown limit
 * shows "?" with an empty ring.
 */
@Composable
fun SpeedRingBadge(ring: SpeedRing, modifier: Modifier = Modifier, size: Dp = 76.dp) {
    // Nitro draws the ring in its own colours (carbon, the colourway's line, redline); the sign face stays a sign.
    val nitro = M.colors.nitro
    val ringGround = if (nitro) M.colors.background else Ring.Ground
    val ringTrack = if (nitro) M.colors.hairline else Ring.Track
    val ringFill = if (nitro) M.colors.teal else Ring.Fill
    val ringRed = if (nitro) M.colors.danger else Ring.Red
    val fill by animateFloatAsState(ring.fill.toFloat().coerceIn(0f, 1f), tween(400), label = "ring fill")
    val over = ring.over
    val density = LocalDensity.current
    // One SVG unit in dp; text sizes follow the badge, not the user's font scale (it's a sign, sized as one).
    val unit = size.value / 76f
    fun units(u: Float) = with(density) { (u * unit).dp.toSp() }

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u = this.size.minDimension / 76f
            val centre = Offset(38f * u, 38f * u)
            // filter: drop-shadow(0 6px 14px rgba(0,0,0,.45)), plus drop-shadow(0 0 10px rgba(255,95,95,.45)) when over.
            // CSS blur 14px is a Gaussian of sigma 7; Skia's blur radius r gives sigma 0.577r + 0.5, so r = 11.3 (and 7.8 for 10px).
            drawIntoCanvas { canvas ->
                val paint = Paint()
                val frame = paint.asFrameworkPaint()
                frame.isAntiAlias = true
                frame.color = Color.Black.copy(alpha = 0.45f).toArgb()
                frame.maskFilter = BlurMaskFilter(11.3f * u, BlurMaskFilter.Blur.NORMAL)
                canvas.drawCircle(centre.copy(y = centre.y + 6f * u), 37f * u, paint)
                if (over) {
                    frame.color = ringRed.copy(alpha = 0.45f).toArgb()
                    frame.maskFilter = BlurMaskFilter(7.8f * u, BlurMaskFilter.Blur.NORMAL)
                    canvas.drawCircle(centre, 37f * u, paint)
                }
            }
            drawCircle(ringGround, radius = 37f * u, center = centre)
            drawCircle(ringTrack, radius = 32f * u, center = centre, style = Stroke(width = 6f * u))
            if (fill > 0f) {
                val r = 32f * u
                drawArc(
                    color = if (over) ringRed else ringFill,
                    startAngle = -90f,
                    sweepAngle = 360f * fill,
                    useCenter = false,
                    topLeft = Offset(centre.x - r, centre.y - r),
                    size = Size(2 * r, 2 * r),
                    style = Stroke(width = 6f * u, cap = StrokeCap.Round),
                )
            }
            drawCircle(if (over) Ring.FaceOver else Ring.Face, radius = 25f * u, center = centre)
            drawCircle(if (over) ringRed else Ring.Rim, radius = 25f * u, center = centre, style = Stroke(width = 3.5f * u))
        }

        val numberColour = if (over) Ring.NumberOver else Ring.Number
        val tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)
        val number = TextStyle(
            fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = units(22f), lineHeight = units(22f),
            letterSpacing = (-0.04).em, color = numberColour, textAlign = TextAlign.Center, lineHeightStyle = tight,
        )
        if (ring.state == SpeedRingState.SCHOOL_ZONE_ACTIVE) {
            Column(Modifier.offset(y = (1.5f * unit).dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "SCHOOL",
                    style = TextStyle(
                        fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = units(6.5f), lineHeight = units(6.5f),
                        letterSpacing = 0.06.em, color = if (over) Ring.NumberOver else Ring.Rim, lineHeightStyle = tight,
                    ),
                )
                Text(ring.display, style = number.copy(fontSize = units(19f), lineHeight = units(19f)), modifier = Modifier.padding(top = (1.5f * unit).dp))
            }
        } else {
            // `<text y="39.5" dominant-baseline="central">`: centred 1.5 units below the middle.
            Text(ring.display, style = number, modifier = Modifier.offset(y = (1.5f * unit).dp))
        }
    }
}

/** The speed under the ring: "52 KM/H" on a small navy pill (fixed colours, as in the mockup). */
@Composable
fun SpeedPill(speedKmh: Int, modifier: Modifier = Modifier) {
    val shape = CalmShape(11.dp)
    Box(
        modifier.floatShadow(shape, Color(0x73000000)).background(Color(0xFF172435), shape).border(1.dp, Color(0xFF293A4B), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            buildAnnotatedString {
                append(speedKmh.toString())
                append(" ")
                withStyle(SpanStyle(fontSize = 10.sp, letterSpacing = 0.08.em, color = Color(0xFF8B96A4), fontWeight = FontWeight.Bold)) {
                    append("KM/H")
                }
            },
            style = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, color = Color(0xFFF3F0EC)),
            maxLines = 1,
        )
    }
}

/** The ring with the speed pill under it, as `.float` bottom-left in mockup 06 (4dp apart). */
@Composable
fun SpeedRingWithSpeed(ring: SpeedRing, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SpeedRingBadge(ring)
        SpeedPill(ring.speedKmh)
    }
}
