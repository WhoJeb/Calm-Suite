package app.calm.maps.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.ceil

/**
 * The "you are here" marker's images, drawn from the mockups' `me()` and navigation puck (`#locHalo`, `#cone`):
 *
 * - [DOT]: a teal dot with a light ring in a soft teal halo (mockups 01, 04, 07, 08 at their 0.65 map scale);
 * - [DOT_HEADING]: the same with the pale heading cone pointing up, rotated on the map to the phone's heading;
 * - [ARROW]: the driving puck of mockup 06, a teal arrow with a dark outline in a wider halo, pointing up.
 *
 * Sizes are dp; bitmaps are drawn at the screen's density.
 */
internal class LocationMarker(
    private val density: Float,
    /** The look's "you are here" colour (the style's `teal`: Meridian teal, Nitro's neon). */
    private val tealColour: Int = TEAL,
    /** The arrow's outline: the look's background. */
    private val outline: Int = BG,
) {
    fun draw(id: String): Bitmap? = when (id) {
        DOT -> dot(cone = false)
        DOT_HEADING -> dot(cone = true)
        ARROW -> arrow()
        else -> null
    }

    /** Halo r 46, cone to 44 up and ±20 wide, dot r 11 with a 3.5 ring: the mockup's px at its 0.65 map scale. */
    private fun dot(cone: Boolean): Bitmap {
        val k = 0.65f
        val halo = 46f * k
        return canvas(halo) { c, cx, cy, d ->
            c.drawCircle(cx, cy, halo * d, haloPaint(cx, cy, halo * d))
            if (cone) {
                val path = Path().apply {
                    moveTo(cx, cy)
                    lineTo(cx - 20f * k * d, cy - 44f * k * d)
                    quadTo(cx, cy - 50f * k * d, cx + 20f * k * d, cy - 44f * k * d)
                    close()
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(cx, cy, cx, cy - 48f * k * d, teal(0.55f), teal(0f), Shader.TileMode.CLAMP)
                }
                c.drawPath(path, paint)
            }
            c.drawCircle(cx, cy, (11f + 1.75f) * k * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK })
            c.drawCircle(cx, cy, (11f - 1.75f) * k * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tealColour })
        }
    }

    /**
     * Mockup 06's puck: halo r 60 and the arrow `M0 -26 L19 20 L0 10 L-19 20 Z` with a 4 px dark outline, scaled 1.25
     * in a map that the mockup then tilts; drawn here at 0.8 of that so it reads the same size on the tilted map.
     */
    private fun arrow(): Bitmap {
        val k = 1.25f * 0.8f
        val halo = 60f * k
        return canvas(halo) { c, cx, cy, d ->
            c.drawCircle(cx, cy, halo * d, haloPaint(cx, cy, halo * d))
            val path = Path().apply {
                moveTo(cx, cy - 26f * k * d)
                lineTo(cx + 19f * k * d, cy + 20f * k * d)
                lineTo(cx, cy + 10f * k * d)
                lineTo(cx - 19f * k * d, cy + 20f * k * d)
                close()
            }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 4f * k * d
                strokeJoin = Paint.Join.ROUND
                color = outline
            })
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = TEAL })
        }
    }

    private fun canvas(radiusDp: Float, draw: (Canvas, Float, Float, Float) -> Unit): Bitmap {
        val size = ceil(radiusDp * 2 * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), size / 2f, size / 2f, density)
        return bitmap
    }

    private fun haloPaint(cx: Float, cy: Float, r: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(cx, cy, r, teal(0.32f), teal(0f), Shader.TileMode.CLAMP)
    }

    private fun teal(alpha: Float) = AndroidColor.argb((alpha * 255).toInt(), AndroidColor.red(tealColour), AndroidColor.green(tealColour), AndroidColor.blue(tealColour))

    companion object {
        const val DOT = "calm-me-dot"
        const val DOT_HEADING = "calm-me-heading"
        const val ARROW = "calm-me-arrow"

        private val TEAL = AndroidColor.rgb(0x9D, 0xDC, 0xDE)
        private val INK = AndroidColor.rgb(0xF3, 0xF0, 0xEC)
        private val BG = AndroidColor.rgb(0x0B, 0x14, 0x20)
    }
}
