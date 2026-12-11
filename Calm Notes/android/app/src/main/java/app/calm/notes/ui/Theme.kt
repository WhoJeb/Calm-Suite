package app.calm.notes.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.notes.R

/*
 * The Switchboard look (spec §13, design/tokens.json "switchboard"):
 * warm sand paper by day, Instrument's black anodised by night (the phone's
 * dark mode decides). Geist Sans for UI and body text, Geist Mono for numbers,
 * dates, the block-type marks and the toolbar. Signal orange ONLY for what is
 * live: the focused block, a sync in flight. Selection is inverted ink.
 *
 * Paper (the suite's original look) stays selectable in Settings, as in the
 * other Calm apps.
 */

@Immutable
data class NotesColors(
    val name: String,
    val dark: Boolean,
    /** The page behind everything (sand). */
    val background: Color,
    /** Bars: the toolbar above the keyboard, board column heads. */
    val band: Color,
    /** Where text is written (lighter sand). */
    val surface: Color,
    val ink: Color,
    val ink2: Color,
    /** Faint ink: gutter marks, placeholders. */
    val ink3: Color,
    val hairline: Color,
    /** Even fainter rules between list rows. */
    val hairline2: Color,
    /** Signal orange: ONLY for live things. */
    val accent: Color,
    val accentStrong: Color,
    /** Status chip washes (mockup t-doing / t-todo / t-done / t-blue). */
    val washDoing: Color,
    val washTodo: Color,
    val washDone: Color,
    val washBlue: Color,
)

val SwitchboardDay = NotesColors(
    name = "switchboard", dark = false,
    background = Color(0xFFEFE9DF), band = Color(0xFFE5DDD0), surface = Color(0xFFF7F3EB),
    ink = Color(0xFF1A1A1A), ink2 = Color(0xFF5E584D), ink3 = Color(0x661A1610),
    hairline = Color(0xFFD3C9B6), hairline2 = Color(0x123C2D14),
    accent = Color(0xFFFF5A1F), accentStrong = Color(0xFFC93D08),
    washDoing = Color(0x26FF5A1F), washTodo = Color(0x123C2D14), washDone = Color(0x262F7A55), washBlue = Color(0x243D5A99),
)

/** Instrument's night values (spec §13: night = Instrument's night). */
val SwitchboardNight = NotesColors(
    name = "switchboard", dark = true,
    background = Color(0xFF0D0E0F), band = Color(0xFF121314), surface = Color(0xFF16181A),
    ink = Color(0xFFECEDEA), ink2 = Color(0xFF9A9EA3), ink3 = Color(0x57ECEDEA),
    hairline = Color(0xFF26292C), hairline2 = Color(0x0FECEDEA),
    accent = Color(0xFFFF6A2E), accentStrong = Color(0xFFFF7A45),
    washDoing = Color(0x2EFF6A2E), washTodo = Color(0x12ECEDEA), washDone = Color(0x297CC49A), washBlue = Color(0x298FA8E0),
)

val PaperDay = SwitchboardDay.copy(
    name = "paper", surface = Color(0xFFEFE9DF), accent = Color(0xFFC2410C), accentStrong = Color(0xFFC2410C),
)

val PaperNight = SwitchboardNight.copy(
    name = "paper", background = Color(0xFF1B1916), band = Color(0xFF23201C), surface = Color(0xFF1B1916),
    ink = Color(0xFFE6DFD0), ink2 = Color(0xFFA39B8B), ink3 = Color(0x57E6DFD0), hairline = Color(0xFF3A362F),
    accent = Color(0xFFE0A458), accentStrong = Color(0xFFE0A458),
)

object NotesFonts {
    val sans = FontFamily(
        Font(R.font.geist_400, FontWeight.Normal),
        Font(R.font.geist_500, FontWeight.Medium),
        Font(R.font.geist_600, FontWeight.SemiBold),
    )
    val mono = FontFamily(
        Font(R.font.geist_mono_400, FontWeight.Normal),
        Font(R.font.geist_mono_500, FontWeight.Medium),
    )
}

/** Type scale, from the phone mockup (switchboard-phone.html). */
@Immutable
data class NotesType(
    val pageTitle: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.02).em),
    val heading: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp, letterSpacing = (-0.01).em),
    val body: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 16.sp, lineHeight = 25.sp),
    val row: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 14.5.sp, lineHeight = 20.sp),
    val ui: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 15.sp, lineHeight = 20.sp),
    val small: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 13.sp, lineHeight = 18.sp),
    val label: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.07.em),
    val mono: TextStyle = TextStyle(fontFamily = NotesFonts.mono, fontSize = 12.sp, lineHeight = 16.sp),
    val monoSmall: TextStyle = TextStyle(fontFamily = NotesFonts.mono, fontSize = 11.sp, lineHeight = 14.sp),
    val chip: TextStyle = TextStyle(fontFamily = NotesFonts.mono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 14.sp),
    val toolbar: TextStyle = TextStyle(fontFamily = NotesFonts.mono, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 18.sp),
)

val LocalNotesColors = staticCompositionLocalOf { SwitchboardDay }
val LocalNotesType = staticCompositionLocalOf { NotesType() }

/** Short access in composables: `Calm.colors.ink`, `Calm.type.body`. */
object Calm {
    val colors: NotesColors @Composable get() = LocalNotesColors.current
    val type: NotesType @Composable get() = LocalNotesType.current
}

/** Which colours to use: theme name from Settings ("switchboard" default, or "paper") and the phone's dark mode. */
fun colorsFor(theme: String?, dark: Boolean): NotesColors = when (theme) {
    "paper" -> if (dark) PaperNight else PaperDay
    else -> if (dark) SwitchboardNight else SwitchboardDay
}

@Composable
fun NotesTheme(theme: String? = null, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = colorsFor(theme, dark)
    // Material components (text fields, menus) pick up the same colours.
    val scheme = if (dark) darkColorScheme(
        primary = c.ink, onPrimary = c.surface, background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.band, onSurfaceVariant = c.ink2, outline = c.hairline, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
    ) else lightColorScheme(
        primary = c.ink, onPrimary = c.surface, background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.band, onSurfaceVariant = c.ink2, outline = c.hairline, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalNotesColors provides c, LocalNotesType provides NotesType(), content = content)
    }
}

/** The suite tint names (spec §4 option colours) as chip washes. */
fun tintWash(colour: String?, c: NotesColors): Color {
    val base = when (colour) {
        "red" -> Color(0xFFC0392B); "orange" -> Color(0xFFFF5A1F); "yellow" -> Color(0xFFD4A017)
        "green" -> Color(0xFF2F7A55); "blue" -> Color(0xFF3D5A99); "purple" -> Color(0xFF8A4FB8)
        "brown" -> Color(0xFF8B5E3C)
        else -> return c.washTodo
    }
    return base.copy(alpha = if (c.dark) 0.20f else 0.15f)
}
