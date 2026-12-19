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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.notes.R

/*
 * Meridian, the look of every Calm app (design/tokens.json → themes.meridian;
 * the same values as Calm Calendar's ui/Theme.kt). Deep navy by night, warm
 * off-white by day (the phone's dark mode decides). Inter only: a 900-weight
 * page title under a letter-spaced caps eyebrow. Peach is for the primary
 * action, the active tab / view and checked things, always with dark ink on
 * it; teal only for "synced". Status pills are filled in the Meridian swatches
 * with dark ink; other properties are outlined pills.
 */

@Immutable
data class NotesColors(
    val dark: Boolean,
    /** The ground behind everything. */
    val background: Color,
    /** Bands one step off the ground (the bottom bar's line, sheets' backdrop). */
    val band: Color,
    /** Raised surfaces: cards, sheets, chips' fills, the keyboard toolbar, fields. */
    val surface: Color,
    val ink: Color,
    val ink2: Color,
    /** Faint ink: placeholders, disabled glyphs. */
    val ink3: Color,
    val hairline: Color,
    /** Fainter rules between list rows. */
    val hairline2: Color,
    /** Peach: primary actions, the active tab, checked things. */
    val accent: Color,
    /** Ink on peach. */
    val accentInk: Color,
    /** Peach as text on the ground (deeper by day so it reads). */
    val accentText: Color,
    /** The active segment / view chip's tint. */
    val segmentActive: Color,
    /** Teal: "synced", the only other signal colour. */
    val now: Color,
    /** Overdue dates, destructive actions. */
    val danger: Color,
    /** The neutral pill (a status in the "to do" group, an uncoloured option). */
    val neutralPill: Color,
)

val MeridianNight = NotesColors(
    dark = true,
    background = Color(0xFF0B1420), band = Color(0xFF0E1826), surface = Color(0xFF172435),
    ink = Color(0xFFF3F0EC), ink2 = Color(0xFF8B96A4), ink3 = Color(0xFF5C6878),
    hairline = Color(0xFF293A4B), hairline2 = Color(0xFF1A2737),
    accent = Color(0xFFFFB99F), accentInk = Color(0xFF2A1A14), accentText = Color(0xFFFFB99F),
    segmentActive = Color(0xFF473D3F), now = Color(0xFF9DDCDE), danger = Color(0xFFE5788F),
    neutralPill = Color(0xFF293A4B),
)

val MeridianDay = NotesColors(
    dark = false,
    background = Color(0xFFF6F3EE), band = Color(0xFFEDE8E0), surface = Color(0xFFFFFFFF),
    ink = Color(0xFF0B1420), ink2 = Color(0xFF556171), ink3 = Color(0xFF8A93A0),
    hairline = Color(0xFFDCD5CA), hairline2 = Color(0xFFE8E2D8),
    accent = Color(0xFFFFB99F), accentInk = Color(0xFF2A1A14), accentText = Color(0xFFB4532F),
    segmentActive = Color(0xFFFBE3D9), now = Color(0xFF2A8F95), danger = Color(0xFFB8324F),
    neutralPill = Color(0xFFE3DDD3),
)

/** The twelve Meridian swatches (design/tokens.json → meridian.palette), in token order. */
object Swatch {
    val rose = Color(0xFFD9607F)
    val blue = Color(0xFF3D8BD8)
    val green = Color(0xFF27916D)
    val violet = Color(0xFFB36AD6)
    val terracotta = Color(0xFFCF6A50)
    val ochre = Color(0xFFB87A22)
    val teal = Color(0xFF2A9199)
    val periwinkle = Color(0xFF7B7FE0)
    val olive = Color(0xFF7E8A2E)
    val orange = Color(0xFFC77443)
    val leaf = Color(0xFF5E9E48)
    val grey = Color(0xFF7C8591)
    val all = listOf(rose, blue, green, violet, terracotta, ochre, teal, periwinkle, olive, orange, leaf, grey)
    /** Ink on a swatch-filled pill. */
    val ink = Color(0xFF10161F)
}

/** A select option's colour name (spec §4: the suite's tint names) as a Meridian swatch; null when it has none. */
fun swatchForName(colour: String?): Color? = when (colour) {
    "grey", "gray", "default" -> Swatch.grey
    "brown" -> Swatch.orange
    "orange" -> Swatch.terracotta
    "yellow" -> Swatch.ochre
    "green" -> Swatch.green
    "blue" -> Swatch.blue
    "purple" -> Swatch.violet
    "red", "pink" -> Swatch.rose
    "teal" -> Swatch.teal
    else -> null
}

