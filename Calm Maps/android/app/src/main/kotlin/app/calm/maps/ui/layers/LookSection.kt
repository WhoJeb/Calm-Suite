package app.calm.maps.ui.layers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.data.settings.AppLook
import app.calm.maps.data.settings.Colourway
import app.calm.maps.data.settings.ThemeChoices
import app.calm.maps.ui.components.Toggle
import app.calm.maps.ui.home.MoreIcons
import app.calm.maps.ui.theme.CalmShape
import app.calm.maps.ui.theme.Inter
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianColors
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.NitroColours

/**
 * Layers → Look (ADR 0011, mockup "08 · Settings · Look"): Nitro in its three colourways, or Meridian, each a small
 * picture of the map with a route; then, in Nitro, its two effects switches. A choice applies at once, map included.
 */
@Composable
fun LookSection(
    theme: ThemeChoices,
    onLook: (AppLook) -> Unit,
    onColourway: (Colourway) -> Unit,
    onGlow: (Boolean) -> Unit,
    onChaseCam: (Boolean) -> Unit,
) {
    val c = M.colors
    val meridian = if (isSystemInDarkTheme()) MeridianNight else MeridianDay
    Text(
        "LOOK",
        style = M.type.eyebrow.copy(letterSpacing = 0.14.em),
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp),
    )
    Row(Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Colourway.entries.forEach { way ->
            LookThumb(
                name = way.label,
                note = way.note,
                palette = NitroColours.getValue(way),
                selected = theme.look == AppLook.NITRO && theme.colourway == way,
                onClick = { onLook(AppLook.NITRO); onColourway(way) },
            )
        }
        LookThumb(
            name = "Meridian",
            note = "Calm, follows the phone",
            palette = meridian,
            selected = theme.look == AppLook.MERIDIAN,
            onClick = { onLook(AppLook.MERIDIAN) },
        )
    }
    if (theme.look == AppLook.NITRO) {
        LookSwitch("Glow and speed lines", "Off for a flatter, calmer Nitro", theme.glow, onGlow)
        LookSwitch("Chase-cam while driving", "Tilt the map right back behind the car", theme.chaseCam, onChaseCam)
    }
}

@Composable
private fun RowScope.LookThumb(name: String, note: String, palette: MeridianColors, selected: Boolean, onClick: () -> Unit) {
    val c = M.colors
    val shape = CalmShape(14.dp)
    Column(Modifier.weight(1f).clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().height(70.dp).clip(shape)
                .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.hairline, shape),
        ) {
            LookArt(palette)
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).background(c.accent, CalmShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MoreIcons.CheckBold, null, tint = c.accentInk, modifier = Modifier.size(13.dp))
                }
            }
        }
        Text(
            name,
            style = M.type.chip.copy(fontSize = 13.5.sp, color = if (palette.nitro) palette.accent else c.ink),
            modifier = Modifier.padding(top = 6.dp),
            maxLines = 1,
        )
        Text(note, style = M.type.fine.copy(fontSize = 10.5.sp, lineHeight = 13.sp), maxLines = 2)
    }
}

/** A street grid in [p]'s colours with a zig-zag route in its line colour (glowing in Nitro). */
@Composable
private fun LookArt(p: MeridianColors) {
    val line = if (p.nitro) p.teal else p.accent
    Canvas(Modifier.fillMaxSize()) {
        drawRect(p.background)
        val step = size.width / 4.2f
        rotate(-18f, pivot = center) {
            var x = -size.width
            while (x < size.width * 2) {
                drawLine(p.surface2, Offset(x, -size.height), Offset(x, size.height * 2), strokeWidth = 2.5.dp.toPx())
                x += step
            }
            var y = -size.height
            while (y < size.height * 2) {
                drawLine(p.surface2, Offset(-size.width, y), Offset(size.width * 2, y), strokeWidth = 2.5.dp.toPx())
                y += step * 0.8f
            }
        }
        val route = Path().apply {
            moveTo(size.width * 0.28f, size.height * 1.05f)
            lineTo(size.width * 0.36f, size.height * 0.62f)
            lineTo(size.width * 0.62f, size.height * 0.52f)
            lineTo(size.width * 0.7f, size.height * 0.18f)
            lineTo(size.width * 0.9f, size.height * -0.05f)
        }
        if (p.nitro) {
            drawPath(route, line.copy(alpha = 0.28f), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawPath(route, line, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (p.nitro) drawPath(route, Color.White.copy(alpha = 0.6f), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun LookSwitch(title: String, subtitle: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = M.type.body.copy(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, lineHeight = 19.sp))
            Text(subtitle, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 15.sp), modifier = Modifier.padding(top = 2.dp))
        }
        Toggle(on = on, onChange = onChange)
    }
}
