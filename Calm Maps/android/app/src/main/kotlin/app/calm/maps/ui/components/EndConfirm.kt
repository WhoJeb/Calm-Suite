package app.calm.maps.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.ui.theme.M
import kotlinx.coroutines.delay

/**
 * The small "End the drive?" card a stray Back brings up on a drive (ADR 0007 amendment 2026-12-20, ADR 0009 amendment
 * 2026-12-20). Keeping on is the default and the big peach button; ending is the quiet one under it. It sits at the
 * bottom of the screen with no dimming, so the turn card stays readable, and the drive carries on behind it. Back
 * again, or no answer in [AUTO_KEEP_MILLIS], keeps going.
 *
 * Draw it last in a full-screen box, so its Back handler comes before the screen's.
 */
@Composable
fun EndConfirm(
    title: String,
    keepLabel: String,
    endLabel: String,
    onKeep: () -> Unit,
    onEnd: () -> Unit,
    note: String? = null,
) {
    val keep by rememberUpdatedState(onKeep)
    BackHandler { keep() }
    LaunchedEffect(Unit) {
        delay(AUTO_KEEP_MILLIS)
        keep()
    }
    val c = M.colors
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).fillMaxWidth()
                .floatShadow(shape, c.shadow).background(c.surface, shape).border(1.dp, c.hairline, shape)
                // Taps on the card's blank parts stop here, never reaching the End button underneath.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp),
        ) {
            Text(title, style = M.type.title.copy(fontSize = 22.sp, lineHeight = 26.sp))
            if (note != null) {
                Text(note, style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp), modifier = Modifier.padding(top = 4.dp))
            }
            PrimaryButton(keepLabel, onClick = onKeep, modifier = Modifier.padding(top = 14.dp))
            Box(
                Modifier.fillMaxWidth().padding(top = 4.dp).height(44.dp).clip(RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button, onClick = onEnd),
                contentAlignment = Alignment.Center,
            ) {
                Text(endLabel, style = M.type.chip.copy(fontSize = 15.sp, color = c.ink2))
            }
        }
    }
}

/** With no answer, the card goes away on its own after this long, and the drive keeps going. */
const val AUTO_KEEP_MILLIS = 10_000L
