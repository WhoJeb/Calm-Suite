package app.calm.maps

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.calm.maps.ui.CalmMapsApp
import app.calm.maps.ui.theme.CalmTheme

/** The one activity: the app shell over the shared map. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
            navigationBarStyle = SystemBarStyle.auto(0x00000000, 0x00000000),
        )
        val container = (application as CalmMapsApplication).container
        setContent { CalmTheme { CalmMapsApp(container) } }
    }
}