/** A stable swatch for something without a colour of its own (a page, a database): hashed from its id. */
fun swatchForId(id: String): Color = Swatch.all[Math.floorMod(id.hashCode(), Swatch.all.size)]

/** Dark ink on light-enough fills (all the swatches and peach), white on very dark ones. */
fun inkOn(fill: Color): Color = if (fill.luminance() < 0.12f) Color.White else Swatch.ink

@OptIn(ExperimentalTextApi::class)
object NotesFonts {
    private fun f(w: Int, opsz: Float) = Font(
        R.font.inter, FontWeight(w),
        variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("opsz", opsz)),
    )
    /** Text sizes (optical size 14). */
    val sans = FontFamily(f(400, 14f), f(500, 14f), f(600, 14f), f(700, 14f), f(800, 14f), f(900, 14f))
    /** Big titles (optical size 32: tighter at display sizes). */
    val display = FontFamily(f(700, 32f), f(800, 32f), f(900, 32f))
}

private const val TNUM = "tnum"

/** Type scale, from the phone mockup (.scratch/suite-meridian/mockups/03-notes-android.html). */
@Immutable
data class NotesType(
    /** The 900-weight screen title ("Notes", "Tasks"). */
    val display: TextStyle = TextStyle(fontFamily = NotesFonts.display, fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-0.03).em),
    /** Smaller titles (Settings, Trash, capture). */
    val pageTitle: TextStyle = TextStyle(fontFamily = NotesFonts.display, fontWeight = FontWeight.Black, fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.03).em),
    val heading: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.01).em),
    val body: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 16.sp, lineHeight = 25.sp),
    /** A list row's title. */
    val row: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp),
    val ui: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    val small: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 13.sp, lineHeight = 18.sp),
    /** Letter-spaced caps ("SAT 19 DEC", "RECENT"). */
    val eyebrow: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.24.em),
    val label: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, lineHeight = 16.sp, letterSpacing = 0.22.em),
    /** Numbers and times (tabular Inter, no monospace face in Meridian). */
    val mono: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 13.sp, lineHeight = 17.sp, fontFeatureSettings = TNUM),
    val monoSmall: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = TNUM),
    /** Text in a pill or chip. */
    val chip: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp),
    val pill: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 16.sp),
    /** The keyboard toolbar's glyphs. */
    val toolbar: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp),
    /** The bottom bar's labels. */
    val nav: TextStyle = TextStyle(fontFamily = NotesFonts.sans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, lineHeight = 16.sp),
)

val LocalNotesColors = staticCompositionLocalOf { MeridianDay }
val LocalNotesType = staticCompositionLocalOf { NotesType() }

/** Short access in composables: `Calm.colors.ink`, `Calm.type.body`. */
object Calm {
    val colors: NotesColors @Composable get() = LocalNotesColors.current
    val type: NotesType @Composable get() = LocalNotesType.current
}

/** Meridian is the only look; light or dark follows the phone. */
@Composable
fun NotesTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) MeridianNight else MeridianDay
    // Material components (text fields, menus, sheets) pick up the same colours and Inter.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.accentInk, primaryContainer = c.segmentActive, onPrimaryContainer = c.ink,
        secondary = c.accent, onSecondary = c.accentInk, secondaryContainer = c.segmentActive, onSecondaryContainer = c.ink,
        background = c.background, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surface, onSurfaceVariant = c.ink2, surfaceTint = Color.Transparent,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface, surfaceContainerHighest = c.hairline,
        surfaceContainerLow = c.surface, surfaceContainerLowest = c.background,
        outline = c.hairline, outlineVariant = c.hairline, error = c.danger, scrim = Color.Black,
    )
    val typography = MaterialTheme.typography.let { t ->
        fun TextStyle.inter() = copy(fontFamily = NotesFonts.sans)
        t.copy(
            bodyLarge = t.bodyLarge.inter(), bodyMedium = t.bodyMedium.inter(), bodySmall = t.bodySmall.inter(),
            labelLarge = t.labelLarge.inter(), labelMedium = t.labelMedium.inter(), labelSmall = t.labelSmall.inter(),
            titleLarge = t.titleLarge.inter(), titleMedium = t.titleMedium.inter(), titleSmall = t.titleSmall.inter(),
        )
    }
    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(LocalNotesColors provides c, LocalNotesType provides NotesType(), content = content)
    }
}
