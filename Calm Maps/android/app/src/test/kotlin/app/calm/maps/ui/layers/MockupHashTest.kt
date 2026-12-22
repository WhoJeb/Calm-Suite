package app.calm.maps.ui.layers

import org.junit.Assert.assertEquals
import org.junit.Test

class MockupHashTest {
    /** Values from `hash()` in mockups.html, run in a browser, so the satellite thumbnail draws the same picture. */
    @Test
    fun `matches the mockup's hash`() {
        assertEquals(listOf(48, 76, 58, 52, 62), listOf(mockupHash(34, 34), mockupHash(40, 40), mockupHash(55, 53), mockupHash(0, 7), mockupHash(899, 29)))
    }
}
