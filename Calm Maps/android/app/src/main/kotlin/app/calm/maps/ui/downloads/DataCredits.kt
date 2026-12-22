package app.calm.maps.ui.downloads

import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.index.IndexCredits
import app.calm.maps.data.routing.RoutingSettings
import app.calm.maps.data.search.PhotonCandidateSource
import app.calm.maps.ui.map.MapSources

/**
 * The data the app uses and the credit each source's licence asks for, for the Credits sheet on the Offline maps
 * screen. The lines come from where each source is used ([MapSources], [IndexCredits], [CameraFeeds]), so a change
 * there shows here.
 *
 * @property source who, as the sheet's row title.
 * @property use what the app takes from it.
 * @property line the credit, worded as the source asks.
 * @property licence the licence, when [line] doesn't already name it.
 */
data class DataCredit(val source: String, val use: String, val line: String, val licence: String? = null)

object DataCredits {
    val all: List<DataCredit> = buildList {
        add(
            DataCredit(
                "OpenStreetMap", "Streets, places and their details, in the map and in search",
                "© OpenStreetMap contributors", "Open Database Licence (ODbL) 1.0, openstreetmap.org/copyright",
            ),
        )
        add(DataCredit("Protomaps", "The map's tiles, online and in city downloads", MapSources.BASEMAP_ATTRIBUTION))
        add(
            DataCredit(
                "G-NAF", "Every street address in Australia, for exact address search", IndexCredits.GNAF,
                "Open G-NAF End User Licence Agreement (based on CC BY 4.0): ${IndexCredits.GNAF_LICENCE_URL}",
            ),
        )
        add(DataCredit("Esri", "The satellite map (online only)", MapSources.SATELLITE_ATTRIBUTION))
        for (state in AuState.entries) {
            val source = CameraFeeds.forState(state)
            if (source.credit.isEmpty()) continue
            add(
                DataCredit(
                    "Cameras, ${state.fullName}", source.feeds.joinToString(", ") { it.name },
                    source.credit, source.feeds.map { it.licence.name }.distinct().joinToString(", "),
                ),
            )
        }
        add(
            DataCredit(
                "Photon", "Online search when nothing on the phone matches",
                "Photon by komoot (${PhotonCandidateSource.BASE_URL.removePrefix("https://")}), with OpenStreetMap data",
            ),
        )
        add(
            DataCredit(
                "National Address Points", "Online search for exact Australian addresses",
                "Digital Atlas of Australia (Geoscience Australia). " + IndexCredits.GNAF,
            ),
        )
        add(
            DataCredit(
                "FOSSGIS", "Online directions and speed limits",
                "Valhalla on FOSSGIS e.V.'s public server (${RoutingSettings.DEFAULT_VALHALLA_BASE_URL.removePrefix("https://")}), " +
                    "with OpenStreetMap data",
            ),
        )
        add(
            DataCredit(
                "RainViewer", "The rain radar layer (past two hours)",
                "${app.calm.maps.ui.map.MapSources.RAIN_RADAR_ATTRIBUTION} (rainviewer.com), free for personal use",
            ),
        )
        add(
            DataCredit(
                "Natural Earth", "Country and state borders for offline routing (which side of the road)",
                "Made with Natural Earth, public domain",
            ),
        )
    }
}
