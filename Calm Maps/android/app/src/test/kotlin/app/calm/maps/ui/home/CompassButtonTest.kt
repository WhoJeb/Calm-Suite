package app.calm.maps.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassButtonTest {
    @Test
    fun `north-up and tiny drifts either side of north don't show the compass`() {
        for (b in listOf(0.0, 0.4, -0.4, 359.6, 360.0, -360.0)) assertFalse("$b", isRotated(b))
    }

    @Test
    fun `a turned map shows it, whichever way it's turned`() {
        for (b in listOf(1.0, 45.0, 180.0, -90.0, 358.5, 725.0)) assertTrue("$b", isRotated(b))
    }
}
