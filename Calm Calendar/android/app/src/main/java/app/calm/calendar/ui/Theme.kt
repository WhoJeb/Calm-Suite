package app.calm.calendar.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.calendar.R

/**
 * Meridian, the look of every Calm app (design/tokens.json → themes.meridian). Dark is the
 * reference; light is designed to match. Peach is for today, primary actions, the active view
 * and switches, always with dark ink on it; teal only for the now line. Events are filled in
 * their calendar's colour with whichever of dark or light ink reads better.
 */
@Immutable
data class MeridianColors(
    val dark: Boolean,
    val background: Color,
    /** The bottom bar and other bands one step off the ground. */
    val band: Color,
    /** Raised surfaces: sheets, cards, chips, fields. */
    val surface: Color,
    val ink: Color,
    val ink2: Color,
    val hairline: Color,
    /** Faint lines (half hours, month rows). */
    val gridLine: Color,
    val accent: Color,
    /** Ink on the accent. */
    val accentInk: Color,
    /** The accent as text on the ground (stronger in light). */
    val accentText: Color,
    /** The active bottom-bar item's pill. */
    val segmentActive: Color,
    val track: Color,
    val now: Color,
    /** Days outside the shown month. */
    val faint: Color,
    val danger: Color,
)

val MeridianNight = MeridianColors(
    dark = true,
    background = Color(0xFF0B1420), band = Color(0xFF0E1826), surface = Color(0xFF172435),
    ink = Color(0xFFF3F0EC), ink2 = Color(0xFF8B96A4), hairline = Color(0xFF293A4B), gridLine = Color(0xFF1A2737),
    accent = Color(0xFFFFB99F), accentInk = Color(0xFF2A1A14), accentText = Color(0xFFFFB99F),
    segmentActive = Color(0xFF473D3F), track = Color(0xFF293A4B), now = Color(0xFF9DDCDE),
    faint = Color(0xFF4C5A6A), danger = Color(0xFFFF9A8A),
)

val MeridianDay = MeridianColors(
    dark = false,
    background = Color(0xFFF6F3EE), band = Color(0xFFEDE8E0), surface = Color(0xFFFFFFFF),
    ink = Color(0xFF0B1420), ink2 = Color(0xFF556171), hairline = Color(0xFFDCD5CA), gridLine = Color(0xFFE8E2D8),
    accent = Color(0xFFFFB99F), accentInk = Color(0xFF2A1A14), accentText = Color(0xFFB4532F),
    segmentActive = Color(0xFFFBE3D9), track = Color(0xFFDCD5CA), now = Color(0xFF2A8F95),
    faint = Color(0xFFA9B0B9), danger = Color(0xFFB3261E),
)

/** The twelve Meridian swatches (design/tokens.json → meridian.palette; mac look.ts SWATCHES). */
val SWATCHES: List<Pair<String, String>> = listOf(
    "Rose" to "#D9607F", "Blue" to "#3D8BD8", "Green" to "#27916D", "Violet" to "#B36AD6",
    "Terracotta" to "#CF6A50", "Ochre" to "#B87A22", "Teal" to "#2A9199", "Periwinkle" to "#7B7FE0",
    "Olive" to "#7E8A2E", "Orange" to "#C77443", "Leaf" to "#5E9E48", "Grey" to "#7C8591",
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
object Inter {
    private fun f(w: Int, opsz: Float) = Font(
        R.font.inter, FontWeight(w),
        variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("opsz", opsz)),
    )
    /** Text sizes (optical size 14). */
    val text = FontFamily(f(400, 14f), f(500, 14f), f(600, 14f), f(700, 14f), f(800, 14f), f(900, 14f))
    /** Big titles (optical size 32: tighter, crisper at display sizes). */
    val display = FontFamily(f(700, 32f), f(800, 32f), f(900, 32f))
}

@Immutable
data class MeridianType(
    /** The 900-weight page title ("December", "Upcoming"). */
    val display: TextStyle,
    /** Screen titles in top bars ("Settings", "New event"). */
    val screen: TextStyle,
    /** An event's title on its detail page and in the editor. */
    val headline: TextStyle,
    /** Sheet titles ("Calendars"). */
    val sheet: TextStyle,
    val rowTitle: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    val caption: TextStyle,
    /** Letter-spaced caps labels ("FRI 25 DEC", "CALENDAR"). */
    val eyebrow: TextStyle,
    val button: TextStyle,
)

