package app.calm.maps.ui.map

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import java.io.File

/**
 * Debug builds only: draws sample saved-list pins (one list, split 2/3/4, dots 2/3) side by side on the dark map
 * colour into the app's cache as pins.png, so their look can be checked without making lists on the phone.
 * `adb shell am broadcast --user 0 -a app.calm.maps.DEBUG_PIN_IMAGES -n app.calm.maps/.ui.map.DebugPinImages`
 */
class DebugPinImages : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val density = context.resources.displayMetrics.density
        val style = MeridianStyle.load(context.assets, BaseMap.SIMPLE, dark = true)
        val icons = MapIcons(context.assets, density)
        val rose = "#D9607F"; val blue = "#3D8BD8"; val green = "#27916D"; val violet = "#B36AD6"
        val names = listOf(
            PinImageName.of(listOf(rose), PinIcon.HEART),
            PinImageName.of(listOf(rose, blue), PinIcon.HEART),
            PinImageName.of(listOf(rose, blue, green), PinIcon.CUP),
            PinImageName.of(listOf(rose, blue, green, violet), PinIcon.STAR),
            PinImageName.of(listOf(rose, blue), PinIcon.HEART, MultiListStyle.DOTS),
            PinImageName.of(listOf(rose, blue, green), PinIcon.CUP, MultiListStyle.DOTS),
        )
        val images = names.map { requireNotNull(icons.draw(it, style)) { it } }
        val gap = (16 * density).toInt()
        val out = Bitmap.createBitmap(images.sumOf { it.width + gap } + gap, images.maxOf { it.height } + 2 * gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.parseColor(style.color("bg")))
        var x = gap.toFloat()
        for (img in images) {
            c.drawBitmap(img, x, gap.toFloat(), null)
            x += img.width + gap
        }
        val file = File(context.cacheDir, "pins.png")
        file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i("PinImages", "Wrote ${file.absolutePath}: ${names.joinToString()}")
    }
}
