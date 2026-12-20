package app.calm.maps.ui.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.HotspotShade
import app.calm.maps.core.driving.MOBILE_CAMERA_TYPES
import app.calm.maps.core.driving.rbtMarkerOpacity
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.offline.OfflineMap
import app.calm.maps.core.offline.OfflineMapChoice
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
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.time.Instant
import org.maplibre.android.geometry.LatLng as MlLatLng

/**
 * [MapController] over MapLibre. Holds the wanted state (pins, routes, layers, base map, theme, insets) and applies
 * it whenever the map or a new style is ready, so screens can call it before the map has loaded.
 *
 * The map is the Meridian style (`assets/styles/meridian-*.json`, from `tools/map-style/build_styles.py`): dark
 * or light from the app's theme, or satellite. Those styles already hold this class's sources and layers
 * (`calm-routes`, `calm-pins`, `calm-layer-*`), empty, in the right order; this class only fills them, switches
 * Driving layers on and off, and draws the images they name ([MapIcons]) when the map first asks for them.
 *
 * Offline (ADR 0005 decision 4): the simple map's `protomaps` source is either the online Protomaps build or one
 * downloaded city's `map.v<N>.pmtiles`, chosen by [OfflineMapChoice] each time the camera stops and whenever the
 * phone goes on or off line. A change of choice reloads the style (pins, routes and layers are put back as after any
 * style reload). MapLibre Native 13.8 reads `pmtiles://file://` itself, and the labels' glyphs are in the app's
 * assets, so a downloaded city draws in full in airplane mode.
 *
 * Created once by the app shell and attached to the one [MapView]; see [MapLibreMapView].
 */
