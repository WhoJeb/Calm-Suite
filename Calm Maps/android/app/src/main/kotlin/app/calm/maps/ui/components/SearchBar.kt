package app.calm.maps.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * `.searchbar` from the mockups: a 58dp pill, search icon in peach, placeholder, mic, divider, saved-lists button.
 * On Home it is a button that opens Search; the Search screen draws its own editable box in the same shape.
 */
@Composable
fun SearchBar(
    onClick: () -> Unit,
    onSavedLists: () -> Unit,
    modifier: Modifier = Modifier,
    onVoice: () -> Unit = {},
) {
    val c = M.colors
    val shape = RoundedCornerShape(29.dp)
    Row(
        modifier.fillMaxWidth().height(58.dp)
            .floatShadow(shape, c.shadow)
            .background(c.surface, shape)
            .border(1.dp, c.hairline, shape)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(CalmIcons.Search, contentDescription = null, tint = c.accentIcon, modifier = Modifier.size(22.dp))
        Text("Search places or addresses", style = M.type.search, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(
            CalmIcons.Mic, contentDescription = "Voice search", tint = c.ink2,
            modifier = Modifier.size(22.dp).clickable(onClick = onVoice),
        )
        Box(Modifier.width(1.dp).height(26.dp).background(c.hairline))
        Box(
            Modifier.size(40.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onSavedLists),
            contentAlignment = Alignment.Center,
        ) {
            Icon(CalmIcons.Bookmark, contentDescription = "Saved", tint = c.ink, modifier = Modifier.size(18.dp))
        }
    }
}
