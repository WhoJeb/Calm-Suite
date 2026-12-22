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
import app.calm.maps.data.settings.AppLook
import app.calm.maps.data.settings.Colourway
import app.calm.maps.data.settings.ThemeChoices
import app.calm.maps.data.settings.ThemeSettings
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
    /** Nitro, the street-racing look (ADR 0011): angled corners, condensed italic numbers, an asphalt map. */
    val nitro: Boolean = false,
    /** The map style file (assets/styles/<name>.json) for the plain base map in this palette. */
    val mapStyle: String = if (dark) "meridian-dark" else "meridian-light",
    /** Over the limit, a camera ahead: Nitro's redline. */
    val danger: Color = Color(0xFFE5484D),
    /** Glow on lines and the turn card's stripes (Nitro's "Glow and speed lines" switch). */
    val glow: Boolean = false,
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

private val NitroBase = MeridianColors(
    dark = true,
    background = Color(0xFF06070B), surface = Color(0xFF10121A), surface2 = Color(0xFF181B25),
    hairline = Color(0xFF262A37), ink = Color(0xFFF4F5F8), ink2 = Color(0xFF868C9C),
    accent = Color(0xFFFF6B1A), accentInk = Color(0xFF0B0B10), accentIcon = Color(0xFFFF7A2E),
    teal = Color(0xFF2BE6FF), shadow = Color(0x8C000000),
    nitro = true, mapStyle = "nitro", danger = Color(0xFFFF2B45), glow = true,
)

/** Nitro in its three colourways (mockup "08 · Settings · Look"). */
val NitroColours: Map<Colourway, MeridianColors> = mapOf(
    Colourway.NITRO to NitroBase,
    Colourway.UNDERGLOW to NitroBase.copy(
        background = Color(0xFF07060C), surface = Color(0xFF110F1A), surface2 = Color(0xFF1A1726), hairline = Color(0xFF2A2538),
        accent = Color(0xFFFF2E93), accentIcon = Color(0xFFFF4FA6), teal = Color(0xFFA66BFF), mapStyle = "nitro-underglow",
    ),
    Colourway.VOLT to NitroBase.copy(
        background = Color(0xFF060806), surface = Color(0xFF0F130F), surface2 = Color(0xFF171C17), hairline = Color(0xFF252C25),
        accent = Color(0xFFC6FF1A), accentIcon = Color(0xFFC6FF1A), mapStyle = "nitro-volt",
    ),
)

/** The palette for the chosen look: Meridian follows the phone's dark/light setting; Nitro is always dark. */
fun paletteFor(choices: ThemeChoices, systemDark: Boolean): MeridianColors = when (choices.look) {
    AppLook.MERIDIAN -> if (systemDark) MeridianNight else MeridianDay
    AppLook.NITRO -> NitroColours.getValue(choices.colourway).copy(glow = choices.glow)
}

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
    /** Meridian's big titles (optical size 32: tighter, crisper at display sizes). */
    val meridianDisplay = FontFamily(f(700, 32f), f(800, 32f), f(900, 32f))
    /**
     * Big titles and numbers: Inter in Meridian; in Nitro, the phone's condensed italic (Roboto Condensed), the
     * racing numerals of the mockups. Nothing to bundle: every Android phone has it.
     */
    val display: FontFamily
        @Composable @ReadOnlyComposable get() = if (LocalMeridian.current.nitro) NitroFont.display else meridianDisplay
}

/** Nitro's type: the system's condensed face (Roboto Condensed). */
object NitroFont {
    private fun upright(w: FontWeight) = Font(DeviceFontFamilyName("sans-serif-condensed"), w, FontStyle.Normal)
    /**
     * Big titles and numbers: condensed bold italic whatever weight or style is asked for. The face is handed over
     * already made, so Compose draws it as it is; asking the family for an italic face by name came out upright.
     */
    val display: FontFamily = FontFamily(
        androidx.compose.ui.text.font.Typeface(
            android.graphics.Typeface.create(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL), 700, true),
        ),
    )
    /** Letter-spaced capitals (eyebrows, chips, buttons' small print): upright condensed. */
    val caps = FontFamily(upright(FontWeight.Medium), upright(FontWeight.SemiBold), upright(FontWeight.Bold), upright(FontWeight.ExtraBold))
}

