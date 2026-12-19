package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.Instant

/** How the phone gets one published file. */
sealed interface FeedRequest {
    data class Get(val url: String) : FeedRequest

    /** A JSON query POSTed to a search endpoint (Victoria's fixed cameras). */
    data class Post(val url: String, val jsonBody: String) : FeedRequest

    /** A file whose address changes with each issue: fetch [pageUrl], find the link with [findLink], then fetch that. */
    data class LinkedFrom(val pageUrl: String, val findLink: (page: ByteArray) -> String?) : FeedRequest

    /**
     * An Overpass API query (OpenStreetMap), sent as a GET with the query as `data`, to each of [endpoints] in turn
     * until one gives an answer the reader takes. Overpass sends no ETag, so it is fetched whole each time (about 100 KB).
     */
    data class Overpass(val query: String, val endpoints: List<String>) : FeedRequest {
        /** One URL per endpoint, in the order to try them. */
        fun urls(): List<String> {
            val data = java.net.URLEncoder.encode(query, Charsets.UTF_8)
            return endpoints.map { "$it?data=$data" }
        }
    }
}

/**
 * One file a state publishes, and the `:core` reader that turns it into Alerts (ADR 0008 point 2).
 *
 * @property id stable, used for the phone's cached copy.
 * @property name what the file is, for the Driving data screen.
 */
class CameraFeed(
    val id: String,
    val state: AuState,
    val name: String,
    val request: FeedRequest,
    val licence: Licence,
    private val reader: (bytes: ByteArray, fetchedAt: Instant, licence: Licence) -> List<Alert>,
) {
    /** Alerts from the file's bytes; throws [CameraListFormatException] when the file isn't what the reader knows. */
    fun read(bytes: ByteArray, fetchedAt: Instant): List<Alert> = reader(bytes, fetchedAt, licence)
}

/**
 * Where a state publishes which mobile camera sites were actually used, and on which days (SA's yearly camera offence
 * reports, ADR 0008 amendment "Hotspots from where cameras were used"). Fetched monthly, on Wi-Fi only (the files are
 * about 10 MB each), and kept on the phone as a small per-code list of days ([MobileCameraUsage.encode]).
 *
 * @property id stable, for the phone's cached copies (`<id>:<year>`).
 * @property sitesFeed the [CameraFeed] whose sites the codes belong to; [codesBySite] reads its saved copy.
 * @property listingUrl a page naming the yearly files; [files] reads it into (year, URL), newest first.
 * @property keepFiles how many of the newest yearly files cover [HotspotWindow.LONGEST].
 */
class CameraUsageFeed(
    val id: String,
    val sitesFeed: String,
    val name: String,
    val listingUrl: String,
    val licence: Licence,
    val keepFiles: Int,
    val files: (listing: ByteArray) -> List<Pair<Int, String>>,
    val codesBySite: (sitesList: ByteArray) -> Map<String, List<String>>,
    /** One yearly file's CSV, streamed (unzipped on the way). Throws [CameraListFormatException] on a format change. */
    val read: (csv: java.io.InputStream) -> MobileCameraUsage,
)

/**
 * Everything the phone fetches for one state.
 *
 * @property credit the attribution line the licence asks for (ADR 0008 point 8).
 * @property note why some lists are missing, shown under the state on the Driving data screen.
 * @property usage where the state says which mobile sites were used; null when it publishes only approved sites, which
 *   are then drawn only at street-level zoom.
 */
data class StateCameraSource(
    val state: AuState,
    val feeds: List<CameraFeed>,
    val credit: String,
    val note: String = "",
    val usage: CameraUsageFeed? = null,
) {
    /** No open licence: used on this phone for its owner only, never passed on (ADR 0008 consequences). */
    val personalUseOnly: Boolean get() = feeds.any { it.licence == Licence.PERSONAL_USE }
}

/** Each state's published camera lists, as the phone fetches them (ADR 0008, spec "Camera data, state by state"). */
object CameraFeeds {
    const val ACT_URL = "https://www.data.act.gov.au/resource/426s-vdu4.csv?\$limit=5000"