fun meridianType(c: MeridianColors) = MeridianType(
    display = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Black, fontSize = 38.sp, lineHeight = 42.sp,
        letterSpacing = (-0.03).em, color = c.ink),
    screen = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp, color = c.ink),
    headline = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp,
        letterSpacing = (-0.01).em, color = c.ink),
    sheet = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp, color = c.ink),
    rowTitle = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, color = c.ink),
    body = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp, color = c.ink),
    small = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp, color = c.ink2),
    caption = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, color = c.ink2),
    eyebrow = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp,
        letterSpacing = 0.22.em, color = c.ink2),
    button = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp, color = c.ink),
)

val LocalMeridian = staticCompositionLocalOf { MeridianNight }
val LocalMeridianType = staticCompositionLocalOf { meridianType(MeridianNight) }

object M {
    val colors: MeridianColors @Composable get() = LocalMeridian.current
    val type: MeridianType @Composable get() = LocalMeridianType.current
}

// ---------------------------------------------------------------------------
// Colour helpers
// ---------------------------------------------------------------------------

fun parseColour(hex: String?): Color? = hex?.let { runCatching { Color(android.graphics.Color.parseColor(it.trim())) }.getOrNull() }

/** Dark ink on light-enough colours (all the Meridian swatches), white on very dark ones (as on the Mac). */
fun inkOn(fill: Color): Color = if (fill.luminance() < 0.12f) Color.White else Color(0xFF10161F)

/** A calendar's colour, or Meridian grey. */
fun calendarColour(hex: String?): Color = parseColour(hex) ?: Color(0xFF7C8591)

// ---------------------------------------------------------------------------

/** Follows the phone, or the appearance chosen in Settings. */
@Composable
fun CalmTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.DARK -> true
        Appearance.LIGHT -> false
    }
    val c = if (dark) MeridianNight else MeridianDay
    val activity = LocalContext.current as? Activity
    SideEffect {
        // Status and navigation bar icons follow the app's appearance, not the phone's.
        (activity as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
            navigationBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
        )
        activity?.window?.decorView?.setBackgroundColor(c.background.toArgb())
    }
    MeridianPalette(c, content)
}

/** Provides one palette (and the Material base mapped onto it: pickers and sheets use it). */
@Composable
fun MeridianPalette(c: MeridianColors, content: @Composable () -> Unit) {
    val scheme = (if (c.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.accentInk, primaryContainer = c.segmentActive, onPrimaryContainer = c.ink,
        secondary = c.accent, onSecondary = c.accentInk, secondaryContainer = c.segmentActive, onSecondaryContainer = c.ink,
        tertiary = c.now, onTertiary = c.background, tertiaryContainer = c.surface, onTertiaryContainer = c.ink,
        background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surface, onSurfaceVariant = c.ink2, surfaceTint = Color.Transparent,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.hairline,
        surfaceContainerLow = c.surface, surfaceContainerLowest = c.background, surfaceBright = c.surface, surfaceDim = c.background,
        inverseSurface = c.ink, inverseOnSurface = c.background, inversePrimary = c.accentText,
        outline = c.hairline, outlineVariant = c.hairline, error = c.danger, onError = c.background,
        scrim = Color.Black,
    )
    val type = meridianType(c)
    val typography = MaterialTheme.typography.let { t ->
        fun TextStyle.inter() = copy(fontFamily = Inter.text)
        t.copy(
            displayLarge = t.displayLarge.inter(), displayMedium = t.displayMedium.inter(), displaySmall = t.displaySmall.inter(),
            headlineLarge = t.headlineLarge.inter(), headlineMedium = t.headlineMedium.inter(), headlineSmall = t.headlineSmall.inter(),
            titleLarge = t.titleLarge.inter(), titleMedium = t.titleMedium.inter(), titleSmall = t.titleSmall.inter(),
            bodyLarge = t.bodyLarge.inter(), bodyMedium = t.bodyMedium.inter(), bodySmall = t.bodySmall.inter(),
            labelLarge = t.labelLarge.inter(), labelMedium = t.labelMedium.inter(), labelSmall = t.labelSmall.inter(),
        )
    }
    CompositionLocalProvider(LocalMeridian provides c, LocalMeridianType provides type) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
