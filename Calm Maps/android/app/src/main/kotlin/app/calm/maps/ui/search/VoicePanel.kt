package app.calm.maps.ui.search

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * Voice search on the search sheet, drawn where the results go. Not in the mockups: built from the Meridian parts
 * (the peach accent, mockup 02's title and line styles and peach links). Listening is a peach mic in a pulsing
 * peach ring, "Listening…", and the words so far; a tap on the ring stops and searches what was heard.
 */
@Composable
internal fun VoicePanel(
    ui: VoiceUi,
    onTap: () -> Unit,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    when (ui) {
        VoiceUi.Idle -> Unit
        is VoiceUi.Listening -> Listening(ui.text, onTap)
        is VoiceUi.Offer -> Column(Modifier.fillMaxSize().padding(top = 14.dp)) {
            Title("Search by voice")
            Line(
                "Voice search needs a speech model: ${ui.offer.megabytes} MB, downloaded once and kept on this phone. " +
                    "After that it works with no signal, and what you say never leaves the phone.",
            )
            if (ui.offer.offWifi) {
                Line("You\u2019re not on Wi-Fi. It\u2019s best downloaded on Wi-Fi.", accent = true)
            }
            PeachLink(ui.offer.download, CalmIcons.Check, onDownload)
            PeachLink("Not now", CalmIcons.Close, onClose)
        }
        is VoiceUi.Downloading -> Column(Modifier.fillMaxSize().padding(top = 14.dp)) {
            Title(if (ui.unpacking) "Unpacking the speech model\u2026" else "Downloading the speech model\u2026 ${(ui.fraction * 100).toInt()}%")
            ProgressBar(ui.fraction)
            Line("Listening starts as soon as it\u2019s ready. You can keep typing meanwhile.")
            PeachLink("Type instead", CalmIcons.Close, onClose)
        }
        is VoiceUi.Problem -> Column(Modifier.fillMaxSize().padding(top = 14.dp)) {
            Title(ui.message)
            PeachLink("Try again", CalmIcons.Mic, onRetry)
            PeachLink("Type instead", CalmIcons.Close, onClose)
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = resultTitleStyle(), modifier = Modifier.padding(horizontal = 20.dp))
}

@Composable
private fun Line(text: String, accent: Boolean = false) {
    val style = resultLineStyle().let { if (accent) it.copy(color = M.colors.accentIcon) else it }
    Text(text, style = style, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp))
}

@Composable
private fun ProgressBar(fraction: Float) {
    val c = M.colors
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().height(6.dp).clip(shape).background(c.surface2)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).background(c.accent, shape))
    }
}

/** The peach mic in its pulsing ring, "Listening…", and the words so far (or what to say). */
@Composable
private fun Listening(text: String, onTap: () -> Unit) {
    val c = M.colors
    val pulse = rememberInfiniteTransition(label = "listening")
    val wave by pulse.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    Column(
        Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap).padding(top = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val inner = 36.dp.toPx()
                val outer = size.minDimension / 2
                // Two rings a half-beat apart, each growing from the mic and fading out.
                for (offset in floatArrayOf(0f, 0.5f)) {
                    val t = (wave + offset) % 1f
                    drawCircle(
                        color = c.accent.copy(alpha = 0.55f * (1f - t)),
                        radius = inner + (outer - inner) * t,
                        style = Stroke(width = 3.dp.toPx()),
                    )
                }
                drawCircle(c.accent.copy(alpha = 0.16f), radius = inner + 10.dp.toPx())
            }
            Box(
                Modifier.size(72.dp).background(c.accent, CircleShape).clip(CircleShape).clickable(onClick = onTap),
                contentAlignment = Alignment.Center,
            ) {
                Icon(CalmIcons.Mic, contentDescription = "Stop listening", tint = c.accentInk, modifier = Modifier.size(30.dp))
            }
        }
        Text("Listening\u2026", style = resultTitleStyle())
        Text(
            text.ifEmpty { "Say a place, an address or a kind of place" },
            style = if (text.isEmpty()) resultLineStyle() else M.type.search.copy(color = c.ink),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        )
        Text("Tap to stop", style = resultLineStyle())
    }
}