    private val sources: Map<AuState, StateCameraSource> = listOf(
        StateCameraSource(
            AuState.VIC,
            listOf(
                CameraFeed(
                    "vic-fixed", AuState.VIC, "Fixed and red-light cameras",
                    FeedRequest.Post(VicCameraReader.FIXED_URL, VicCameraReader.FIXED_QUERY), Licence.CC_BY_4_0,
                    VicCameraReader::readFixed,
                ),
                CameraFeed(
                    "vic-mobile", AuState.VIC, "Approved mobile camera sites (monthly)",
                    FeedRequest.LinkedFrom(VicCameraReader.MOBILE_PAGE_URL, VicCameraReader::findMobileListUrl), Licence.CC_BY_4_0,
                    VicCameraReader::readMobileSites,
                ),
            ),
            credit = "Cameras Save Lives, State of Victoria (data.vic.gov.au), CC BY 4.0",
            note = "Distracted driver and seatbelt camera sites aren't read yet.",
        ),
        StateCameraSource(
            AuState.NSW,
            listOf(
                CameraFeed("nsw-fixed", AuState.NSW, "Fixed speed cameras", FeedRequest.Get(NSW_FIXED), Licence.CC_BY, NswCameraReader::readFixed),
                CameraFeed("nsw-red-light-speed", AuState.NSW, "Red-light speed cameras", FeedRequest.Get(NSW_RED_LIGHT), Licence.CC_BY, NswCameraReader::readRedLightSpeed),
                CameraFeed("nsw-mobile", AuState.NSW, "Mobile camera locations", FeedRequest.Get(NSW_MOBILE), Licence.CC_BY, NswCameraReader::readMobile),
            ),
            credit = "Transport for NSW (data.nsw.gov.au), CC BY",
        ),
        StateCameraSource(
            AuState.QLD,
            listOf(
                CameraFeed("qld-mobile", AuState.QLD, "Active mobile camera sites", FeedRequest.Get(QLD_MOBILE), Licence.CC_BY_4_0, QldCameraReader::readMobileSites),
                CameraFeed("qld-trailer", AuState.QLD, "Camera trailer sites", FeedRequest.Get(QLD_TRAILER), Licence.CC_BY_4_0, QldCameraReader::readTrailerSites),
            ),
            credit = "Queensland Police Service (data.qld.gov.au), CC BY 4.0",
            note = "Fixed cameras aren't published as a list.",
        ),
        StateCameraSource(
            AuState.SA,
            listOf(
                CameraFeed("sa-mobile", AuState.SA, "Approved mobile camera locations", FeedRequest.Get(SaCameraReader.MOBILE_URL), Licence.CC_BY, SaCameraReader::readMobileSites),
                // SA Police's own fixed camera list is behind a bot check, and the fines data has no coordinates.
                CameraFeed(
                    "sa-fixed", AuState.SA, "Fixed and red-light cameras (OpenStreetMap)",
                    FeedRequest.Overpass(OsmCameraReader.query("AU-SA"), listOf(OsmCameraReader.OVERPASS_URL, OsmCameraReader.OVERPASS_FALLBACK_URL)),
                    Licence.ODBL,
                ) { b, t, l -> OsmCameraReader.read(b, t, l, AlertSource.SA, "sa-fixed") },
            ),
            credit = "South Australia Police (data.sa.gov.au), CC BY; fixed cameras © OpenStreetMap contributors, ODbL",
            note = "Fixed cameras come from OpenStreetMap and may miss new or moved cameras. SA Police's daily mobile list is " +
                "behind a bot check the phone can't pass.",
            usage = CameraUsageFeed(
                id = "sa-usage",
                sitesFeed = "sa-mobile",
                name = "Where mobile cameras were used (camera offence reports, monthly on Wi-Fi)",
                listingUrl = SaCameraOffenceReader.PACKAGE_URL,
                licence = Licence.CC_BY,
                // Financial years run July to June: any 24 months fall within three of them.
                keepFiles = 3,
                files = SaCameraOffenceReader::offenceReportUrls,
                codesBySite = SaCameraReader::codesBySite,
                read = SaCameraOffenceReader::readMobileUsage,
            ),
        ),
        StateCameraSource(
            AuState.WA,
            listOf(
                CameraFeed("wa", AuState.WA, "Red-light, fixed and average speed cameras", FeedRequest.Get(WaCameraReader.PAGE_URL), Licence.PERSONAL_USE) { b, t, l ->
                    WaCameraReader.read(b, t, l)
                },
            ),
            credit = "WA Police Force (wa.gov.au), no open licence, personal use",
            note = "The weekly mobile camera list isn't published in a form the phone can read.",
        ),
        StateCameraSource(
            AuState.TAS, emptyList(), credit = "",
            note = "Tasmania's camera list is behind a bot check the phone can't pass.",
        ),
        StateCameraSource(
            AuState.ACT,
            listOf(CameraFeed("act", AuState.ACT, "All traffic cameras", FeedRequest.Get(ACT_URL), Licence.CC_BY_4_0, ActCameraReader::read)),
            credit = "ACT Government (data.act.gov.au), CC BY 4.0",
        ),
        StateCameraSource(
            AuState.NT, emptyList(), credit = "",
            note = "The NT's fixed camera list is behind a bot check the phone can't pass. Mobile cameras aren't published.",
        ),
    ).associateBy { it.state }

    fun forState(state: AuState): StateCameraSource = sources.getValue(state)

    private const val NSW_BASE = "https://opendata.transport.nsw.gov.au/data/dataset/fb34bd89-443a-448c-a4a5-7c8caab70c44/resource"
    private const val NSW_FIXED = "$NSW_BASE/bcf2f6f4-ecfb-40e1-a807-0d5eb5f51507/download/fixed-speed-cameras_1.csv"
    private const val NSW_RED_LIGHT = "$NSW_BASE/debd70a9-f9f4-471c-81ae-c84098576ea6/download/red-light-speed-cameras_1.csv"
    private const val NSW_MOBILE = "$NSW_BASE/b4e0c74e-10a6-48e8-8421-2cd0294af6ae/download/mobile-speed-camera-locations-january-2022.csv"
    private const val QLD_BASE = "https://open-crime-data.s3-ap-southeast-2.amazonaws.com/Crime%20Statistics"
    private const val QLD_MOBILE = "$QLD_BASE/QPSActive_parkedMSCamera.csv"
    private const val QLD_TRAILER = "$QLD_BASE/RSCT_sites.csv"
}

/**
 * How many published sites are only a street and suburb, not yet matched to road sections, so not drawn
 * (ADR 0008 point 3). Shown in Layers until city downloads can place them.
 */
fun unmatchedSiteCount(alerts: List<Alert>): Int = alerts.count { it.shape is AlertShape.StreetInSuburb }
