package app.calm.maps.ui.home

import androidx.compose.ui.graphics.vector.ImageVector
import app.calm.maps.ui.theme.CalmIcons

/**
 * The layers sheet's own icons, from the `<symbol>`s in `Calm Maps/design/mockups.html`, drawn the same way as
 * [CalmIcons]. Icons more than one screen uses live in [CalmIcons]; the three the layers sheet shares are passed
 * through here until `LayersScreen` takes them from there (TODO(merge): then this moves next to the layers sheet).
 */
internal object MoreIcons {
    val Close: ImageVector get() = CalmIcons.Close
    val Pin: ImageVector get() = CalmIcons.Pin
    val Flag: ImageVector get() = CalmIcons.Flag

    /** `#i-check` at the mockup's `stroke-width:3` (the base map thumbnail's tick). */
    val CheckBold = CalmIcons.line("M5,12.5 L9.5,17 L19,7.5", width = 3f)
    val Rain = CalmIcons.line(
        "M7,15.5 a4,4 0 0 1 0.4,-8 a5.6,5.6 0 0 1 10.7,1.6 a3.3,3.3 0 0 1 -0.6,6.4 Z",
        "M8.5,18.5 l-1,2.3 M12.5,18.5 l-1,2.3 M16.5,18.5 l-1,2.3",
    )
    val Cloud = CalmIcons.line("M7,17.5 a4,4 0 0 1 0.4,-8 a5.6,5.6 0 0 1 10.7,1.6 a3.3,3.3 0 0 1 -0.6,6.4 Z")
    val Camera = CalmIcons.line("M4,8.2 h3.2 L8.8,5.5 h6.4 l1.6,2.7 H20 v11 H4 Z", CalmIcons.circle(12f, 13.2f, 3.3f))
    val Hotspot = CalmIcons.line("M5,20 L9,4 M19,20 L15,4", "M12,9.5 c1.6,1.4 2.4,2.7 2.4,4 a2.4,2.4 0 0 1 -4.8,0 c0,-1.3 0.8,-2.6 2.4,-4 Z")
    val Hazard = CalmIcons.line("M12,4 L21.5,20 h-19 Z", "M12,10 v4.5 M12,17.3 v0.2")
    /** `#i-play`: the one filled icon. */
    val Play = CalmIcons.filled("M8,5.5 v13 l10.5,-6.5 Z")
}
