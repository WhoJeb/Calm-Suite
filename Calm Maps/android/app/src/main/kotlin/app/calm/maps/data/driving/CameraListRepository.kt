package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.CameraFeed
import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.driving.CameraListFormatException
import app.calm.maps.core.driving.FeedRequest
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.SiteMatches
import app.calm.maps.core.driving.StateCameraSource
import app.calm.maps.core.driving.isCameraListDue
import app.calm.maps.core.driving.unmatchedSiteCount
import app.calm.maps.core.geo.AuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.Instant

/**
 * One state's camera lists as the Driving data screen shows them.
 *
 * @property lastUpdated when the newest good copy was downloaded; null when there is none yet.
 * @property stale the last try failed, or the format changed: the last good copy is still in use.
 * @property error what went wrong last, in a few words.
 */
data class StateDrivingStatus(
    val source: StateCameraSource,
    val enabled: Boolean,
    val lastUpdated: Instant?,
    val stale: Boolean,
    val error: String?,
    val updating: Boolean,
    val alertCount: Int,
    val unmatchedCount: Int,
    val shownSiteCount: Int = 0,
    val needDownloadCount: Int = unmatchedCount,
) {
    val state: AuState get() = source.state

    /** Street-and-suburb sites that can't be placed even with their suburb downloaded. */
    val notFoundCount: Int get() = unmatchedCount - needDownloadCount
}

/**
 * Every enabled state's camera Alerts, and each state's status. Street-and-suburb sites matched to a downloaded city's
 * roads are in [alerts] as road sections (one Alert per stretch, ADR 0008 point 3); unmatched ones stay as they were
 * published, and are never drawn.
 */
data class DrivingDataSnapshot(val alerts: List<Alert>, val states: List<StateDrivingStatus>) {
    private val enabled get() = states.filter { it.enabled }

    /** Sites named only by street and suburb that aren't on the map. */
    val unmatchedCount: Int get() = enabled.sumOf { it.unmatchedCount }

    /** Street-and-suburb sites drawn on the map. */
    val shownSiteCount: Int get() = enabled.sumOf { it.shownSiteCount }

    /** Unmatched sites whose suburbs aren't in any city download yet. */
    val needDownloadCount: Int get() = enabled.sumOf { it.needDownloadCount }

    /** Unmatched sites whose suburb is downloaded but has no such street (or the list gave no suburb). */
    val notFoundCount: Int get() = enabled.sumOf { it.notFoundCount }

    companion object {
        val EMPTY = DrivingDataSnapshot(emptyList(), emptyList())
    }
}

/**
 * The phone's camera lists (ADR 0008 point 2): downloads each enabled state's published files with the `:core`
 * readers, keeps the last good copy of each ([CameraListStore]), and marks a state stale, never empty, when a
 * download fails or a file's format changes.
 *
 * The daily worker calls [refreshDue]; the Driving data screen calls [refreshLater] for "Update now".
 */
