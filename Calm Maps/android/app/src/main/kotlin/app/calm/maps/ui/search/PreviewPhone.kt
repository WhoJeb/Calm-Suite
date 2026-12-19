package app.calm.maps.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calm.maps.ui.theme.MeridianDay
import app.calm.maps.ui.theme.MeridianNight
import app.calm.maps.ui.theme.MeridianPalette
import java.time.Instant

/** Previews' fixed clock: Wednesday 16 Dec 2026, 10 am in Sydney (Marlowe & Finch is open). */
internal val PREVIEW_NOW: Instant = Instant.parse("2026-12-15T23:00:00Z")

/** The mockups' status bar height; previews have no real one. */
internal val MOCKUP_STATUS_BAR: Dp = 40.dp

/**
 * A mockup-sized phone (412×892dp) for `@Preview`s: the palette, and the map's block colour standing in for the
 * map (previews have no MapLibre).
 */
@Composable
internal fun PreviewPhone(dark: Boolean, content: @Composable BoxScope.() -> Unit) {
    val c = if (dark) MeridianNight else MeridianDay
    MeridianPalette(c) {
        // Inspection mode on for every renderer (Studio sets it; screenshot tools may not), so previews use the
        // mockup's status bar height.
        CompositionLocalProvider(LocalInspectionMode provides true) {
            Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF0F1A27) else Color(0xFFE7E0D2)), content = content)
        }
    }
}

/**
 * Pads below the status bar plus [extra] (mockups 03 and 04 put the back button at 52dp: a 40dp status bar plus
 * 12). Previews have no insets, so they get the mockup's 40dp instead.
 */
@Composable
internal fun Modifier.belowStatusBar(extra: Dp): Modifier =
    if (LocalInspectionMode.current) padding(top = MOCKUP_STATUS_BAR + extra)
    else windowInsetsPadding(WindowInsets.statusBars).padding(top = extra)
