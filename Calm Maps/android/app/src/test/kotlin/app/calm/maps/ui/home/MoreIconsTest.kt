package app.calm.maps.ui.home

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import app.calm.maps.ui.theme.CalmIcons
import org.junit.Assert.assertTrue
import org.junit.Test

class MoreIconsTest {
    private fun icons(owner: Any): List<ImageVector> =
        owner::class.java.declaredMethods.filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == ImageVector::class.java }
            .map { it.invoke(owner) as ImageVector }

    @Test
    fun `every icon's paths parse`() {
        val all = icons(CalmIcons) + icons(MoreIcons)
        assertTrue(all.size >= 45)
        for (icon in all) {
            val paths = (0 until icon.root.size).map { icon.root[it] }.filterIsInstance<VectorPath>()
            assertTrue(paths.isNotEmpty())
            for (p in paths) assertTrue(p.pathData.isNotEmpty())
        }
    }
}