class CameraListRepository(
    private val store: CameraListStore,
    private val http: FeedHttp,
    private val settings: DrivingSettings,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val sources: (AuState) -> StateCameraSource = CameraFeeds::forState,
    /** Places street-and-suburb sites on the downloaded cities' roads; null leaves them all unmatched. */
    private val matcher: StreetSiteMatcher? = null,
) {
    private data class Internal(
        val records: Map<String, FeedRecord> = emptyMap(),
        val alerts: Map<String, List<Alert>> = emptyMap(),
        val matches: Map<String, SiteMatches> = emptyMap(),
        val updating: Set<AuState> = emptySet(),
        val loaded: Boolean = false,
    )

    private val internal = MutableStateFlow(Internal())
    private val refreshLock = Mutex()
    private val loadLock = Mutex()

    /** Updates whenever a list is loaded or fetched, or a state is turned on or off. */
    val data: Flow<DrivingDataSnapshot> = combine(internal, settings.enabledStates) { i, enabled -> build(i, enabled) }

    /** The snapshot as it is now. */
    fun current(): DrivingDataSnapshot = build(internal.value, settings.enabledStates.value)

    /** Reads every cached copy (all states, so turning one back on shows its last copy at once). Runs once. */
    suspend fun load() = loadLock.withLock {
        if (internal.value.loaded) return@withLock
        withContext(Dispatchers.IO) {
            var records = store.records()
            val alerts = mutableMapOf<String, List<Alert>>()
            for (feed in AuState.entries.flatMap { sources(it).feeds }) {
                val record = records[feed.id] ?: continue
                val bytes = store.readCopy(feed.id) ?: continue
                val fetchedAt = record.fetchedAtMs?.let(Instant::ofEpochMilli) ?: continue
                try {
                    alerts[feed.id] = feed.read(bytes, fetchedAt)
                } catch (e: CameraListFormatException) {
                    // The app's reader changed and no longer reads the saved copy: stale until the next download.
                    val stale = record.copy(stale = true, error = "Saved copy no longer reads")
                    records = records + (feed.id to stale)
                }
            }
            val matches = alerts.mapNotNull { (id, list) -> matchFeed(id, records[id], list)?.let { id to it } }.toMap()
            internal.update { it.copy(records = records, alerts = it.alerts + alerts, matches = it.matches + matches, loaded = true) }
        }
    }

    /** Which city files the matches were made against; changes when a download finishes, updates or goes. */
    fun citiesStamp(): String = matcher?.citiesStamp().orEmpty()

    /**
     * Matches every list's street-and-suburb sites again, for when the city downloads change (a download finishes,
     * is updated or deleted). Lists whose cities haven't changed reuse their last result.
     */
    suspend fun rematch() {
        load()
        refreshLock.withLock {
            withContext(Dispatchers.IO) {
                val i = internal.value
                val matches = i.alerts.mapNotNull { (id, list) -> matchFeed(id, i.records[id], list)?.let { id to it } }.toMap()
                internal.update { it.copy(matches = it.matches + matches) }
            }
        }
    }

    private fun matchFeed(feedId: String, record: FeedRecord?, alerts: List<Alert>): SiteMatches? {
        val m = matcher ?: return null
        val fetchedAt = record?.fetchedAtMs?.let(Instant::ofEpochMilli) ?: return null
        return runCatching { m.match(feedId, fetchedAt, alerts) }.getOrNull()
    }

    /** Fetches every enabled state whose lists are due (ADR 0008's schedule, `isCameraListDue`). */
    suspend fun refreshDue() {
        load()
        val now = clock.instant()
        for (state in settings.enabledStates.value) {
            if (isCameraListDue(state, lastChecked(state), now)) refresh(state)
        }
    }

    /** "Update now": fetches [state] in the background, whatever the schedule says. */
    fun refreshLater(state: AuState) {
        scope.launch { refresh(state) }
    }

    /** Fetches every list [state] publishes. Never throws for a network or format problem; it is recorded instead. */
    suspend fun refresh(state: AuState) {
        load()
        refreshLock.withLock {
            internal.update { it.copy(updating = it.updating + state) }
            try {
                for (feed in sources(state).feeds) withContext(Dispatchers.IO) { refreshFeed(feed) }
            } finally {
                internal.update { it.copy(updating = it.updating - state) }
            }
        }
    }

    /** When [state]'s lists were all last confirmed current; null if any never was. */
    private fun lastChecked(state: AuState): Instant? {
        val feeds = sources(state).feeds
        if (feeds.isEmpty()) return clock.instant() // nothing to fetch, never due
        val checks = feeds.map { internal.value.records[it.id]?.checkedAtMs ?: return null }
        return Instant.ofEpochMilli(checks.min())
    }

    private fun refreshFeed(feed: CameraFeed) {
        val now = clock.instant()
        val old = internal.value.records[feed.id] ?: FeedRecord()
        val haveCopy = feed.id in internal.value.alerts

        fun record(updated: FeedRecord, alerts: List<Alert>? = null) {
            store.saveRecord(feed.id, updated)
            val matches = alerts?.let { matchFeed(feed.id, updated, it) }
            internal.update {
                it.copy(
                    records = it.records + (feed.id to updated),
                    alerts = if (alerts != null) it.alerts + (feed.id to alerts) else it.alerts,
                    matches = when {
                        alerts == null -> it.matches
                        matches != null -> it.matches + (feed.id to matches)
                        else -> it.matches - feed.id
                    },
                )
            }
        }
        fun failed(why: String) = record(old.copy(stale = true, error = why))

        try {
            val call = when (val request = feed.request) {
                is FeedRequest.Get -> conditional(FeedCall(request.url), old, haveCopy)
                is FeedRequest.Post -> FeedCall(request.url, postJson = request.jsonBody)
                is FeedRequest.LinkedFrom -> {
                    val page = http.execute(FeedCall(request.pageUrl))
                    if (page.code != 200) return failed("Couldn't download (HTTP ${page.code})")
                    val link = request.findLink(page.body) ?: return failed("The list's page has changed")
                    conditional(FeedCall(link), old, haveCopy)
                }
            }
            val response = http.execute(call)
            when {
                response.code == 304 && haveCopy ->
                    record(old.copy(checkedAtMs = now.toEpochMilli(), stale = false, error = null))
                response.code == 200 -> {
                    val alerts = feed.read(response.body, now)
                    if (alerts.isEmpty()) return failed("The list came back empty")
                    store.writeCopy(feed.id, response.body)
                    record(
                        FeedRecord(
                            fetchedAtMs = now.toEpochMilli(),
                            checkedAtMs = now.toEpochMilli(),
                            etag = response.etag,
                            lastModified = response.lastModified,
                            url = call.url,
                        ),
                        alerts,
                    )
                }
                else -> failed("Couldn't download (HTTP ${response.code})")
            }
        } catch (e: CameraListFormatException) {
            failed("The list's format changed")
        } catch (e: IOException) {
            failed("Couldn't download (${e.javaClass.simpleName})")
        }
    }

    /** Asks only for a change when we hold a copy from the same address. */
    private fun conditional(call: FeedCall, old: FeedRecord, haveCopy: Boolean): FeedCall =
        if (haveCopy && old.url == call.url) call.copy(ifNoneMatch = old.etag, ifModifiedSince = old.lastModified) else call

    /** A feed's Alerts as drawn: matched sites as their road sections in place of the published street and suburb. */
    private fun shown(i: Internal, feedId: String): List<Alert> {
        val published = i.alerts[feedId].orEmpty()
        val matches = i.matches[feedId] ?: return published
        val placed = matches.matched.mapTo(HashSet()) { SiteMatches.siteIdOf(it.id) }
        return published.filterNot { it.shape is AlertShape.StreetInSuburb && it.id in placed } + matches.matched
    }

    private fun build(i: Internal, enabled: Set<AuState>): DrivingDataSnapshot {
        val states = AuState.entries.map { state ->
            val source = sources(state)
            val records = source.feeds.mapNotNull { i.records[it.id] }
            val alerts = source.feeds.flatMap { i.alerts[it.id].orEmpty() }
            val matches = source.feeds.mapNotNull { f -> i.matches[f.id]?.takeIf { f.id in i.alerts } }
            val unmatched = unmatchedSiteCount(alerts) - matches.sumOf { it.shownCount }
            StateDrivingStatus(
                source = source,
                enabled = state in enabled,
                lastUpdated = records.mapNotNull { it.fetchedAtMs }.maxOrNull()?.let(Instant::ofEpochMilli),
                stale = records.any { it.stale },
                error = records.firstNotNullOfOrNull { it.error },
                updating = state in i.updating,
                alertCount = alerts.size,
                unmatchedCount = unmatched,
                shownSiteCount = matches.sumOf { it.shownCount },
                needDownloadCount = unmatched - matches.sumOf { it.notFoundCount },
            )
        }
        val alerts = AuState.entries.filter { it in enabled }.flatMap { s -> sources(s).feeds.flatMap { shown(i, it.id) } }
        return DrivingDataSnapshot(alerts, states)
    }
}
