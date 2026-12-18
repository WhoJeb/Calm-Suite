package app.calm.maps.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.calm.maps.core.MapStyles
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/**
 * Placeholder home screen, roughly mockup screen 1 ("01 · Home"): the map full screen, soft scrims
 * top and bottom, and the search bar floating at the bottom where the thumb is. Static for now.
 */
@Composable
fun HomeScreen() {
    val c = M.colors
    Box(Modifier.fillMaxSize()) {
        CalmMap(styleUrl = MapStyles.PLACEHOLDER, modifier = Modifier.fillMaxSize())

        // .scrim-top: the ground colour behind the status bar, fading out by 120dp.
        Box(
            Modifier.fillMaxWidth().height(120.dp).align(Alignment.TopCenter).background(
                Brush.verticalGradient(0f to c.background, 0.35f to c.background.copy(alpha = 0.7f), 1f to Color.Transparent)
            )
        )
        // .scrim-bot: the map fades into the ground under the search bar.
        Box(
            Modifier.fillMaxWidth().height(240.dp).align(Alignment.BottomCenter).background(
                Brush.verticalGradient(0f to Color.Transparent, 0.6f to c.background.copy(alpha = 0.75f), 1f to c.background)
            )
        )

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The map data's attribution (OpenFreeMap requires it); MapLibre's own is off, under the scrims.
            Text(
                "OpenFreeMap · © OpenMapTiles · © OpenStreetMap",
                style = M.type.fine,
                modifier = Modifier.align(Alignment.End).padding(end = 6.dp),
            )
            SearchBar()
        }
    }
}

/** `.searchbar` from the mockups: a 58dp pill, search icon in peach, mic, divider, saved-lists button. */
@Composable
fun SearchBar(modifier: Modifier = Modifier) {
    val c = M.colors
    val shape = RoundedCornerShape(29.dp)
    Row(
        modifier.fillMaxWidth().height(58.dp)
            .shadow(14.dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.surface, shape)
            .border(1.dp, c.hairline, shape)
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(CalmIcons.Search, contentDescription = null, tint = c.accentIcon, modifier = Modifier.size(22.dp))
        Text("Search places or addresses", style = M.type.search, maxLines = 1, modifier = Modifier.weight(1f))
        Icon(CalmIcons.Mic, contentDescription = "Voice search", tint = c.ink2, modifier = Modifier.size(22.dp))
        Box(Modifier.width(1.dp).height(26.dp).background(c.hairline))
        Box(Modifier.size(40.dp).background(c.surface2, CircleShape), contentAlignment = Alignment.Center) {
            Icon(CalmIcons.Bookmark, contentDescription = "Saved", tint = c.ink, modifier = Modifier.size(18.dp))
        }
    }
}
