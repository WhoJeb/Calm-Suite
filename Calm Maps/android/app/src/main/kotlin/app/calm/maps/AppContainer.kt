package app.calm.maps

import android.content.Context
import app.calm.maps.core.search.Search
import app.calm.maps.data.location.LocationSource
import app.calm.maps.data.location.PlatformLocationSource
import app.calm.maps.data.offline.routes.RouteFiles
import app.calm.maps.data.offline.routes.RouteFilesPart
import app.calm.maps.data.routing.DriveTimes
import app.calm.maps.data.routing.OfflineFirstRouteProvider
import app.calm.maps.data.routing.OfflineFirstSpeedLimits
import app.calm.maps.data.routing.SpeedLimitProvider
import app.calm.maps.data.routing.ValhallaOnlineRouteProvider
import app.calm.maps.data.routing.ValhallaSpeedLimits
import app.calm.maps.data.places.CalmMapsDatabase
import app.calm.maps.data.places.SavedPlacesRepository
import app.calm.maps.data.places.savedPlaces
import app.calm.maps.data.search.CandidateSource
import app.calm.maps.data.search.CandidateSources
import app.calm.maps.data.search.OnPhoneIndexSource
import app.calm.maps.data.search.OwnPlacesSource
import app.calm.maps.data.index.AndroidSql
import app.calm.maps.data.index.HomeAddresses
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.CityPartBuilders
import app.calm.maps.data.search.NationalAddressSource
import app.calm.maps.data.search.OnlineLayers
import app.calm.maps.data.search.PhotonCandidateSource
import app.calm.maps.core.guidance.HookTurnList
import java.time.Clock

/**
 * The app's dependencies, made once per process and handed to screens by [CalmMapsApplication]. Repositories
 * plug in here as they are built (Room for places, lists, trips and settings; the search index files; camera
 * lists; Ferrostar's navigation service), each behind an interface so screens can be previewed with fakes.
 * Nothing here talks to a server: Calm Maps has none (ADR 0004).
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    /** The one clock: every `:core` rule takes `now` from here, so tests and previews can fix it. */
    val clock: Clock = Clock.systemDefaultZone()

    /** Search ranking and query parsing (pure `:core`) with the built-in aliases; screens add the user's own. */
    val search: Search = Search()

    /** Signed hook-turn intersections; the seeds are unverified (see [HookTurnList.MELBOURNE_CBD_SEEDS]). */
    val hookTurns: HookTurnList = HookTurnList.MELBOURNE_CBD_SEEDS

    /** Where the phone is: GPS and network, shared by every screen and the drive. */
    val location: LocationSource = PlatformLocationSource(appContext)

    /** City downloads' route files: the route areas on the phone, their routers and the job that builds them. */
    val routeFiles: RouteFiles = RouteFiles.get(appContext)

    /**
     * Routes from the phone's own Valhalla when the whole trip is in one downloaded route area, else from online
     * Valhalla (FOSSGIS by default), ADR 0007.
     */
    val routing: OfflineFirstRouteProvider = OfflineFirstRouteProvider(
        areas = routeFiles.areas::list,
        offline = routeFiles.routers::routes,
        online = ValhallaOnlineRouteProvider(),
    )

    /** Typical drive times on Home's Home and Work chips, kept a while so Home doesn't ask on every visit. */
    val driveTimes: DriveTimes = DriveTimes(routing, clock)

    /** Speed limits along a route, one `trace_attributes` call per route, on the phone where it can (ADR 0008 point 5). */
    val speedLimits: SpeedLimitProvider = OfflineFirstSpeedLimits(
        areas = routeFiles.areas::list,
        offline = routeFiles.routers::speedLimits,
        online = ValhallaSpeedLimits(),
    )

    /** The app's one Room database (ADR 0004 decision 7); it opens on first use, off the main thread. */
    val database: CalmMapsDatabase = CalmMapsDatabase.open(appContext)

    /** Saved places and lists, Home and Work, recents and taught aliases. Also what `SavedPlacesRepository.get()` gives. */
    val savedPlaces: SavedPlacesRepository = database.savedPlaces(clock).also(SavedPlacesRepository::install)

    /** The on-phone index: the home state's G-NAF addresses and each city download's places (ADR 0006 decision 2.2). */
    val onPhoneIndex: OnPhoneIndexSource = OnPhoneIndexSource(OnPhoneIndexSource.filesUnder(appContext.noBackupFilesDir), AndroidSql)

    /** The search layers on the phone: own places first, then the on-phone index. */
    val localSearch: CandidateSource = CandidateSources.of(OwnPlacesSource(savedPlaces::allStored), onPhoneIndex)

    /** The online search layer: Photon for places, the national address service for exact addresses (ADR 0006). */
    val onlineSearch: CandidateSource = OnlineLayers(PhotonCandidateSource(), NationalAddressSource())

    init {
        // A city download builds its search index and, in another Australian state, that state's addresses (ADR 0005).
        CityPartBuilders.register(OsmSearchBuilder(AndroidSql))
        CityPartBuilders.register(GnafAddressesBuilder(AndroidSql, homeState = { HomeAddresses.get(appContext).stateCode }))
        CityPartBuilders.register(RouteFilesPart(routeFiles))
    }

    // TODO(storage): TripRepository, SettingsRepository (Room, ADR 0004 decision 7).
    // TODO(driving): CameraListRepository (state readers + refresh schedule, ADR 0008) and RbtMarkerRepository.
}
