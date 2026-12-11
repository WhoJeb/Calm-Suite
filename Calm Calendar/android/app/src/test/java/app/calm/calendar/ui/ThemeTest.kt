package app.calm.calendar.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.calm.calendar.core.Sky
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun daylightIsTheDefaultAndUnknownKeysFallBackToIt() {
        assertEquals(ThemeChoice.DAYLIGHT, ThemeChoice.DEFAULT)
        assertEquals(ThemeChoice.DAYLIGHT, ThemeChoice.fromKey(null))
        assertEquals(ThemeChoice.DAYLIGHT, ThemeChoice.fromKey("NEON"))
        assertEquals(ThemeChoice.PAPER, ThemeChoice.fromKey("PAPER"))
    }

    @Test fun paperKeepsItsLook() {
        // Paper never opted into any Daylight-era feature.
        for (c in listOf(PaperOnSand, WarmNight)) {
            assertEquals(false, c.cards)
            assertEquals(null, c.todayFill)
            assertEquals(null, c.sky)
            assertEquals(false, c.colouredGlyphs)
            assertEquals(c.background, c.surface)
            assertEquals(c.band, c.eventFill)
            assertEquals(0f, c.radius.value)
        }
        assertEquals(Color(0xFFEFE9DF), PaperOnSand.background)
        assertEquals(Color(0xFFC2410C), PaperOnSand.accent)
    }

    @Test fun legibleNudgesDarkCalendarColoursOnNight() {
        val bg = DaylightNight.background
        val muted = Color(0xFF5E584D) // the seed's "Personal" colour
        val out = legible(muted, bg, DaylightNight.ink)
        assertNotEquals(muted, out)
        val ratio = (maxOf(out.luminance(), bg.luminance()) + 0.05f) / (minOf(out.luminance(), bg.luminance()) + 0.05f)
        assertTrue("contrast $ratio", ratio >= 3f)
        // Already legible colours are left alone.
        assertEquals(Color(0xFFE0805A), legible(Color(0xFFE0805A), bg, DaylightNight.ink))
    }

    @Test fun skyBrushesOnlyForDaylight() {
        val stops = Sky.stops(360.0, 1200.0)
        assertEquals(null, PaperOnSand.skyBrush(stops))
        assertEquals(null, PaperOnSand.skyStripBrush(stops))
        assertTrue(DaylightDay.skyBrush(stops) != null && DaylightNight.skyStripBrush(stops) != null)
    }
}
