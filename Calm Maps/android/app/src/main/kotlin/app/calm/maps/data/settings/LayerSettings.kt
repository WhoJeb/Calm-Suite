package app.calm.maps.data.settings

import android.content.Context
import android.content.SharedPreferences
import app.calm.maps.ui.map.BaseMap
import app.calm.maps.ui.map.MapLayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the layers sheet (mockup 07) has switched on: the base map, each layer, and whether saved lists' pins show
 * at all (each list's own show/hide lives with the list, in [app.calm.maps.data.places.SavedPlacesRepository]).
 */
data class LayerChoices(
    val baseMap: BaseMap = BaseMap.SIMPLE,
    val layers: Set<MapLayer> = DEFAULT_LAYERS,
    val savedPins: Boolean = true,
    /** How a place in several shown lists looks: one pin split into their colours, or one colour with dots. */
    val pinStyle: app.calm.maps.ui.map.MultiListStyle = app.calm.maps.ui.map.MultiListStyle.SPLIT,
) {
    fun isOn(layer: MapLayer): Boolean = layer in layers

    companion object {
        /** As drawn in mockup 07: speed cameras, mobile camera hotspots and RBT markers on; hazards off. Rain radar is later. */
        val DEFAULT_LAYERS: Set<MapLayer> = setOf(MapLayer.SPEED_CAMERAS, MapLayer.MOBILE_CAMERA_HOTSPOTS, MapLayer.RBT_MARKERS)
    }
}

/**
 * The layer switches, kept on the phone. A small store for now (DataStore isn't on the classpath); ADR 0004
 * decision 7 moves settings into Room later, behind this same interface.
 */
interface LayerSettings {
    val choices: StateFlow<LayerChoices>

    fun setBaseMap(baseMap: BaseMap)

    fun setLayer(layer: MapLayer, on: Boolean)

    fun setSavedPins(on: Boolean)

    fun setPinStyle(style: app.calm.maps.ui.map.MultiListStyle)

    companion object {
        @Volatile private var shared: LayerSettings? = null

        /**
         * The process-wide store. TODO(AppContainer): own this there (`AppContainer.layerSettings`) once the shell
         * takes repositories; screens reach it through here until then.
         */
        fun get(context: Context): LayerSettings = shared ?: synchronized(this) {
            shared ?: SharedPreferencesLayerSettings(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            ).also { shared = it }
        }

        private const val PREFS_NAME = "calm_maps_layers"
    }
}

/** [LayerSettings] in SharedPreferences: one string for the base map, one boolean per layer. */
class SharedPreferencesLayerSettings(private val prefs: SharedPreferences) : LayerSettings {
    private val state = MutableStateFlow(read())
    override val choices: StateFlow<LayerChoices> = state.asStateFlow()

    override fun setBaseMap(baseMap: BaseMap) {
        prefs.edit().putString(KEY_BASE_MAP, baseMap.name).apply()
        state.update { it.copy(baseMap = baseMap) }
    }

    override fun setLayer(layer: MapLayer, on: Boolean) {
        prefs.edit().putBoolean(layerKey(layer), on).apply()
        state.update { it.copy(layers = if (on) it.layers + layer else it.layers - layer) }
    }

    override fun setSavedPins(on: Boolean) {
        prefs.edit().putBoolean(KEY_SAVED_PINS, on).apply()
        state.update { it.copy(savedPins = on) }
    }

    override fun setPinStyle(style: app.calm.maps.ui.map.MultiListStyle) {
        prefs.edit().putString(KEY_PIN_STYLE, style.name).apply()
        state.update { it.copy(pinStyle = style) }
    }

    private fun read(): LayerChoices {
        val defaults = LayerChoices()
        val baseMap = prefs.getString(KEY_BASE_MAP, null)?.let { name -> BaseMap.entries.firstOrNull { it.name == name } }
        return LayerChoices(
            baseMap = baseMap ?: defaults.baseMap,
            layers = MapLayer.entries.filter { prefs.getBoolean(layerKey(it), it in defaults.layers) }.toSet(),
            savedPins = prefs.getBoolean(KEY_SAVED_PINS, defaults.savedPins),
            pinStyle = prefs.getString(KEY_PIN_STYLE, null)
                ?.let { n -> app.calm.maps.ui.map.MultiListStyle.entries.firstOrNull { it.name == n } } ?: defaults.pinStyle,
        )
    }

    private fun layerKey(layer: MapLayer) = "layer.${layer.name}"

    private companion object {
        const val KEY_BASE_MAP = "baseMap"
        const val KEY_SAVED_PINS = "savedPins"
        const val KEY_PIN_STYLE = "pinStyle"
    }
}

/** [LayerSettings] for previews and tests: nothing is written anywhere. */
class InMemoryLayerSettings(initial: LayerChoices = LayerChoices()) : LayerSettings {
    private val state = MutableStateFlow(initial)
    override val choices: StateFlow<LayerChoices> = state.asStateFlow()

    override fun setBaseMap(baseMap: BaseMap) = state.update { it.copy(baseMap = baseMap) }

    override fun setLayer(layer: MapLayer, on: Boolean) =
        state.update { it.copy(layers = if (on) it.layers + layer else it.layers - layer) }

    override fun setSavedPins(on: Boolean) = state.update { it.copy(savedPins = on) }

    override fun setPinStyle(style: app.calm.maps.ui.map.MultiListStyle) = state.update { it.copy(pinStyle = style) }
}
