package app.calm.maps.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.M
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import kotlinx.coroutines.delay

/** One "Removed from Want to go · Undo" message; [id] tells a newer message from an older one with the same words. */
class UndoMessage(val id: Long, val text: String, internal val undo: () -> Unit)

/**
 * The one snackbar-with-Undo every delete uses (ADR 0006 amendment 2026-12-20): a screen calls [show] right after it
 * removes something, with what puts it back. One message at a time; a newer one replaces the older (whose removal
 * then stands). Undo runs at most once.
 */
@Stable
class UndoState {
    var shown: UndoMessage? by mutableStateOf(null)
        private set
    private var count = 0L

    fun show(text: String, undo: () -> Unit) {
        shown = UndoMessage(++count, text, undo)
    }

    /** Runs the shown message's undo and hides it. */
    fun undo() {
        val message = shown ?: return
        shown = null
        message.undo()
    }

    /** Hides [message] when its time is up, unless a newer one has replaced it. */
    fun dismiss(message: UndoMessage) {
        if (shown?.id == message.id) shown = null
    }
}

@Composable
fun rememberUndoState(): UndoState = remember { UndoState() }

/** How long a message stays: long enough to read it and reach Undo. */
const val UNDO_MILLIS = 6_000L

/**
 * [state]'s message as a Meridian snackbar: a raised surface pill above the navigation bar, the message in ink and
 * Undo in peach. Put it last in a screen's box, aligned to the bottom, so it floats over sheets.
 */
@Composable
fun UndoSnackbar(state: UndoState, modifier: Modifier = Modifier) {
    val message = state.shown
    if (message != null) LaunchedEffect(message.id) {
        delay(UNDO_MILLIS)
        state.dismiss(message)
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
        // Keep the last words on screen while it slides away.
        val last = remember { arrayOfNulls<UndoMessage>(1) }
        if (message != null) last[0] = message
        last[0]?.let { UndoBar(it.text, onUndo = state::undo) }
    }
}

@Composable
private fun UndoBar(text: String, onUndo: () -> Unit) {
    val c = M.colors
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp, vertical = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).floatShadow(shape, c.shadow).background(c.surface, shape)
                .border(1.dp, c.hairline, shape).padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text, style = M.type.chip.copy(color = c.ink), modifier = Modifier.weight(1f).padding(vertical = 14.dp), maxLines = 2)
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onUndo).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Undo", style = M.type.chip.copy(color = c.accentIcon, fontWeight = FontWeight.ExtraBold))
            }
        }
    }
}

@Preview(name = "Undo snackbar, dark", widthDp = 412)
@Composable
private fun UndoBarPreview() {
    MeridianPalette(MeridianNight) {
        Box(Modifier.background(Color(0xFF0F1A27))) { UndoBar("Removed from Want to go", onUndo = {}) }
    }
}
