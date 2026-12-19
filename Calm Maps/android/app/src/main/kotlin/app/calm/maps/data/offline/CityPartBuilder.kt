package app.calm.maps.data.offline

import app.calm.maps.core.offline.Bbox
import java.io.File

/**
 * Builds one part of a city download after its map (ADR 0005 decision 2, steps 2–5): the search index
 * ([CityPart.SEARCH]), the addresses of a state that isn't the home state ([CityPart.ADDRESSES]) or the route files
 * ([CityPart.ROUTES]). The download job ([CityDownloadRun]) calls every registered builder, in the order of
 * [CityPart], once the map part is in place.
 *
 * **How to plug a builder in** (the search index work, ADR 0006):
 * 1. Implement this interface, with [part] set and [isAvailable] true.
 * 2. Register it once at app start: `CityPartBuilders.register(MySearchIndexBuilder(...))`. It replaces the no-op
 *    builder for that part.
 * 3. In [build], write your file(s) into [CityBuildJob.folder] (for search, `search.sqlite`: see
 *    [OfflineFiles.SEARCH_FILE]). That folder is `cities/<id>.building/`; the job moves the whole folder to
 *    `cities/<id>/` in one rename when every part is done, so never write to the finished folder yourself. Open the
 *    finished city's files from [OfflineFiles.cityDir].
 * 4. Report progress through [CityBuildJob.progress] (it drives the notification and the downloads screen), and stop
 *    early when [CityBuildJob.isStopped] turns true: the job runs again later.
 * 5. Return the part's size and a version (a source release such as `2026-11` for G-NAF). Every update rebuilds
 *    every part from scratch (no patches, ADR 0005 decision 3), so nothing is carried over from the last version.
 *
 * **Failure:** throw an [java.io.IOException] for "try again later" (no network, a dropped connection): the job
 * retries with back-off and runs the builder again from its start, so keep any resume state inside
 * [CityBuildJob.folder]. Any other exception marks just that part FAILED, with the exception's message shown on the
 * downloads screen; the map and the other parts still finish and are used.
 *
 * A builder throws [PartDeferred] when the part runs as a job of its own with other conditions (route files need
 * charging, ADR 0005 decision 2): the part shows as QUEUED with the exception's message, and that job updates it.
 *
 * The job runs on Wi-Fi by default (or any network if the user allows mobile data), usually as a user-initiated data
 * transfer job (about 6 hours guaranteed), but as a plain job it is stopped after about 10 minutes and run again, so a
 * builder must keep its progress in [CityBuildJob.folder] and carry on from it.
 */
interface CityPartBuilder {
    /** The part this builds: SEARCH, ADDRESSES or ROUTES. */
    val part: CityPart

    /** False for a builder that doesn't exist yet: the part stays NOT_STARTED and [build] is never called. */
    val isAvailable: Boolean

    suspend fun build(job: CityBuildJob): PartResult
}

/** What a [CityPartBuilder] gets: the city, the finished map, and where to put its output. */
class CityBuildJob(
    val cityId: String,
    val name: String,
    val area: Bbox,
    /** `cities/<id>.building/`: write the part's files here. */
    val folder: File,
    /** This download's new `map.pmtiles`, already complete. */
    val mapFile: File,
    /** Report progress in any unit (bytes, rows, steps); the screen shows done/total as a fraction. */
    val progress: suspend (done: Long, total: Long) -> Unit,
    val isStopped: () -> Boolean,
)

/** Thrown by [CityPartBuilder.build] when the part is built later by a job of its own; [message] says what it waits for. */
class PartDeferred(message: String) : Exception(message)

/** A finished part: its size on the phone and the version of its source data. */
data class PartResult(val sizeBytes: Long, val version: String?)

/** A placeholder until the real builder exists: the part is shown as "Not yet". */
class NoOpPartBuilder(override val part: CityPart) : CityPartBuilder {
    override val isAvailable = false
    override suspend fun build(job: CityBuildJob) = PartResult(0, null)
}

/** The builders the download job runs after the map, one per part. */
object CityPartBuilders {
    /** The parts built after the map, in the order they run. */
    val PARTS = listOf(CityPart.SEARCH, CityPart.ADDRESSES, CityPart.ROUTES)

    @Volatile
    private var builders: Map<CityPart, CityPartBuilder> = PARTS.associateWith(::NoOpPartBuilder)

    /** Installs [builder] for its part, replacing what was there. */
    fun register(builder: CityPartBuilder) {
        require(builder.part in PARTS) { "The map part is built by the download job itself" }
        synchronized(this) { builders = builders + (builder.part to builder) }
    }

    /** The builders in the order they run. */
    fun all(): List<CityPartBuilder> = PARTS.map { builders.getValue(it) }
}
