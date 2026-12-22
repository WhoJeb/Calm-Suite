package app.calm.maps.ui.drivermode

import androidx.compose.ui.graphics.vector.ImageVector
import app.calm.maps.ui.theme.CalmIcons

/** Driver mode's icons, from the `<symbol>`s in `Calm Maps/design/mockups.html` (screens 10–12). */
internal object DriverModeIcons {
    /** `#i-wheel`: the Driver mode row and chip. */
    val Wheel: ImageVector = CalmIcons.line(CalmIcons.circle(12f, 12f, 8.8f), CalmIcons.circle(12f, 12f, 2.2f), "M3.4 10.5h6.4M14.2 10.5h6.4M12 14.2v6.6")
    val Flag: ImageVector get() = CalmIcons.Flag
    val Close: ImageVector get() = CalmIcons.Close
    val Back: ImageVector get() = CalmIcons.Back
    val Chevron: ImageVector get() = CalmIcons.Chevron
    val Plus: ImageVector get() = CalmIcons.Plus
    val CheckBold: ImageVector = CalmIcons.line("M5,12.5 L9.5,17 L19,7.5", width = 3f)
    /** `#i-route`: a recorded course. */
    val Route: ImageVector = CalmIcons.line(CalmIcons.circle(6f, 19f, 2.2f), CalmIcons.circle(18f, 5f, 2.2f), "M8.2 19h7.3a3.5 3.5 0 0 0 0-7h-7a3.5 3.5 0 0 1 0-7h7.3")
    val Info: ImageVector = CalmIcons.line(CalmIcons.circle(12f, 12f, 8.8f), "M12 11v5.5M12 7.8v.2")
    val Play: ImageVector = CalmIcons.filled("M8,5.5 v13 l10.5,-6.5 Z")
    val Volume: ImageVector = CalmIcons.line("M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16 9a4.2 4.2 0 0 1 0 6M18.8 6.2a8.2 8.2 0 0 1 0 11.6")
    val VolumeLow: ImageVector = CalmIcons.line("M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16 9a4.2 4.2 0 0 1 0 6")
    val Muted: ImageVector = CalmIcons.line("M4 9.3h3.6L12.5 5v14l-4.9-4.3H4z", "M16.5 9.5l5 5M21.5 9.5l-5 5")
}
