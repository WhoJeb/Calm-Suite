package app.calm.maps.ui.map

/**
 * Where the map's tiles come from, and the credit each needs. Nothing here takes a key or costs anything.
 *
 * The map styles themselves are `assets/styles/meridian-*.json`, built by `tools/map-style/build_styles.py`.
 */
object MapSources {
    /**
     * The Protomaps build itself, over HTTPS: city downloads cut their `map.pmtiles` from it by range requests
     * (`data/offline`), the documented way to use a build (`pmtiles extract`). They fetch only a city's tiles, merged
     * into few requests, once per download or monthly update: far less than browsing the same area online.
     */
    const val BUILD_URL = "https://build.protomaps.com/20260811.pmtiles"

    /**
     * The simple map's tiles when no city download covers the area: Protomaps' basemap (OpenStreetMap, ODbL) as
     * one PMTiles archive, read by HTTP range requests through MapLibre Native's `pmtiles://` support.
     *
     * The one setting for the online map: change it here. It points at a dated Protomaps build. Daily builds are
     * deleted after a week, but the last build of each schema version is kept, and 20260811 is the last 4.15.1
     * build. Protomaps discourages hotlinking its builds, so this is a fallback for one phone, not a CDN: city
     * downloads (ADR 0005) are the real map, and a `pmtiles://file://...` URL for one goes here the same way.
     */
    const val BASEMAP_URL = "pmtiles://$BUILD_URL"

    /**
     * The pinned build's date. City downloads are cut from the newest build instead (`data/offline/NewestSources`),
     * falling back to this one when Protomaps' build list can't be read; each records the build it was really cut from.
     */
    val BUILD_VERSION: String = BUILD_URL.substringAfterLast('/').substringBefore('.')

    /**
     * Protomaps' public list of kept builds (free, no key): each build's date and basemap schema version
     * (ADR 0005 amendment 2026-12-20 (2)).
     */
    const val BUILDS_LIST_URL = "https://build-metadata.protomaps.dev/builds.json"

    /** The basemap schema the map styles are made for: only builds on this major version are used. */
    const val SCHEMA_MAJOR = 4

    /** A dated build's URL: `20261219` → `https://build.protomaps.com/20261219.pmtiles`. */
    fun buildUrl(version: String): String = "https://build.protomaps.com/$version.pmtiles"

    /** The style's `protomaps` source for a downloaded city's map file. */
    fun localBasemapUrl(path: String): String = "pmtiles://file://$path"

    /** The satellite base map: Esri World Imagery raster tiles (online only). Needs [SATELLITE_ATTRIBUTION] shown. */
    const val SATELLITE_TILES = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"

    const val BASEMAP_ATTRIBUTION = "Protomaps · © OpenStreetMap contributors"

    /** Esri's required credit, as the service publishes it, plus "Powered by Esri". */
    const val SATELLITE_ATTRIBUTION =
        "Powered by Esri · Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community"

    /**
     * The rain radar's credit, as RainViewer's free API asks ("Weather data by RainViewer", linking to rainviewer.com).
     * Same text as `data.weather.RainViewer.CREDIT`.
     */
    const val RAIN_RADAR_ATTRIBUTION = "Weather data by RainViewer"

    /** The credit line a screen draws over the map (MapLibre's own attribution button is off). */
    fun attribution(baseMap: BaseMap, rainRadar: Boolean = false): String {
        val base = when (baseMap) {
            BaseMap.SIMPLE -> BASEMAP_ATTRIBUTION
            BaseMap.SATELLITE -> "$SATELLITE_ATTRIBUTION · $BASEMAP_ATTRIBUTION"
        }
        return if (rainRadar) "$RAIN_RADAR_ATTRIBUTION · $base" else base
    }
}
