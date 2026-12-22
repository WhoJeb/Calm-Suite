package app.calm.maps.data.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The app's look (ADR 0011): Nitro, the street-racing theme and the default, or Meridian, the Calm suite's look
 * (which follows the phone's dark/light setting). Nitro is always dark.
 */
enum class AppLook { NITRO, MERIDIAN }

/** Nitro's three colour sets: the action colour and the line colour change, the asphalt map stays. */
enum class Colourway(val label: String, val note: String) {
    NITRO("Nitro", "Orange + cyan"),
    UNDERGLOW("Underglow", "Pink + violet"),
    VOLT("Volt", "Lime + cyan"),
}

data class ThemeChoices(
    val look: AppLook = AppLook.NITRO,
    val colourway: Colourway = Colourway.NITRO,
    /** Glow on the route and the racing line, and the turn card's stripes. Off for a flatter Nitro. */
    val glow: Boolean = true,
    /** While driving, the map tilts right back behind the car like a chase camera (Nitro only). */
    val chaseCam: Boolean = true,
)

/** The look switches in Layers → Look, kept on the phone (like [LayerSettings]). */
interface ThemeSettings {
    val choices: StateFlow<ThemeChoices>
    fun setLook(look: AppLook)
    fun setColourway(colourway: Colourway)
    fun setGlow(on: Boolean)
    fun setChaseCam(on: Boolean)

    companion object {
        @Volatile private var shared: ThemeSettings? = null

        fun get(context: Context): ThemeSettings = shared ?: synchronized(this) {
            shared ?: SharedPreferencesThemeSettings(
                context.applicationContext.getSharedPreferences("calm_maps_theme", Context.MODE_PRIVATE),
            ).also { shared = it }
        }
    }
}

class SharedPreferencesThemeSettings(private val prefs: SharedPreferences) : ThemeSettings {
    private val state = MutableStateFlow(read())
    override val choices: StateFlow<ThemeChoices> = state.asStateFlow()

    override fun setLook(look: AppLook) {
        prefs.edit().putString(KEY_LOOK, look.name).apply()
        state.update { it.copy(look = look) }
    }

    override fun setColourway(colourway: Colourway) {
        prefs.edit().putString(KEY_COLOURWAY, colourway.name).apply()
        state.update { it.copy(colourway = colourway) }
    }

    override fun setGlow(on: Boolean) {
        prefs.edit().putBoolean(KEY_GLOW, on).apply()
        state.update { it.copy(glow = on) }
    }

    override fun setChaseCam(on: Boolean) {
        prefs.edit().putBoolean(KEY_CHASE, on).apply()
        state.update { it.copy(chaseCam = on) }
    }

    private fun read(): ThemeChoices {
        val d = ThemeChoices()
        return ThemeChoices(
            look = prefs.getString(KEY_LOOK, null)?.let { n -> AppLook.entries.firstOrNull { it.name == n } } ?: d.look,
            colourway = prefs.getString(KEY_COLOURWAY, null)?.let { n -> Colourway.entries.firstOrNull { it.name == n } } ?: d.colourway,
            glow = prefs.getBoolean(KEY_GLOW, d.glow),
            chaseCam = prefs.getBoolean(KEY_CHASE, d.chaseCam),
        )
    }

    private companion object {
        const val KEY_LOOK = "look"
        const val KEY_COLOURWAY = "colourway"
        const val KEY_GLOW = "glow"
        const val KEY_CHASE = "chaseCam"
    }
}

/** [ThemeSettings] for previews and tests. */
class InMemoryThemeSettings(initial: ThemeChoices = ThemeChoices()) : ThemeSettings {
    private val state = MutableStateFlow(initial)
    override val choices: StateFlow<ThemeChoices> = state.asStateFlow()
    override fun setLook(look: AppLook) = state.update { it.copy(look = look) }
    override fun setColourway(colourway: Colourway) = state.update { it.copy(colourway = colourway) }
    override fun setGlow(on: Boolean) = state.update { it.copy(glow = on) }
    override fun setChaseCam(on: Boolean) = state.update { it.copy(chaseCam = on) }
}
