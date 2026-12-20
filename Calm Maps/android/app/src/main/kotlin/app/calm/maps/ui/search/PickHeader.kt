package app.calm.maps.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calm.maps.ui.components.Tile
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * Search's pick mode, opened by Home's "Set Home" or "Set Work" (ADR 0006 amendment 2026-12-20 (2)): the header
 * ("Choose your Home") above the results, then "Use where I am" when there is a fix ([onHere] null hides it).
 */
@Composable
internal fun PickHeader(title: String, onHere: (() -> Unit)?) {
    val c = M.colors
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = M.type.title.copy(fontSize = 20.sp, lineHeight = 24.sp),
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 2.dp),
        )
        if (onHere != null) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onHere).padding(horizontal = 20.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Tile(CalmIcons.Locate, fill = c.teal.copy(alpha = 0.16f), tint = c.teal)
                Column(Modifier.weight(1f)) {
                    Text("Use where I am", style = resultTitleStyle(), maxLines = 1)
                    Text("The spot you're at now", style = resultLineStyle(), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}
