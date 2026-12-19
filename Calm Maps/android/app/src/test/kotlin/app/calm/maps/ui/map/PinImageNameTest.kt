package app.calm.maps.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinImageNameTest {
    @Test
    fun `one colour keeps the old name`() {
        assertEquals("calm-pin-E8A0B4-heart", PinImageName.of(listOf("#e8a0b4"), PinIcon.HEART))
    }

    @Test
    fun `several colours join in order and read back`() {
        val name = PinImageName.of(listOf("#E8A0B4", "#8FB5E8", "#9DD4A8"), PinIcon.CUP)
        assertEquals("calm-pin-E8A0B4_8FB5E8_9DD4A8-cup", name)
        assertEquals(listOf("E8A0B4", "8FB5E8", "9DD4A8") to "cup", PinImageName.parse(name))
    }

    @Test
    fun `more than four colours keep the first four`() {
        val name = PinImageName.of(List(6) { "#00000$it" }, PinIcon.DOT)
        assertEquals(4, PinImageName.parse(name)!!.first.size)
    }

    @Test
    fun `other images aren't pins`() {
        assertNull(PinImageName.parse("calm-pin-dropped"))
        assertNull(PinImageName.parse("poi-cafe"))
    }
}
