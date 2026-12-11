package app.calm.calendar.ui

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.calendar.R
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.Sky
import app.calm.calendar.core.SkyPhase
import app.calm.calendar.core.SkyStop

/** Colours of the sky per phase, for one theme in one mode. */
@Immutable
data class SkyPalette(
    val night: Color,
    val dawn: Color,
    val day: Color,
    val golden: Color,
    val dusk: Color,
) {
    fun of(p: SkyPhase) = when (p) {
        SkyPhase.NIGHT -> night; SkyPhase.DAWN -> dawn; SkyPhase.DAY -> day; SkyPhase.GOLDEN -> golden; SkyPhase.DUSK -> dusk
    }
}

/**
 * A theme in one mode (day or night). Paper's values are the defaults of the Daylight-era
 * fields, so Paper renders exactly as before: flat, square, ink glyphs, a ring for today.
 * See design/tokens.json.
 */
@Immutable
data class CalmColors(
    val background: Color,
    val band: Color,
    val ink: Color,
    val ink2: Color,
    val hairline: Color,
    /** ONLY for today's marker and the current-time line. */
    val accent: Color,
    /** The accent when it is text (the "now" time): stronger where the accent alone is too light to read. */
    val accentText: Color = accent,
    /** Raised surfaces: dialogs, menus. */
    val surface: Color = background,
    /** Hour lines in the day timeline. */
    val gridLine: Color = hairline,
    /** Events drawn as rounded, frosted cards (Daylight) rather than flat paper lines. */
    val cards: Boolean = false,
    val eventFill: Color = band,
    val eventBorder: Color = Color.Transparent,
    /** Today as a filled disc; null = Paper's accent ring. */
    val todayFill: Color? = null,
    val todayInk: Color = ink,
    /** Calendar glyphs in the calendar's colour (kept legible); false = ink, as on Paper. */
    val colouredGlyphs: Boolean = false,
    /** The sky behind the day timeline (subtle) and in its strip (vivid ramp, night → day). Null = no sky. */
    val sky: SkyPalette? = null,
    val skyStrip: List<Color> = emptyList(),
    /** Small radius (chips, timeline blocks) and large radius (cards, dialogs). 0 = square paper. */
    val radius: Dp = 0.dp,
    val radiusLarge: Dp = 0.dp,
    val display: FontFamily = CalmFonts.literata,
    /** Weight of the big titles (Manrope is set bolder than Literata). */
    val titleWeight: FontWeight? = null,
    val titleTracking: Float = 0f,
) {
    val shape: Shape get() = RoundedCornerShape(radius)
    val shapeLarge: Shape get() = RoundedCornerShape(radiusLarge)
}

val PaperOnSand = CalmColors(
    background = Color(0xFFEFE9DF), band = Color(0xFFE5DDD0), ink = Color(0xFF1A1A1A),
    ink2 = Color(0xFF5E584D), hairline = Color(0xFFD3C9B6), accent = Color(0xFFC2410C),
)

val WarmNight = CalmColors(
    background = Color(0xFF1B1916), band = Color(0xFF23201C), ink = Color(0xFFE6DFD0),
    ink2 = Color(0xFFA39B8B), hairline = Color(0xFF3A362F), accent = Color(0xFFE0A458),
)

/** The vivid sky ramp for the day timeline's strip, night → day (same in both modes, as in the mockup). */
private val DaylightStrip = listOf(
    Color(0xFF1E2547), // night
    Color(0xFF343C6E), // blue hour
    Color(0xFF6C5A93), // dusk violet
    Color(0xFFC9707B), // rose (dawn / late golden)
    Color(0xFFF2A541), // golden
    Color(0xFFF6E2BC), // warm day
    Color(0xFFF6EBD3), // day
)

val DaylightDay = CalmColors(
    background = Color(0xFFF7F5F0), band = Color(0xFFEFECE5), ink = Color(0xFF1C2230),
    ink2 = Color(0xFF555C6E), hairline = Color(0xFFDCD8CE), accent = Color(0xFFE58A1F),
    accentText = Color(0xFFB85F0A), surface = Color(0xFFFFFFFF), gridLine = Color(0x141C2230),
    cards = true, eventFill = Color(0xD1FFFFFF), eventBorder = Color(0x1A1C2230),
    todayFill = Color(0xFFF2A541), todayInk = Color(0xFF1C2230), colouredGlyphs = true,
    sky = SkyPalette(
        night = Color(0xFFC3C9DF), dawn = Color(0xFFF3D9C3), day = Color(0xFFFAF8F3),
        golden = Color(0xFFF7E6C9), dusk = Color(0xFFE5D3DA),
    ),
    skyStrip = DaylightStrip, radius = 8.dp, radiusLarge = 14.dp,
    display = CalmFonts.manrope, titleWeight = FontWeight.Bold, titleTracking = -0.02f,
)

