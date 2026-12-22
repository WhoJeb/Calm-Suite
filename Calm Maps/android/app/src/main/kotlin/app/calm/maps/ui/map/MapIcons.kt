package app.calm.maps.ui.map

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.DisplayMetrics
import androidx.core.graphics.PathParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.ceil

/**
 * Draws the map's own images, the first time the map asks for one by name, in the style's Meridian colours:
 *
 * - `poi-<icon>`: a point of interest, a small disc with a line icon (mockup `.m-poi`, `.m-poiic`);
 * - `calm-pin-<RRGGBB>-<icon>`: a pin, the mockups' teardrop in that colour with a white icon (dark on peach);
 * - `calm-pin-dropped`: the big peach dropped pin with a dark dot (mockup 04);
 * - `calm-camera`, `calm-hazard`: Driving markers, a rounded tile with a pointer (mockup 07).
 *
 * Icons are the path data in `assets/styles/icons.json`, which `tools/map-style/preview.html` draws the same way;
 * keep the two in step. Sizes are dp, as the mockups' px; bitmaps are drawn at the screen's density.
 */
internal class MapIcons(private val assets: AssetManager, private val density: Float) {
    private val icons: Map<String, List<Path>> by lazy {
        val text = assets.open("styles/icons.json").bufferedReader().use { it.readText() }
        Json.parseToJsonElement(text).jsonObject.getValue("icons").jsonObject.mapValues { (_, paths) ->
            paths.jsonArray.map { PathParser.createPathFromPathData(it.jsonPrimitive.content) }
        }
    }

    /** The image called [id] in [style]'s colours, or null when the name isn't one of ours. */
    fun draw(id: String, style: MeridianStyle): Bitmap? {
        POI.matchEntire(id)?.let { return poi(it.groupValues[1], style) }
        if (id == DROPPED) return dropped(style)
        PinImageName.parse(id)?.let { (hexes, icon) ->
            return if (hexes.size == 1) pin(hexes[0], icon, style)
            else if (PinImageName.isDots(id)) dottedPin(hexes, icon, style)
            else splitPin(hexes, icon, style)
        }
        return when (id) {
            CAMERA -> marker("camera", edge = style.color("peach"), iconColor = style.color("peach"), style = style)
            HAZARD -> marker("hazard", edge = style.color("ink2"), iconColor = style.color("ink"), style = style)
            else -> null
        }
    }

    private fun poi(icon: String, style: MeridianStyle) = bitmap(24f, 24f) { c ->
        c.translate(12f, 12f)
        c.drawCircle(0f, 0f, 11f, fill(style.color("poi")))
        strokeIcon(c, icon, -7f, -7f, 14f, style.color("poiic"), 2.4f)
    }

    /** Mockup `pin()`: tip at the bottom, 5 dp up from the image's edge to leave room for the shadow. */
    private fun pin(hex: String, icon: String, style: MeridianStyle) = bitmap(32f, 46f) { c ->
        c.translate(16f, 41f)
        drawPin(c, hex, icon, style)
    }

    /** One pin with its tip at the canvas origin. */
    private fun drawPin(c: Canvas, hex: String, icon: String, style: MeridianStyle) {
        c.drawOval(RectF(-7f, 1f - 2.6f, 7f, 1f + 2.6f), fill("#000000", alpha = 0.4f))
        c.drawPath(PIN_PATH, fill("#$hex"))
        c.drawPath(PIN_PATH, stroke(style.color("bg"), 2.2f))
        val ink = if (hex.uppercase() in PEACHES) peachInk(style) else "#FFFFFF"
        if (icon == PinIcon.DOT.key) c.drawCircle(0f, -24f, 4.5f, fill(ink))
        else strokeIcon(c, icon, -8.5f, -32.5f, 17f, ink, 2.6f)
    }

    /** A place in several shown lists: one pin, its body split top to bottom into equal stripes of their colours. */
    private fun splitPin(hexes: List<String>, icon: String, style: MeridianStyle) = bitmap(32f, 46f) { c ->
        c.translate(16f, 41f)
        c.drawOval(RectF(-7f, 1f - 2.6f, 7f, 1f + 2.6f), fill("#000000", alpha = 0.4f))
        c.save()
        c.clipPath(PIN_PATH)
        val width = 28f / hexes.size
        hexes.forEachIndexed { i, hex -> c.drawRect(-14f + i * width, -40f, -14f + (i + 1) * width + 0.5f, 1f, fill("#$hex")) }
        c.restore()
        c.drawPath(PIN_PATH, stroke(style.color("bg"), 2.2f))
        if (icon == PinIcon.DOT.key) c.drawCircle(0f, -24f, 4.5f, fill("#FFFFFF"))
        else strokeIcon(c, icon, -8.5f, -32.5f, 17f, "#FFFFFF", 2.6f)
    }

