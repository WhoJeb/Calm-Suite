package app.calm.maps.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.components.floatShadow
import app.calm.maps.ui.theme.M

/** Whether the map is turned far enough from north-up to offer the compass (tiny drifts from a pinch don't count). */
fun isRotated(bearing: Double): Boolean {
    val b = ((bearing % 360) + 360) % 360
    return minOf(b, 360 - b) >= 1.0
}

/**
 * Not in the mockups: the map library's own compass sat under the status bar, so it's off, and this takes its place
 * in the right-hand column, in the square-button look. Shown only while the map is turned; the peach needle points
 * north, and a tap turns the map back to north-up.
 */
@Composable
fun CompassButton(bearing: Double, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(17.dp)
    Box(
        modifier.size(52.dp).floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
            .clip(shape).clickable(onClick = onClick).semantics { contentDescription = "Turn the map north-up" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp).rotate(-bearing.toFloat())) {
            val w = size.width
            val h = size.height
            val mid = Offset(w / 2, h / 2)
            val half = w * 0.22f
            val north = Path().apply {
                moveTo(w / 2, 0f); lineTo(mid.x + half, mid.y); lineTo(mid.x - half, mid.y); close()
            }
            val south = Path().apply {
                moveTo(w / 2, h); lineTo(mid.x + half, mid.y); lineTo(mid.x - half, mid.y); close()
            }
            drawPath(north, c.accent)
            drawPath(south, c.ink2)
        }
    }
}
