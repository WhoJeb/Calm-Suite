package app.calm.maps.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.M

/** `.scrim-top`: the ground colour behind the status bar, fading out by 120dp. Align it to the top. */
@Composable
fun TopScrim(modifier: Modifier = Modifier, height: Dp = 120.dp) {
    val bg = M.colors.background
    Box(
        modifier.fillMaxWidth().height(height).background(
            Brush.verticalGradient(0f to bg, 0.35f to bg.copy(alpha = 0.7f), 1f to Color.Transparent),
        ),
    )
}

/** `.scrim-bot`: the map fading into the ground under the search bar (240dp on Home). Align it to the bottom. */
@Composable
fun BottomScrim(modifier: Modifier = Modifier, height: Dp = 200.dp) {
    val bg = M.colors.background
    Box(
        modifier.fillMaxWidth().height(height).background(
            Brush.verticalGradient(0f to Color.Transparent, 0.6f to bg.copy(alpha = 0.75f), 1f to bg),
        ),
    )
}
