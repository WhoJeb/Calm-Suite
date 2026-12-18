package app.calm.maps.ui.theme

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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.R

/**
 * Meridian, the look of every Calm app, with Calm Maps' tokens from `Calm Maps/design/mockups.html`
 * (the visual contract). Dark is the reference; light is the sandy daylight palette. Peach is for
 * primary actions and the search icon, always with dark ink on it; teal is for "you are here".
 * Inter is the only font.
 */
@Immutable
data class MeridianColors(
    val dark: Boolean,
    val background: Color,
    /** Raised surfaces: the search bar, sheets, chips, buttons. */
    val surface: Color,
    /** A step above surface: the bookmark circle in the search bar, soft chips, tiles. */
    val surface2: Color,
    val hairline: Color,
    val ink: Color,
    /** Muted text and icons (placeholders, secondary lines). */
    val ink2: Color,
    val accent: Color,
    /** Ink on the accent. */
    val accentInk: Color,
    /** The accent on an icon or text over the ground (deeper in light so it reads on sand). */
    val accentIcon: Color,
    val teal: Color,
    /** Colour of the floating controls' drop shadow. */
    val shadow: Color,
)

val MeridianNight = MeridianColors(
    dark = true,
    background = Color(0xFF0B1420), surface = Color(0xFF172435), surface2 = Color(0xFF1E2D40),
    hairline = Color(0xFF293A4B), ink = Color(0xFFF3F0EC), ink2 = Color(0xFF8B96A4),
    accent = Color(0xFFFFB99F), accentInk = Color(0xFF0B1420), accentIcon = Color(0xFFFFB99F),
    teal = Color(0xFF9DDCDE), shadow = Color(0x73000000),
)

val MeridianDay = MeridianColors(
    dark = false,
    background = Color(0xFFEFE9DF), surface = Color(0xFFF7F3EB), surface2 = Color(0xFFEDE6D9),
    hairline = Color(0xFFD3C9B6), ink = Color(0xFF1A1A1A), ink2 = Color(0xFF5E584D),
    accent = Color(0xFFF29B7A), accentInk = Color(0xFF1A1A1A), accentIcon = Color(0xFFD0754F),
    teal = Color(0xFF2F8F93), shadow = Color(0x293C2D14),
)

/** Saved-list colours (the Meridian swatches the mockups use for lists and pins). */
object ListColours {
    val Rose = Color(0xFFD9607F)
    val Blue = Color(0xFF3D8BD8)
    val Green = Color(0xFF27916D)
    val Violet = Color(0xFFB36AD6)
    val Terracotta = Color(0xFFCF6A50)
    val all = listOf("Rose" to Rose, "Blue" to Blue, "Green" to Green, "Violet" to Violet, "Terracotta" to Terracotta)
}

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

/** The mockups' type scale. */
@Immutable
data class MeridianType(
    /** `.title`: a place's name on its card, sheet titles. */
    val title: TextStyle,
    val body: TextStyle,
    /** `.searchbar .ph`: the search bar's placeholder. */
    val search: TextStyle,
    /** `.pillchip`: floating chips. */
    val chip: TextStyle,
    val small: TextStyle,
    /** `.eyebrow` / `.label`: letter-spaced caps. */
    val eyebrow: TextStyle,
    val button: TextStyle,
    /** Map attribution and other fine print. */
    val fine: TextStyle,
)

fun meridianType(c: MeridianColors) = MeridianType(
    title = TextStyle(fontFamily = Inter.display, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 31.sp,
        letterSpacing = (-0.025).em, color = c.ink),
    body = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp, color = c.ink),
    search = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp, color = c.ink2),
    chip = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 18.sp, color = c.ink),
    small = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp, color = c.ink2),
    eyebrow = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp,
        letterSpacing = 0.16.em, color = c.ink2),
    button = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 20.sp,
        letterSpacing = (-0.01).em, color = c.accentInk),
    fine = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 13.sp, color = c.ink2),
)

val LocalMeridian = staticCompositionLocalOf { MeridianNight }
val LocalMeridianType = staticCompositionLocalOf { meridianType(MeridianNight) }

object M {
    val colors: MeridianColors @Composable get() = LocalMeridian.current
    val type: MeridianType @Composable get() = LocalMeridianType.current
}

/** Follows the phone's dark/light setting unless told otherwise. */
@Composable
fun CalmTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) MeridianNight else MeridianDay
    val activity = LocalContext.current as? Activity
    SideEffect {
        // Edge to edge; status and navigation bar icons follow the app's appearance.
        (activity as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
            navigationBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
        )
        activity?.window?.decorView?.setBackgroundColor(c.background.toArgb())
    }
    MeridianPalette(c, content)
}

/** Provides one palette (and the Material base mapped onto it, for pickers and sheets). */
@Composable
fun MeridianPalette(c: MeridianColors, content: @Composable () -> Unit) {
    val scheme = (if (c.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.accentInk, primaryContainer = c.surface2, onPrimaryContainer = c.ink,
        secondary = c.accent, onSecondary = c.accentInk, secondaryContainer = c.surface2, onSecondaryContainer = c.ink,
        tertiary = c.teal, onTertiary = c.background, tertiaryContainer = c.surface, onTertiaryContainer = c.ink,
        background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surface2, onSurfaceVariant = c.ink2, surfaceTint = Color.Transparent,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface2, surfaceContainerHighest = c.hairline,
        surfaceContainerLow = c.surface, surfaceContainerLowest = c.background, surfaceBright = c.surface, surfaceDim = c.background,
        inverseSurface = c.ink, inverseOnSurface = c.background, inversePrimary = c.accentIcon,
        outline = c.hairline, outlineVariant = c.hairline,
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