val DaylightNight = CalmColors(
    background = Color(0xFF10131F), band = Color(0xFF151A2A), ink = Color(0xFFE8E6F0),
    ink2 = Color(0xFFA3A8BC), hairline = Color(0xFF2A3046), accent = Color(0xFFF2A541),
    accentText = Color(0xFFF2A541), surface = Color(0xFF1A1F30), gridLine = Color(0x12E8E6F0),
    cards = true, eventFill = Color(0xCC282E46), eventBorder = Color(0x14E8E6F0),
    todayFill = Color(0xFFF2A541), todayInk = Color(0xFF10131F), colouredGlyphs = true,
    sky = SkyPalette(
        night = Color(0xFF10131F), dawn = Color(0xFF2A2233), day = Color(0xFF1D2236),
        golden = Color(0xFF2B2430), dusk = Color(0xFF211E33),
    ),
    skyStrip = DaylightStrip, radius = 8.dp, radiusLarge = 14.dp,
    display = CalmFonts.manrope, titleWeight = FontWeight.Bold, titleTracking = -0.02f,
)

/** The themes on offer in Settings. Add a theme by adding an entry (and its two palettes). */
enum class ThemeChoice(val label: String, val light: CalmColors, val dark: CalmColors) {
    DAYLIGHT("Daylight", DaylightDay, DaylightNight),
    PAPER("Paper", PaperOnSand, WarmNight);

    companion object {
        val DEFAULT = DAYLIGHT
        fun fromKey(key: String?) = entries.firstOrNull { it.name == key } ?: DEFAULT
    }
}

/** The chosen theme, persisted in the app's "ui" preferences (local to this phone, not synced). */
@Stable
class ThemeSetting(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    var choice by mutableStateOf(ThemeChoice.fromKey(prefs.getString(KEY, null)))
        private set

    fun set(c: ThemeChoice) {
        choice = c
        prefs.edit().putString(KEY, c.name).apply()
    }

    private companion object { const val KEY = "theme" }
}