    /**
     * The other look: the first list's pin, with a small dot per further list down its right-hand shoulder. Wider
     * than a plain pin, for the dots, with the tip still in the middle (the layer anchors pins at the bottom centre).
     */
    private fun dottedPin(hexes: List<String>, icon: String, style: MeridianStyle) = bitmap(44f, 46f) { c ->
        c.translate(22f, 41f)
        drawPin(c, hexes[0], icon, style)
        hexes.drop(1).forEachIndexed { i, hex ->
            val y = -36f + i * 8f
            c.drawCircle(15f, y, 3.8f, fill("#$hex"))
            c.drawCircle(15f, y, 3.8f, stroke(style.color("bg"), 1.6f))
        }
    }

    /** Mockup 04's dropped pin, without the lift it has while being dragged. */
    private fun dropped(style: MeridianStyle) = bitmap(44f, 58f) { c ->
        c.translate(22f, 53f)
        c.drawOval(RectF(-9f, 1f - 3.4f, 9f, 1f + 3.4f), fill("#000000", alpha = 0.45f))
        c.drawPath(DROPPED_PATH, fill(style.color("peach")))
        c.drawPath(DROPPED_PATH, stroke(peachInk(style), 2.5f))
        c.drawCircle(0f, -32f, 6.5f, fill(peachInk(style)))
    }

    /** Mockup 07's `cam()`: a 28 dp tile over a small pointer whose tip is 1 dp above the image's bottom. */
    private fun marker(icon: String, edge: String, iconColor: String, style: MeridianStyle) = bitmap(32f, 38f) { c ->
        c.translate(16f, 33f)
        c.drawPath(POINTER_PATH, fill(edge))
        val tile = RectF(-14f, -30f, 14f, -2f)
        c.drawRoundRect(tile, 9f, 9f, fill(style.color("surface")))
        c.drawRoundRect(tile, 9f, 9f, stroke(edge, 1.8f))
        strokeIcon(c, icon, -9f, -25f, 18f, iconColor, 2.2f)
    }

    private fun strokeIcon(c: Canvas, name: String, x: Float, y: Float, size: Float, color: String, width: Float) {
        val paths = icons[name] ?: return
        c.save()
        c.translate(x, y)
        c.scale(size / 24f, size / 24f)
        val paint = stroke(color, width)
        for (p in paths) c.drawPath(p, paint)
        c.restore()
    }

    private inline fun bitmap(widthDp: Float, heightDp: Float, draw: (Canvas) -> Unit): Bitmap {
        val bmp = Bitmap.createBitmap(ceil(widthDp * density).toInt(), ceil(heightDp * density).toInt(), Bitmap.Config.ARGB_8888)
        // MapLibre reads the image's pixel ratio from the bitmap's density.
        bmp.density = (density * DisplayMetrics.DENSITY_DEFAULT).toInt()
        val canvas = Canvas(bmp)
        canvas.scale(density, density)
        draw(canvas)
        return bmp
    }

    private fun peachInk(style: MeridianStyle) = if (style.color("bg") == "#0B1420") "#0B1420" else style.color("ink")

    private fun fill(hex: String, alpha: Float = 1f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.parseColor(hex)
        this.alpha = (alpha * 255).toInt()
    }

    private fun stroke(hex: String, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = android.graphics.Color.parseColor(hex)
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    companion object {
        const val DROPPED = "calm-pin-dropped"
        const val CAMERA = "calm-camera"
        const val HAZARD = "calm-hazard"
        private val POI = Regex("poi-([a-z]+)")

        /** Both themes' peach: pins in it get a dark icon, as in the mockups. */
        private val PEACHES = setOf("FFB99F", "F29B7A")

        private val PIN_PATH = PathParser.createPathFromPathData("M0 0C-2.5-6-14-12.5-14-24A14 14 0 1 1 14-24C14-12.5 2.5-6 0 0Z")
        private val DROPPED_PATH = PathParser.createPathFromPathData("M0 0C-3-8-19-16-19-32A19 19 0 1 1 19-32C19-16 3-8 0 0Z")
        private val POINTER_PATH = PathParser.createPathFromPathData("M0 4L-5 -2H5Z")

    }
}