/**
 * The look's corner: round in Meridian; in Nitro, angled at the top-left and bottom-right (mockups' chamfer).
 * Use in place of RoundedCornerShape for surfaces, chips and buttons; dots and rings stay round.
 */
@Composable @ReadOnlyComposable
fun CalmShape(size: Dp): Shape =
    if (LocalMeridian.current.nitro) CutCornerShape(topStart = size * CUT, bottomEnd = size * CUT) else RoundedCornerShape(size)

@Composable @ReadOnlyComposable
fun CalmShape(percent: Int): Shape =
    if (LocalMeridian.current.nitro) CutCornerShape(topStartPercent = (percent * CUT).toInt(), bottomEndPercent = (percent * CUT).toInt())
    else RoundedCornerShape(percent)

@Composable @ReadOnlyComposable
fun CalmShape(topStart: Dp = 0.dp, topEnd: Dp = 0.dp, bottomEnd: Dp = 0.dp, bottomStart: Dp = 0.dp): Shape =
    if (LocalMeridian.current.nitro) CutCornerShape(topStart * CUT, topEnd * CUT, bottomEnd * CUT, bottomStart * CUT)
    else RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)

/**
 * The camera's tilt while following the car: Nitro's chase-cam leans right back (MapLibre's 60° limit) when it's on;
 * otherwise [usual].
 */
@Composable @ReadOnlyComposable
fun followTilt(usual: Double): Double =
    if (LocalMeridian.current.nitro && LocalThemeChoices.current.chaseCam) CHASE_TILT else usual

private const val CHASE_TILT = 60.0

/** How deep Nitro's cut is, against the radius it replaces. */
private const val CUT = 0.7f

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

fun meridianType(c: MeridianColors): MeridianType = if (c.nitro) nitroType(c) else MeridianType(
    title = TextStyle(fontFamily = Inter.meridianDisplay, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 31.sp,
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

/** Nitro's type scale: condensed italic capitals for titles and buttons, upright condensed caps for labels, Inter for reading. */
private fun nitroType(c: MeridianColors) = MeridianType(
    title = TextStyle(fontFamily = NitroFont.display, fontWeight = FontWeight.Black, fontSize = 32.sp, lineHeight = 34.sp,
        letterSpacing = 0.005.em, color = c.ink),
    body = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp, color = c.ink),
    search = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp, color = c.ink2),
    chip = TextStyle(fontFamily = NitroFont.caps, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 18.sp,
        letterSpacing = 0.06.em, color = c.ink),
    small = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp, color = c.ink2),
    eyebrow = TextStyle(fontFamily = NitroFont.caps, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, lineHeight = 15.sp,
        letterSpacing = 0.2.em, color = c.ink2),
    button = TextStyle(fontFamily = NitroFont.display, fontWeight = FontWeight.Black, fontSize = 19.sp, lineHeight = 22.sp,
        letterSpacing = 0.06.em, color = c.accentInk),
    fine = TextStyle(fontFamily = Inter.text, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 13.sp, color = c.ink2),
)

val LocalMeridian = staticCompositionLocalOf { MeridianNight }
/** The look switches, for screens that act on them (the chase camera). */
val LocalThemeChoices = staticCompositionLocalOf { ThemeChoices() }
val LocalMeridianType = staticCompositionLocalOf { meridianType(MeridianNight) }

object M {
    val colors: MeridianColors @Composable get() = LocalMeridian.current
    val type: MeridianType @Composable get() = LocalMeridianType.current
}

/** The chosen look ([ThemeSettings]): Nitro, or Meridian following the phone's dark/light setting. */
@Composable
fun CalmTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val choices by remember { ThemeSettings.get(context) }.choices.collectAsState()
    val c = paletteFor(choices, isSystemInDarkTheme())
    val dark = c.dark
    val activity = LocalContext.current as? Activity
    SideEffect {
        // Edge to edge; status and navigation bar icons follow the app's appearance.
        (activity as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
            navigationBarStyle = if (dark) SystemBarStyle.dark(0x00000000) else SystemBarStyle.light(0x00000000, 0x00000000),
        )
        activity?.window?.decorView?.setBackgroundColor(c.background.toArgb())
    }
    CompositionLocalProvider(LocalThemeChoices provides choices) { MeridianPalette(c, content) }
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
