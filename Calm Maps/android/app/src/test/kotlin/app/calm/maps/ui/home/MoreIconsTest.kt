package app.calm.maps.ui.home

import androidx.compose.ui.graphics.vector.VectorPath
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreIconsTest {
    @Test
    fun `every icon's paths parse`() {
        val icons = MoreIcons::class.java.declaredMethods.filter { it.name.startsWith("get") && it.parameterCount == 0 }
            .map { it.invoke(MoreIcons) as androidx.compose.ui.graphics.vector.ImageVector }
        assertTrue(icons.size >= 20)
        for (icon in icons) {
            val paths = (0 until icon.root.size).map { icon.root[it] }.filterIsInstance<VectorPath>()
            assertTrue(paths.isNotEmpty())
            for (p in paths) assertTrue(p.pathData.isNotEmpty())
        }
    }
}
