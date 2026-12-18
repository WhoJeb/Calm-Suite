package app.calm.maps

import android.content.Context
import app.calm.maps.core.search.Search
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

    /** Search ranking and query parsing (pure `:core`); the layers that feed it candidates come later. */
    val search: Search = Search()

    /** Signed hook-turn intersections; the seeds are unverified (see [HookTurnList.MELBOURNE_CBD_SEEDS]). */
    val hookTurns: HookTurnList = HookTurnList.MELBOURNE_CBD_SEEDS

    // TODO(storage): PlaceRepository, SavedListRepository, TripRepository, SettingsRepository (Room, ADR 0004 decision 7).
    // TODO(search): OnPhoneIndex (city downloads' search.sqlite, gnaf.sqlite) and OnlineSearch (Photon, Stadia), ADR 0006.
    // TODO(driving): CameraListRepository (state readers + refresh schedule, ADR 0008) and RbtMarkerRepository.
}
