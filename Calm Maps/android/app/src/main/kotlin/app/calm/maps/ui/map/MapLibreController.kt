package app.calm.maps.ui.map

import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.calm.maps.core.MapStyles
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.android.geometry.LatLng as MlLatLng

/**
 * [MapController] over MapLibre. Holds the wanted state (pins, routes, layers, base map, insets) and applies it
 * whenever the map or a new style is ready, so screens can call it before the map has loaded.
 *
 * Created once by the app shell and attached to the one [org.maplibre.android.maps.MapView]; see [MapLibreMapView].
 */
class MapLibreController(
    /** Screen density, to turn dp insets into the pixels MapLibre wants. */
    private val density: Float,
    initialCamera: CameraState,
) : MapController {
    private var map: MapLibreMap? = null
    private var style: Style? = null

    private val cameraState = MutableStateFlow(initialCamera)
    override val camera: StateFlow<CameraState> = cameraState.asStateFlow()

    private val eventFlow = MutableSharedFlow<MapEvent>(extraBufferCapacity = 16)
    override val events: Flow<MapEvent> = eventFlow.asSharedFlow()

    private val pins = linkedMapOf<String, List<MapPin>>()
    private var routes: List<RouteLine> = emptyList()
    private var baseMap = BaseMap.SIMPLE
    private val visibleLayers = mutableSetOf<MapLayer>()
    private var insets = MapInsets.NONE

    /** Called once the MapView's map is ready. */
    internal fun attach(map: MapLibreMap) {
        this.map = map
        map.uiSettings.isLogoEnabled = false
        map.uiSettings.isAttributionEnabled = false
        map.cameraPosition = cameraState.value.toMapLibre()
        applyInsets()
        map.addOnCameraIdleListener {
            val p = map.cameraPosition
            val target = p.target ?: return@addOnCameraIdleListener
            cameraState.value = CameraState(target.toCore(), p.zoom, p.bearing, p.tilt)
        }
        map.addOnMapClickListener { point -> eventFlow.tryEmit(pinAt(point) ?: MapEvent.Tap(point.toCore())); true }
        map.addOnMapLongClickListener { point -> eventFlow.tryEmit(MapEvent.LongPress(point.toCore())); true }
        loadStyle()
    }

    internal fun detach() {
        map = null
        style = null
    }

    override fun moveTo(target: LatLng, zoom: Double?, animate: Boolean) {
        val update = if (zoom != null) CameraUpdateFactory.newLatLngZoom(target.toMapLibre(), zoom)
        else CameraUpdateFactory.newLatLng(target.toMapLibre())
        val m = map
        if (m == null) {
            cameraState.value = cameraState.value.copy(target = target, zoom = zoom ?: cameraState.value.zoom)
            return
        }
        if (animate) m.animateCamera(update) else m.moveCamera(update)
    }

    override fun fitBounds(points: List<LatLng>, animate: Boolean) {
        when (points.size) {
            0 -> return
            1 -> return moveTo(points.single(), animate = animate)
        }
        val m = map ?: return moveTo(points.first(), animate = animate)
        val bounds = LatLngBounds.Builder().includes(points.map { it.toMapLibre() }).build()
        val margin = FIT_MARGIN_DP
        val update = CameraUpdateFactory.newLatLngBounds(
            bounds,
            px(insets.left + margin), px(insets.top + margin), px(insets.right + margin), px(insets.bottom + margin),
        )
        if (animate) m.animateCamera(update) else m.moveCamera(update)
    }

    override fun setInsets(insets: MapInsets) {
        if (insets == this.insets) return
        this.insets = insets
        applyInsets()
    }

    override fun setPins(group: String, pins: List<MapPin>) {
        if (pins.isEmpty()) this.pins.remove(group) else this.pins[group] = pins
        applyPins()
    }

    override fun setRoutes(routes: List<RouteLine>) {
        this.routes = routes
        applyRoutes()
    }

    override fun setBaseMap(baseMap: BaseMap) {
        if (baseMap == this.baseMap) return
        this.baseMap = baseMap
        loadStyle()
    }

    override fun setLayerVisible(layer: MapLayer, visible: Boolean) {
        if (visible) visibleLayers += layer else visibleLayers -= layer
        applyLayers()
    }

    // --- Applying state to the map ---

    private fun loadStyle() {
        val m = map ?: return
        style = null
        m.setStyle(Style.Builder().fromUri(styleUrl(baseMap))) { loaded ->
            style = loaded
            addOwnSourcesAndLayers(loaded)
            applyPins()
            applyRoutes()
            applyLayers()
        }
    }

    /** TODO(base map): the Meridian style (ADR 0004 decision 2) and a satellite source; the placeholder until then. */
    private fun styleUrl(baseMap: BaseMap): String = when (baseMap) {
        BaseMap.SIMPLE -> MapStyles.PLACEHOLDER
        BaseMap.SATELLITE -> {
            Log.i(TAG, "Satellite base map not built yet; drawing the simple map")
            MapStyles.PLACEHOLDER
        }
    }

    private fun addOwnSourcesAndLayers(style: Style) {
        style.addSource(GeoJsonSource(ROUTE_SOURCE, FeatureCollection.fromFeatures(emptyList())))
        style.addSource(GeoJsonSource(PIN_SOURCE, FeatureCollection.fromFeatures(emptyList())))
        // Alternates under the chosen route, each with a dark casing (mockup 05's routeLine()).
        style.addLayer(routeLayer(ALT_CASING, selected = false, color = CASING, width = 10f))
        style.addLayer(routeLayer(ALT_LINE, selected = false, color = ALT_COLOR, width = 7f))
        style.addLayer(routeLayer(MAIN_CASING, selected = true, color = CASING, width = 13f))
        style.addLayer(routeLayer(MAIN_LINE, selected = true, color = PEACH, width = 9f))
        style.addLayer(
            CircleLayer(PIN_LAYER, PIN_SOURCE).withProperties(
                circleColor(toColor(get(PROP_COLOR))),
                circleRadius(8f),
                circleStrokeColor(INK),
                circleStrokeWidth(2.5f),
            ),
        )
    }

    private fun routeLayer(id: String, selected: Boolean, color: String, width: Float) =
        LineLayer(id, ROUTE_SOURCE).withFilter(eq(get(PROP_SELECTED), selected)).withProperties(
            lineColor(color),
            lineWidth(width),
            lineCap(Property.LINE_CAP_ROUND),
            lineJoin(Property.LINE_JOIN_ROUND),
        )

    private fun applyInsets() {
        val m = map ?: return
        m.moveCamera(CameraUpdateFactory.paddingTo(
            px(insets.left).toDouble(), px(insets.top).toDouble(), px(insets.right).toDouble(), px(insets.bottom).toDouble(),
        ))
    }

    private fun applyPins() {
        val source = style?.getSourceAs<GeoJsonSource>(PIN_SOURCE) ?: return
        val features = pins.flatMap { (group, list) ->
            list.map { pin ->
                Feature.fromGeometry(Point.fromLngLat(pin.point.lng, pin.point.lat)).apply {
                    addStringProperty(PROP_GROUP, group)
                    addStringProperty(PROP_ID, pin.id)
                    addStringProperty(PROP_COLOR, hex(pin.color))
                    pin.label?.let { addStringProperty(PROP_LABEL, it) }
                }
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun applyRoutes() {
        val source = style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE) ?: return
        val features = routes.filter { it.points.size >= 2 }.map { route ->
            Feature.fromGeometry(LineString.fromLngLats(route.points.map { Point.fromLngLat(it.lng, it.lat) })).apply {
                addStringProperty(PROP_ID, route.id)
                addBooleanProperty(PROP_SELECTED, route.selected)
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** Driving and weather layers have no data yet; their style layers will be named [layerId] when added. */
    private fun applyLayers() {
        val s = style ?: return
        for (layer in MapLayer.entries) {
            s.getLayer(layerId(layer))?.setProperties(visibility(if (layer in visibleLayers) Property.VISIBLE else Property.NONE))
        }
    }

    private fun pinAt(point: MlLatLng): MapEvent.PinTap? {
        val m = map ?: return null
        if (style == null) return null
        val feature = m.queryRenderedFeatures(m.projection.toScreenLocation(point), PIN_LAYER).firstOrNull() ?: return null
        val group = feature.getStringProperty(PROP_GROUP) ?: return null
        val id = feature.getStringProperty(PROP_ID) ?: return null
        return MapEvent.PinTap(group, id)
    }

    private fun px(dp: Float): Int = (dp * density).toInt()

    companion object {
        private const val TAG = "CalmMap"
        private const val FIT_MARGIN_DP = 48f

        private const val PIN_SOURCE = "calm-pins"
        private const val PIN_LAYER = "calm-pins"
        private const val ROUTE_SOURCE = "calm-routes"
        private const val ALT_CASING = "calm-route-alt-casing"
        private const val ALT_LINE = "calm-route-alt"
        private const val MAIN_CASING = "calm-route-casing"
        private const val MAIN_LINE = "calm-route"

        private const val PROP_GROUP = "group"
        private const val PROP_ID = "id"
        private const val PROP_COLOR = "color"
        private const val PROP_LABEL = "label"
        private const val PROP_SELECTED = "selected"

        // Mockup colours for map overlays (they don't change with light/dark in the mockups).
        private const val PEACH = "#FFB99F"
        private const val CASING = "#0B1420"
        private const val ALT_COLOR = "#5C6D82"
        private const val INK = "#0B1420"

        /** The style layer id a [MapLayer] uses once its data exists. */
        fun layerId(layer: MapLayer) = "calm-layer-" + layer.name.lowercase().replace('_', '-')

        private fun hex(color: Color) = String.format("#%06X", color.toArgb() and 0xFFFFFF)
    }
}

private fun LatLng.toMapLibre() = MlLatLng(lat, lng)
/** MapLibre can hand back longitudes past ±180 when the world wraps; `:core` points can't hold those. */
private fun MlLatLng.toCore() = wrap().let { LatLng(it.latitude.coerceIn(-90.0, 90.0), it.longitude.coerceIn(-180.0, 180.0)) }
private fun CameraState.toMapLibre(): CameraPosition =
    CameraPosition.Builder().target(target.toMapLibre()).zoom(zoom).bearing(bearing).tilt(tilt).build()