class MapLibreController(
    /** Screen density, to turn dp insets into the pixels MapLibre wants. */
    private val density: Float,
    initialCamera: CameraState,
) : MapController {
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var meridian: MeridianStyle? = null
    private var icons: MapIcons? = null
    private var context: Context? = null

    private val cameraState = MutableStateFlow(initialCamera)
    override val camera: StateFlow<CameraState> = cameraState.asStateFlow()

    private val eventFlow = MutableSharedFlow<MapEvent>(extraBufferCapacity = 16)
    override val events: Flow<MapEvent> = eventFlow.asSharedFlow()

    private val pins = linkedMapOf<String, List<MapPin>>()
    private var routes: List<RouteLine> = emptyList()
    private var track: Track? = null
    private var baseMap = BaseMap.SIMPLE
    /** The look's plain map style (MeridianColors.mapStyle); set by the app's theme before the map shows. */
    private var styleName = "nitro"
    private val visibleLayers = mutableSetOf<MapLayer>()
    private val layerAlerts = mutableMapOf<MapLayer, List<Alert>>()
    private var radar: RadarImages? = null
    private var insets = MapInsets.NONE
    private var userLocation: UserLocation? = null
    private var locationImages: LocationMarker? = null

    private var offlineMaps: List<OfflineMap> = emptyList()
    /** The downloaded map the loaded style draws from; null for the online build. */
    private var localMap: OfflineMap? = null
    private var online = true
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val main = Handler(Looper.getMainLooper())

    /** One background thread that makes the Driving layers' map features ([applyAlerts]). */
    private val featureWorker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "calm-map-features").apply { isDaemon = true }
    }

    /** Called once the MapView's map is ready. */
    internal fun attach(view: MapView, map: MapLibreMap) {
        this.map = map
        this.context = view.context
        icons = MapIcons(view.context.assets, density)
        locationImages = LocationMarker(density)
        map.uiSettings.isLogoEnabled = false
        map.uiSettings.isAttributionEnabled = false
        // Its compass sat under the status bar; Home's CompassButton replaces it, in the column on the right.
        map.uiSettings.isCompassEnabled = false
        map.cameraPosition = cameraState.value.toMapLibre()
        applyInsets()
        map.addOnCameraIdleListener {
            pendingMove = null
            val p = map.cameraPosition
            val target = p.target ?: return@addOnCameraIdleListener
            cameraState.value = CameraState(target.toCore(), p.zoom, p.bearing, p.tilt)
            reconsiderBasemap()
        }
        map.addOnMapClickListener { point -> eventFlow.tryEmit(pinAt(point) ?: alertAt(point) ?: MapEvent.Tap(point.toCore())); true }
        map.addOnMapLongClickListener { point -> eventFlow.tryEmit(MapEvent.LongPress(point.toCore())); true }
        // Pins, markers and POI discs are drawn on first use, in the loaded style's colours.
        view.addOnStyleImageMissingListener { id ->
            val s = style ?: map.style ?: return@addOnStyleImageMissingListener
            locationImages?.draw(id)?.let { return@addOnStyleImageMissingListener s.addImage(id, it) }
            val m = meridian ?: return@addOnStyleImageMissingListener
            icons?.draw(id, m)?.let { s.addImage(id, it) } ?: Log.w(TAG, "No map image called $id")
        }
        watchNetwork(view.context)
        loadStyle()
    }

    internal fun detach() {
        networkCallback?.let { cb -> context?.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        networkCallback = null
        map = null
        style = null
        context = null
    }

    /** The look's map style, from the app's theme (Meridian dark or light, or a Nitro colourway). */
    internal fun setStyleName(name: String) {
        if (name == styleName) return
        val satelliteBefore = MeridianStyle.assetFor(BaseMap.SATELLITE, styleName)
        styleName = name
        if (baseMap == BaseMap.SIMPLE || MeridianStyle.assetFor(BaseMap.SATELLITE, name) != satelliteBefore) loadStyle()
    }

    override fun moveTo(target: LatLng, zoom: Double?, animate: Boolean) {
        val update = if (zoom != null) CameraUpdateFactory.newLatLngZoom(target.toMapLibre(), zoom)
        else CameraUpdateFactory.newLatLng(target.toMapLibre())
        val m = map
        if (m == null) {
            cameraState.value = cameraState.value.copy(target = target, zoom = zoom ?: cameraState.value.zoom)
            return
        }
        // Remembered until the camera settles: a sheet sliding in changes the padding every frame, and that cancels
        // the animation, so applyInsets goes on to the same place instead of leaving the map where it was.
        pendingMove = target to zoom
        if (animate) m.animateCamera(update) else m.moveCamera(update)
    }

    /** Where the last [moveTo] is headed, until the camera next settles. */
    private var pendingMove: Pair<LatLng, Double?>? = null

    override fun moveCamera(camera: CameraState, durationMillis: Int) {
        val m = map
        if (m == null) {
            cameraState.value = camera
            return
        }
        val update = CameraUpdateFactory.newCameraPosition(camera.toMapLibre())
        // Linear easing: a camera following a car once a second should move at an even pace, not ease in and out.
        if (durationMillis > 0) m.easeCamera(update, durationMillis, false) else m.moveCamera(update)
    }

    override fun setUserLocation(location: UserLocation?) {
        if (location == userLocation) return
        userLocation = location
        applyUserLocation()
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

    override fun setTrack(track: Track?) {
        this.track = track
        applyTrack()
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

    override fun visibleArea(): Bbox? {
        val m = map ?: return null
        val b = m.projection.visibleRegion.latLngBounds
        val west = b.longitudeWest.coerceIn(-180.0, 180.0)
        val east = b.longitudeEast.coerceIn(-180.0, 180.0)
        val south = b.latitudeSouth.coerceIn(-85.0, 85.0)
        val north = b.latitudeNorth.coerceIn(-85.0, 85.0)
        // A view across the antimeridian, or a degenerate one, has no box here.
        return if (west < east && south < north) Bbox(west, south, east, north) else null
    }

    /** The downloaded cities' finished maps, from [app.calm.maps.data.offline.CityDownloads.readyMaps]. */
    internal fun setOfflineMaps(maps: List<OfflineMap>) {
        if (maps == offlineMaps) return
        offlineMaps = maps
        reconsiderBasemap()
    }

    override fun setLayerAlerts(layer: MapLayer, alerts: List<Alert>) {
        if (layer == MapLayer.RAIN_RADAR) {
            Log.w(TAG, "Rain radar has no alerts")
            return
        }
        layerAlerts[layer] = alerts
        applyAlerts(layer)
    }

    override fun setRadar(radar: RadarImages?) {
        if (radar == this.radar) return
        this.radar = radar
        applyRadar()
    }

    // --- Applying state to the map ---

    /** The downloaded map the camera should draw from now, or null for the online build. */
    private fun chooseLocalMap(): OfflineMap? =
        OfflineMapChoice.choose(offlineMaps, visibleArea(), cameraState.value.target, online)

    /** Reloads the style when the camera or the network calls for a different map file. */
    private fun reconsiderBasemap() {
        if (map == null) return
        val wanted = chooseLocalMap()
        if (wanted != localMap) loadStyle()
    }

    /** Follows whether the phone has a working connection; losing it can switch the map to a downloaded city. */
    private fun watchNetwork(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        fun usable(caps: NetworkCapabilities?) = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        online = usable(cm.getNetworkCapabilities(cm.activeNetwork))
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = post(usable(caps))
            override fun onLost(network: Network) = post(usable(cm.getNetworkCapabilities(cm.activeNetwork)))
            private fun post(now: Boolean) {
                main.post {
                    if (now == online) return@post
                    online = now
                    reconsiderBasemap()
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback = callback }
    }

    private fun loadStyle() {
        val m = map ?: return
        val ctx = context ?: return
        style = null
        val local = chooseLocalMap()
        localMap = local
        val basemap = local?.let { MapSources.localBasemapUrl(it.path) } ?: MapSources.BASEMAP_URL
        val loaded = MeridianStyle.load(ctx.assets, baseMap, styleName, basemapUrl = basemap)
        meridian = loaded
        // The marker in the look's colours; the new style asks for its images again.
        locationImages = LocationMarker(
            density,
            runCatching { android.graphics.Color.parseColor(loaded.color("teal")) }.getOrDefault(android.graphics.Color.rgb(0x9D, 0xDC, 0xDE)),
            runCatching { android.graphics.Color.parseColor(loaded.color("bg")) }.getOrDefault(android.graphics.Color.rgb(0x0B, 0x14, 0x20)),
        )
        m.setStyle(Style.Builder().fromJson(loaded.json)) { s ->
            style = s
            addUserLocationLayer(s)
            applyUserLocation()
            applyPins()
            applyRoutes()
            applyTrack()
            MapLayer.entries.forEach(::applyAlerts)
            applyRadar()
            applyLayers()
        }
    }

    private fun applyInsets() {
        val m = map ?: return
        val padding = doubleArrayOf(
            px(insets.left).toDouble(), px(insets.top).toDouble(), px(insets.right).toDouble(), px(insets.bottom).toDouble(),
        )
        val going = pendingMove
        if (going == null) {
            m.moveCamera(CameraUpdateFactory.paddingTo(padding[0], padding[1], padding[2], padding[3]))
            return
        }
        // A move was under way: the padding change stops it, so finish it here, at the new padding.
        val (target, zoom) = going
        val position = CameraPosition.Builder(m.cameraPosition).target(target.toMapLibre()).padding(padding)
        zoom?.let(position::zoom)
        m.moveCamera(CameraUpdateFactory.newCameraPosition(position.build()))
    }

    private fun applyPins() {
        val source = style?.getSourceAs<GeoJsonSource>(PIN_SOURCE) ?: return
        val features = pins.flatMap { (group, list) ->
            list.map { pin ->
                Feature.fromGeometry(pin.point.toPoint()).apply {
                    addStringProperty(PROP_GROUP, group)
                    addStringProperty(PROP_ID, pin.id)
                    addStringProperty(PROP_ICON, pinImage(group, pin))
                    // Selected and dropped pins draw over the others.
                    addNumberProperty(PROP_Z, if (group == PinGroups.SELECTED || group == PinGroups.DROPPED) 1 else 0)
                    pin.label?.let { addStringProperty(PROP_LABEL, it) }
                }
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun pinImage(group: String, pin: MapPin): String =
        if (group == PinGroups.DROPPED) MapIcons.DROPPED else PinImageName.of(pin.colors.map(::hex), pin.icon, pin.style)

    private fun applyRoutes() {
        val source = style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE) ?: return
        // Alternates first so the chosen route draws on top within each layer.
        val features = routes.filter { it.points.size >= 2 }.sortedBy { it.selected }.map { route ->
            Feature.fromGeometry(route.points.toLineString()).apply {
                addStringProperty(PROP_ID, route.id)
                addBooleanProperty(PROP_SELECTED, route.selected)
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /** The racetrack's features (`calm-racing` in build_styles.py's racing_layers): track, edges, kerbs, line, apexes. */
    private fun applyTrack() {
        val source = style?.getSourceAs<GeoJsonSource>(RACING_SOURCE) ?: return
        val t = track
        if (t == null || t.centre.size < 2) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        fun line(points: List<LatLng>, kind: String, phase: String? = null) =
            Feature.fromGeometry(points.toLineString()).apply {
                addStringProperty(PROP_KIND, kind)
                phase?.let { addStringProperty(PROP_PHASE, it) }
            }
        val features = buildList {
            add(line(t.centre, "track"))
            t.line?.let { r ->
                listOf(r.leftEdge, r.rightEdge).filter { it.size >= 2 }.forEach { add(line(it, "edge")) }
                r.kerbs.filter { it.size >= 2 }.forEach { add(line(it, "kerb")) }
                r.parts.filter { it.points.size >= 2 }.forEach { add(line(it.points, "line", it.phase.name)) }
                r.apexes.forEach { a -> add(Feature.fromGeometry(a.toPoint()).apply { addStringProperty(PROP_KIND, "apex") }) }
            }
        }
        source.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    /**
     * The marker's source and layer, added on top of the style (the Meridian styles don't define them). The marker
     * turns with the map (`rotation-alignment: map`, so a heading stays true) but stands up off a tilted map
     * (`pitch-alignment: viewport`), as mockup 06 draws its puck.
     */
    private fun addUserLocationLayer(s: Style) {
        if (s.getSource(LOCATION_SOURCE) == null) s.addSource(GeoJsonSource(LOCATION_SOURCE))
        if (s.getLayer(LOCATION_LAYER) != null) return
        s.addLayer(
            SymbolLayer(LOCATION_LAYER, LOCATION_SOURCE).withProperties(
                iconImage(Expression.get(PROP_ICON)),
                iconRotate(Expression.get(PROP_BEARING)),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            ),
        )
    }

    private fun applyUserLocation() {
        val source = style?.getSourceAs<GeoJsonSource>(LOCATION_SOURCE) ?: return
        val at = userLocation
        if (at == null) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            return
        }
        val image = when {
            at.driving -> LocationMarker.ARROW
            at.headingDegrees != null -> LocationMarker.DOT_HEADING
            else -> LocationMarker.DOT
        }
        val feature = Feature.fromGeometry(at.point.toPoint()).apply {
            addStringProperty(PROP_ICON, image)
            addNumberProperty(PROP_BEARING, at.headingDegrees ?: 0.0)
        }
        source.setGeoJson(feature)
    }

    /**
     * Fills a Driving layer's source. With SA's street sites on the phone a layer is thousands of lines, so the features
     * are made on [featureWorker], not the main thread, and kept: a style reload (switching to a downloaded city as a
     * route preview fits its route, going off line mid-drive) puts the same ones back without making them again. RBT
     * markers are made afresh each time, as their fade follows the clock.
     */
    private fun applyAlerts(layer: MapLayer) {
        if (layer == MapLayer.RAIN_RADAR) return
        val alerts = layerAlerts[layer].orEmpty()
        val kept = madeFeatures[layer]?.takeIf { it.alerts === alerts && System.currentTimeMillis() - it.madeAtMs < FEATURES_KEEP_MS }
        if (kept != null && layer != MapLayer.RBT_MARKERS) {
            style?.getSourceAs<GeoJsonSource>(layerId(layer))?.setGeoJson(kept.features)
            return
        }
        featureWorker.execute {
            val features = alertFeatures(layer, alerts, Instant.now())
            main.post {
                // A newer list came while these were being made: its own turn will draw it.
                if (layerAlerts[layer].orEmpty() !== alerts) return@post
                madeFeatures[layer] = MadeFeatures(alerts, features, System.currentTimeMillis())
                style?.getSourceAs<GeoJsonSource>(layerId(layer))?.setGeoJson(features)
            }
        }
    }

    /** A Driving layer's features, made once for its list. */
    private class MadeFeatures(val alerts: List<Alert>, val features: FeatureCollection, val madeAtMs: Long)

    private val madeFeatures = mutableMapOf<MapLayer, MadeFeatures>()

    /** The map features for a Driving layer's alerts valid at [now]. Pure: runs on [featureWorker]. */
    private fun alertFeatures(layer: MapLayer, alerts: List<Alert>, now: Instant): FeatureCollection {
        val features = alerts.filter { it.validity.isValidAt(now) }.mapNotNull { alert ->
            val geometry = when (val shape = alert.shape) {
                is AlertShape.Point -> shape.at.toPoint()
                is AlertShape.RoadSection -> shape.points.takeIf { it.size >= 2 }?.toLineString()
                is AlertShape.StreetInSuburb -> null
            } ?: return@mapNotNull null
            Feature.fromGeometry(geometry).apply {
                addStringProperty(PROP_ID, alert.id)
                addStringProperty(PROP_TYPE, alert.type.name)
                addStringProperty(PROP_LAYER, layer.name)
                if (alert.type == AlertType.RBT_MARKER) addNumberProperty(PROP_OPACITY, rbtMarkerOpacity(alert, now))
                // How strongly a mobile site is shaded, or that it's an approved site drawn only when zoomed in (style).
                if (alert.type in MOBILE_CAMERA_TYPES) addStringProperty(PROP_SHADE, (alert.hotspot?.shade ?: HotspotShade.APPROVED_ONLY).name)
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    /**
     * The rain radar: one raster source and layer per wanted frame, added at runtime (frames change every 10 minutes)
     * under the style's `calm:rain-radar-below` layer, so it sits over the roads and under routes and labels. Each
     * source stops at [RadarImages.maxZoom]; closer in MapLibre enlarges those tiles rather than asking for more.
     *
     * The shown frame is drawn at [RADAR_OPACITY]. Other frames kept for playback are drawn at [RADAR_PRELOAD_OPACITY]
     * rather than 0, because MapLibre Native neither draws nor loads tiles for a raster layer at opacity 0; at that
     * opacity they change no pixel on screen. Frames no longer wanted are removed with their sources.
     */
    private fun applyRadar() {
        val s = style ?: return
        val r = radar
        val wanted: Map<String, Int> = r?.tileUrls?.indices
            ?.filter { r.keepAll || it == r.shown }
            ?.associateBy { radarLayerId(r.tileUrls[it]) }
            .orEmpty()
        for (layer in s.layers.toList()) {
            if (!layer.id.startsWith(RADAR_LAYER_PREFIX) || layer.id in wanted) continue
            val source = (layer as? RasterLayer)?.sourceId
            s.removeLayer(layer)
            source?.let(s::removeSource)
        }
        if (r == null) return
        val below = meridian?.rainRadarBelow?.takeIf { s.getLayer(it) != null }
        val shownVisibility = visibility(if (MapLayer.RAIN_RADAR in visibleLayers) Property.VISIBLE else Property.NONE)
        for ((id, index) in wanted) {
            val opacity = rasterOpacity(if (index == r.shown) RADAR_OPACITY else RADAR_PRELOAD_OPACITY)
            val existing = s.getLayer(id)
            if (existing != null) {
                existing.setProperties(opacity)
                continue
            }
            val sourceId = RADAR_SOURCE_PREFIX + id.removePrefix(RADAR_LAYER_PREFIX)
            if (s.getSource(sourceId) == null) {
                val tiles = TileSet("2.2.0", r.tileUrls[index]).apply {
                    minZoom = 0f
                    maxZoom = r.maxZoom.toFloat()
                }
                s.addSource(RasterSource(sourceId, tiles, r.tileSize))
            }
            val layer = RasterLayer(id, sourceId).withProperties(opacity, rasterFadeDuration(RADAR_FADE_MS), shownVisibility)
            // Frames swap at once during playback, without cross-fading.
            layer.rasterOpacityTransition = TransitionOptions(0, 0)
            if (below != null) s.addLayerBelow(layer, below) else s.addLayer(layer)
        }
    }

    /** Shows or hides every style layer of each Driving layer: they all start with its [layerId]. */
    private fun applyLayers() {
        val s = style ?: return
        for (styleLayer in s.layers) {
            val layer = MapLayer.entries.firstOrNull { styleLayer.id.startsWith(layerId(it)) } ?: continue
            styleLayer.setProperties(visibility(if (layer in visibleLayers) Property.VISIBLE else Property.NONE))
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

    /** A Driving layer marker or shaded road drawn near [point] (a finger-sized box, as the markers are small), if any. */
    private fun alertAt(point: MlLatLng): MapEvent.AlertTap? {
        val m = map ?: return null
        if (style == null) return null
        val screen = m.projection.toScreenLocation(point)
        val r = TAP_SLOP_DP * density
        val box = android.graphics.RectF(screen.x - r, screen.y - r, screen.x + r, screen.y + r)
        val layers = arrayOf(
            layerId(MapLayer.RBT_MARKERS), layerId(MapLayer.SPEED_CAMERAS), layerId(MapLayer.ROAD_HAZARDS),
            layerId(MapLayer.MOBILE_CAMERA_HOTSPOTS) + "-sites", layerId(MapLayer.MOBILE_CAMERA_HOTSPOTS) + "-sites-approved",
            // Mobile camera sites matched to roads are shaded stretches, not markers.
            layerId(MapLayer.MOBILE_CAMERA_HOTSPOTS), layerId(MapLayer.MOBILE_CAMERA_HOTSPOTS) + "-approved",
        )
        val feature = m.queryRenderedFeatures(box, *layers).firstOrNull() ?: return null
        val layer = feature.getStringProperty(PROP_LAYER)?.let { name -> MapLayer.entries.firstOrNull { it.name == name } } ?: return null
        val id = feature.getStringProperty(PROP_ID) ?: return null
        return MapEvent.AlertTap(layer, id)
    }

    private fun px(dp: Float): Int = (dp * density).toInt()

    companion object {
        private const val TAG = "CalmMap"
        private const val FIT_MARGIN_DP = 48f

        /** How long a Driving layer's made features are put back as they are: alerts that expire drop off after this. */
        private const val FEATURES_KEEP_MS = 10 * 60_000L

        // Sources and layers defined in the Meridian styles (tools/map-style/build_styles.py).
        private const val PIN_SOURCE = "calm-pins"
        private const val PIN_LAYER = "calm-pins"
        private const val ROUTE_SOURCE = "calm-routes"
        private const val RACING_SOURCE = "calm-racing"
        private const val PROP_KIND = "kind"
        private const val PROP_PHASE = "phase"
        private const val LOCATION_SOURCE = "calm-location"
        private const val LOCATION_LAYER = "calm-location"
        private const val PROP_BEARING = "bearing"

        private const val PROP_GROUP = "group"
        private const val PROP_ID = "id"
        private const val PROP_ICON = "icon"
        private const val PROP_LABEL = "label"
        private const val PROP_Z = "z"
        private const val PROP_SELECTED = "selected"
        private const val PROP_TYPE = "type"
        private const val PROP_OPACITY = "opacity"
        private const val PROP_LAYER = "layer"
        private const val PROP_SHADE = "shade"

        /** The radar's frames: layers `calm-layer-rain-radar-<frame>` (so [applyLayers] switches them), sources `calm-rain-<frame>`. */
        private val RADAR_LAYER_PREFIX = layerId(MapLayer.RAIN_RADAR) + "-"
        private const val RADAR_SOURCE_PREFIX = "calm-rain-"

        /** Soft enough for streets and labels to read through, in dark and light (mockup 07's "soft blue patches"). */
        private const val RADAR_OPACITY = 0.6f

        /** Below one 8-bit colour step even for 13 frames stacked, but above 0 so MapLibre loads the frame. */
        private const val RADAR_PRELOAD_OPACITY = 0.001f
        private const val RADAR_FADE_MS = 150f

        /** A frame's id from its tile URL, which names it uniquely. */
        private fun radarLayerId(tileUrl: String) = RADAR_LAYER_PREFIX + Integer.toHexString(tileUrl.hashCode())

        /** How far from a Driving marker a tap still counts as on it. */
        private const val TAP_SLOP_DP = 14f

        /** The style layer id a [MapLayer] uses; its GeoJSON source has the same id, and its other layers start with it. */
        fun layerId(layer: MapLayer) = "calm-layer-" + layer.name.lowercase().replace('_', '-')

        private fun hex(color: Color) = String.format("#%06X", color.toArgb() and 0xFFFFFF)
    }
}

private fun LatLng.toMapLibre() = MlLatLng(lat, lng)
private fun LatLng.toPoint(): Point = Point.fromLngLat(lng, lat)
private fun List<LatLng>.toLineString(): LineString = LineString.fromLngLats(map { it.toPoint() })
/** MapLibre can hand back longitudes past ±180 when the world wraps; `:core` points can't hold those. */
private fun MlLatLng.toCore() = wrap().let { LatLng(it.latitude.coerceIn(-90.0, 90.0), it.longitude.coerceIn(-180.0, 180.0)) }
private fun CameraState.toMapLibre(): CameraPosition =
    CameraPosition.Builder().target(target.toMapLibre()).zoom(zoom).bearing(bearing).tilt(tilt).build()
