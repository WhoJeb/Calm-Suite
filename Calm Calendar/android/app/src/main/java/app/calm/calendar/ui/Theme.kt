package app.calm.calendar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.calm.calendar.R

/** "Paper on sand" (day) and "Warm Night" (follows system dark mode). See design/tokens.json. */
@Immutable
data class CalmColors(
    val background: Color,
    val band: Color,
    val ink: Color,
    val ink2: Color,
    val hairline: Color,
    /** ONLY for today's marker and the current-time line. */
    val accent: Color,
)

val PaperOnSand = CalmColors(
    background = Color(0xFFEFE9DF), band = Color(0xFFE5DDD0), ink = Color(0xFF1A1A1A),
    ink2 = Color(0xFF5E584D), hairline = Color(0xFFD3C9B6), accent = Color(0xFFC2410C),
)

val WarmNight = CalmColors(
    background = Color(0xFF1B1916), band = Color(0xFF23201C), ink = Color(0xFFE6DFD0),
    ink2 = Color(0xFFA39B8B), hairline = Color(0xFF3A362F), accent = Color(0xFFE0A458),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
object CalmFonts {
    val display = FontFamily(
        Font(R.font.literata, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
        Font(R.font.literata, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
        Font(R.font.literata, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    )
    val body = FontFamily(
        Font(R.font.atkinson_regular, FontWeight.Normal),
        Font(R.font.atkinson_bold, FontWeight.Bold),
    )
}

@Immutable
data class CalmType(
    val title: TextStyle,
    val section: TextStyle,
    val date: TextStyle,
    val body: TextStyle,
    val line: TextStyle,
    val small: TextStyle,
    val caption: TextStyle,
)

fun calmType(c: CalmColors) = CalmType(
    title = TextStyle(fontFamily = CalmFonts.display, fontSize = 30.sp, lineHeight = 36.sp, color = c.ink),
    section = TextStyle(fontFamily = CalmFonts.display, fontSize = 20.sp, lineHeight = 26.sp, color = c.ink, fontWeight = FontWeight.Medium),
    date = TextStyle(fontFamily = CalmFonts.display, fontSize = 18.sp, lineHeight = 24.sp, color = c.ink),
    body = TextStyle(fontFamily = CalmFonts.body, fontSize = 18.sp, lineHeight = 26.sp, color = c.ink),
    line = TextStyle(fontFamily = CalmFonts.body, fontSize = 16.sp, lineHeight = 22.sp, color = c.ink),
    small = TextStyle(fontFamily = CalmFonts.body, fontSize = 15.sp, lineHeight = 20.sp, color = c.ink2),
    caption = TextStyle(fontFamily = CalmFonts.body, fontSize = 13.sp, lineHeight = 17.sp, color = c.ink2),
)

val LocalCalm = staticCompositionLocalOf { PaperOnSand }
val LocalCalmType = staticCompositionLocalOf { calmType(PaperOnSand) }

object Calm {
    val colors: CalmColors @Composable get() = LocalCalm.current
    val type: CalmType @Composable get() = LocalCalmType.current
}

@Composable
fun CalmTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) WarmNight else PaperOnSand
    // Material is only a base: every role maps onto the calm palette, no tints, no accent.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.ink, onPrimary = c.background, primaryContainer = c.band, onPrimaryContainer = c.ink,
        secondary = c.ink2, onSecondary = c.background, secondaryContainer = c.band, onSecondaryContainer = c.ink,
        tertiary = c.ink2, onTertiary = c.background, tertiaryContainer = c.band, onTertiaryContainer = c.ink,
        background = c.background, onBackground = c.ink, surface = c.background, onSurface = c.ink,
        surfaceVariant = c.band, onSurfaceVariant = c.ink2, surfaceTint = c.background,
        surfaceContainer = c.background, surfaceContainerHigh = c.background, surfaceContainerHighest = c.band,
        surfaceContainerLow = c.background, surfaceContainerLowest = c.background,
        outline = c.hairline, outlineVariant = c.hairline,
    )
    CompositionLocalProvider(LocalCalm provides c, LocalCalmType provides calmType(c)) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