val LocalThemeSetting = staticCompositionLocalOf<ThemeSetting?> { null }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
object CalmFonts {
    val literata = FontFamily(
        Font(R.font.literata, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
        Font(R.font.literata, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
        Font(R.font.literata, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    )
    val manrope = FontFamily(
        Font(R.font.manrope, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
        Font(R.font.manrope, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
        Font(R.font.manrope, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
        Font(R.font.manrope, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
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
    title = TextStyle(
        fontFamily = c.display, fontSize = 30.sp, lineHeight = 36.sp, color = c.ink, fontWeight = c.titleWeight,
        letterSpacing = if (c.titleTracking != 0f) c.titleTracking.em else androidx.compose.ui.unit.TextUnit.Unspecified,
    ),
    section = TextStyle(fontFamily = c.display, fontSize = 20.sp, lineHeight = 26.sp, color = c.ink,
        fontWeight = if (c.titleWeight != null) FontWeight.SemiBold else FontWeight.Medium),
    date = TextStyle(fontFamily = c.display, fontSize = 18.sp, lineHeight = 24.sp, color = c.ink,
        fontWeight = if (c.titleWeight != null) FontWeight.SemiBold else null),
    body = TextStyle(fontFamily = CalmFonts.body, fontSize = 18.sp, lineHeight = 26.sp, color = c.ink),
    line = TextStyle(fontFamily = CalmFonts.body, fontSize = 16.sp, lineHeight = 22.sp, color = c.ink),
    small = TextStyle(fontFamily = CalmFonts.body, fontSize = 15.sp, lineHeight = 20.sp, color = c.ink2),
    caption = TextStyle(fontFamily = CalmFonts.body, fontSize = 13.sp, lineHeight = 17.sp, color = c.ink2),
)

val LocalCalm = staticCompositionLocalOf { DaylightDay }
val LocalCalmType = staticCompositionLocalOf { calmType(DaylightDay) }

object Calm {
    val colors: CalmColors @Composable get() = LocalCalm.current
    val type: CalmType @Composable get() = LocalCalmType.current
}

// ---------------------------------------------------------------------------
// Colour helpers
// ---------------------------------------------------------------------------

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return maxOf(la, lb) / minOf(la, lb)
}

/** [fg] nudged toward [ink] until it reaches [min]:1 contrast on [bg] (WCAG non-text contrast is 3:1). */
fun legible(fg: Color, bg: Color, ink: Color, min: Float = 3f): Color {
    var t = 0f
    var c = fg
    while (contrast(c, bg) < min && t < 1f) { t += 0.1f; c = lerp(fg, ink, t) }
    return c
}

fun parseColour(hex: String?): Color? = hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }

/** The colour a calendar's glyph is drawn in under the current theme. */
fun CalmColors.glyphColour(cal: Calendar?): Color {
    if (!colouredGlyphs) return ink
    val raw = parseColour(cal?.colour) ?: return ink
    return legible(raw, if (cards) lerp(background, eventFill.copy(alpha = 1f), eventFill.alpha) else background, ink)
}

/** Subtle sky behind the day timeline, top (00:00) to bottom (24:00). */
fun CalmColors.skyBrush(stops: List<SkyStop>): Brush? {
    val p = sky ?: return null
    return Brush.verticalGradient(colorStops = clip(stops.map { it.minute to p.of(it.phase) }))
}

/** The vivid strip: walks the ramp between phases so dusk passes through gold, rose and violet. */
fun CalmColors.skyStripBrush(stops: List<SkyStop>): Brush? {
    if (skyStrip.size < 7) return null
    fun idx(p: SkyPhase) = when (p) { SkyPhase.NIGHT -> 0; SkyPhase.DUSK -> 2; SkyPhase.DAWN -> 3; SkyPhase.GOLDEN -> 4; SkyPhase.DAY -> 6 }
    val out = ArrayList<Pair<Double, Color>>()
    for ((i, s) in stops.withIndex()) {
        if (i > 0) {
            val a = stops[i - 1]
            val ia = idx(a.phase); val ib = idx(s.phase)
            val n = kotlin.math.abs(ib - ia)
            for (k in 1 until n) {
                val j = ia + k * Integer.signum(ib - ia)
                out += (a.minute + (s.minute - a.minute) * k / n) to skyStrip[j]
            }
        }
        out += s.minute to skyStrip[idx(s.phase)]
    }
    return Brush.verticalGradient(colorStops = clip(out))
}

/** Gradient stops over minutes (any range) → colour stops over 0..1 for 00:00..24:00. */
private fun clip(stops: List<Pair<Double, Color>>): Array<Pair<Float, Color>> {
    fun colourAt(m: Double): Color {
        if (m <= stops.first().first) return stops.first().second
        for (i in 1 until stops.size) {
            val (am, ac) = stops[i - 1]; val (bm, bc) = stops[i]
            if (m <= bm) return if (bm - am <= 0) bc else lerp(ac, bc, ((m - am) / (bm - am)).toFloat())
        }
        return stops.last().second
    }
    val inner = stops.filter { it.first > 0 && it.first < Sky.DAY_MINUTES }
        .map { (it.first / Sky.DAY_MINUTES).toFloat() to it.second }
    return (listOf(0f to colourAt(0.0)) + inner + listOf(1f to colourAt(Sky.DAY_MINUTES))).toTypedArray()
}

// ---------------------------------------------------------------------------

@Composable
fun CalmTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val setting = remember { ThemeSetting(ctx) }
    val dark = isSystemInDarkTheme()
    CalmPalette(if (dark) setting.choice.dark else setting.choice.light, dark, setting, content)
}

/** Provides one palette (and the Material base mapped onto it); also for previews and screenshots. */
@Composable
fun CalmPalette(c: CalmColors, dark: Boolean, setting: ThemeSetting? = null, content: @Composable () -> Unit) {
    // Material is only a base: every role maps onto the calm palette, no tints, no accent.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.ink, onPrimary = c.background, primaryContainer = c.band, onPrimaryContainer = c.ink,
        secondary = c.ink2, onSecondary = c.background, secondaryContainer = c.band, onSecondaryContainer = c.ink,
        tertiary = c.ink2, onTertiary = c.background, tertiaryContainer = c.band, onTertiaryContainer = c.ink,
        background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.band, onSurfaceVariant = c.ink2, surfaceTint = c.surface,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.band,
        surfaceContainerLow = c.surface, surfaceContainerLowest = c.surface,
        outline = c.hairline, outlineVariant = c.hairline,
    )
    CompositionLocalProvider(LocalCalm provides c, LocalCalmType provides calmType(c), LocalThemeSetting provides setting) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
