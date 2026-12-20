package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.CameraFeed
import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.driving.CameraListFormatException
import app.calm.maps.core.driving.CameraUsageFeed
import app.calm.maps.core.driving.HotspotWindow
import app.calm.maps.core.driving.MobileCameraUsage
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.isCameraUsageDue
import app.calm.maps.core.driving.usedDaysBySite
import app.calm.maps.core.driving.withCameraUsage
import app.calm.maps.core.driving.FeedRequest
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.SiteMatches
import app.calm.maps.core.driving.StateCameraSource
import app.calm.maps.core.driving.isCameraListDue
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.drivingDataForDownload
import app.calm.maps.core.driving.unmatchedSiteCount
import app.calm.maps.core.geo.AuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipInputStream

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
    /** Where the state says mobile cameras were used (SA); null when it publishes approved sites only. */
    val usage: HotspotUsageStatus? = null,
    /** The state's lists have mobile sites but no usage data: they show only when zoomed in. */
    val approvedOnlyMobile: Boolean = false,
    /** Of [shownSiteCount], the sites drawn because cameras were used there in the hotspot window. */
    val usedShownCount: Int = 0,
    /** The kinds of camera in the state's saved lists, for a city download's camera line. */
    val types: Set<AlertType> = emptySet(),
) {
    val state: AuState get() = source.state

    /** Street-and-suburb sites that can't be placed even with their suburb downloaded. */
    val notFoundCount: Int get() = unmatchedCount - needDownloadCount
}

/**
 * A state's data on where mobile cameras were used, for the Driving data screen.
 *
 * @property latestDay the newest day in the data; the hotspot window counts back from it. Null before the first download.
 * @property sitesUsed how many of the state's mobile sites were used in [window].
 */
data class HotspotUsageStatus(
    val name: String,
    val latestDay: LocalDate?,
    val window: HotspotWindow,
    val sitesUsed: Int,
    val lastChecked: Instant?,
    val stale: Boolean,
    val error: String?,
)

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

    /** Drawn sites where cameras were used in the hotspot window (states with usage data). */
    val usedShownCount: Int get() = enabled.sumOf { it.usedShownCount }

    /** Drawn sites from approved-only lists (no usage data), which show only when zoomed in. */
    val zoomedInOnlyCount: Int get() = enabled.filter { it.approvedOnlyMobile }.sumOf { it.shownSiteCount }

    /** The hotspot window, when an enabled state has usage data to apply it to; null otherwise. */
    val hotspotWindow: HotspotWindow? get() = enabled.firstNotNullOfOrNull { s -> s.usage?.takeIf { it.latestDay != null }?.window }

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
    /** Whether the phone is on Wi-Fi (an unmetered network) now: camera usage files are only fetched then. */
    private val unmetered: () -> Boolean = { false },
    /** How camera usage files are fetched (a bigger size cap than the lists). */
    private val usageHttp: FeedHttp = http,
    /** How OpenStreetMap's Overpass API is asked ([FeedRequest.Overpass]): its own User-Agent and a longer wait. */
    private val overpassHttp: FeedHttp = http,
) {
    private data class Internal(
        val records: Map<String, FeedRecord> = emptyMap(),
        val alerts: Map<String, List<Alert>> = emptyMap(),
        val matches: Map<String, SiteMatches> = emptyMap(),
        val updating: Set<AuState> = emptySet(),
        val loaded: Boolean = false,
        /** Each yearly usage file read, by its copy id (`sa-usage-2026`). */
        val usageParts: Map<String, MobileCameraUsage> = emptyMap(),
        /** Each usage feed's sites and their location codes, from its sites list's copy, by usage feed id. */
        val siteCodes: Map<String, Map<String, List<String>>> = emptyMap(),
    )

    private val internal = MutableStateFlow(Internal())
    private val refreshLock = Mutex()
    private val loadLock = Mutex()

    /**
     * Updates whenever a list is loaded or fetched, or a state is turned on or off. Put together off the main thread:
     * with SA's street sites and camera usage on the phone, a snapshot is thousands of alerts.
     */
    val data: Flow<DrivingDataSnapshot> = combine(
        internal, settings.enabledStates, settings.hotspotWindow, settings.showAllApprovedSites,
    ) { i, enabled, window, showAll -> build(i, enabled, window, showAll) }.flowOn(Dispatchers.Default)

    /** The snapshot as it is now. */
    fun current(): DrivingDataSnapshot =
        build(internal.value, settings.enabledStates.value, settings.hotspotWindow.value, settings.showAllApprovedSites.value)

    private val usageFeeds: List<CameraUsageFeed> get() = AuState.entries.mapNotNull { sources(it).usage }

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
            val parts = mutableMapOf<String, MobileCameraUsage>()
            val codes = mutableMapOf<String, Map<String, List<String>>>()
            for (usage in usageFeeds) {
                for (id in records.keys.filter { isUsagePart(usage, it) }) {
                    val bytes = store.readCopy(id) ?: continue
                    runCatching { MobileCameraUsage.decode(bytes) }.onSuccess { parts[id] = it }
                }
                store.readCopy(usage.sitesFeed)?.let { list -> runCatching { usage.codesBySite(list) }.onSuccess { codes[usage.id] = it } }
            }
            internal.update {
                it.copy(
                    records = records, alerts = it.alerts + alerts, matches = it.matches + matches, loaded = true,
                    usageParts = it.usageParts + parts, siteCodes = it.siteCodes + codes,
                )
            }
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

    /**
     * Fetches every enabled state whose lists are due (ADR 0008's schedule, `isCameraListDue`), and, on Wi-Fi, whose
     * camera usage files are due (monthly, `isCameraUsageDue`).
     */
    suspend fun refreshDue() {
        load()
        val now = clock.instant()
        for (state in settings.enabledStates.value) {
            if (isCameraListDue(state, lastChecked(state), now)) refresh(state)
            val usage = sources(state).usage ?: continue
            val checked = internal.value.records[usage.id]?.checkedAtMs?.let(Instant::ofEpochMilli)
            if (isCameraUsageDue(checked, now) && unmetered()) refreshUsage(state)
        }
    }

    /** "Update now": fetches [state] in the background, whatever the schedule says; its usage files too, on Wi-Fi. */
    fun refreshLater(state: AuState) {
        scope.launch {
            refresh(state)
            if (sources(state).usage != null && unmetered()) refreshUsage(state)
        }
    }

    /**
     * A city download's driving data (ADR 0008 amendment 2026-12-20): every camera list of [states] and their camera
     * usage files, whatever the schedule and on whatever network the download runs on, skipping what was confirmed
     * current within the day ([drivingDataForDownload]). Never throws for a network or format problem: it is recorded,
     * and the last good copies stay.
     */
    suspend fun refreshForDownload(states: Set<AuState>) {
        load()
        fun lastChecked(id: String) = internal.value.records[id]?.checkedAtMs?.let(Instant::ofEpochMilli)
        for (state in states.sortedBy { it.ordinal }) {
            refreshLock.withLock {
                // Decided under the lock, so a fetch that just finished elsewhere (turning the state on) counts.
                val feeds = drivingDataForDownload(setOf(state), ::lastChecked, clock.instant(), sources).feeds
                if (feeds.isEmpty()) return@withLock
                internal.update { it.copy(updating = it.updating + state) }
                try {
                    for (feed in feeds) withContext(Dispatchers.IO) { refreshFeed(feed) }
                } finally {
                    internal.update { it.copy(updating = it.updating - state) }
                }
            }
            if (drivingDataForDownload(setOf(state), ::lastChecked, clock.instant(), sources).usage.isNotEmpty()) refreshUsage(state)
        }
    }

    /**
     * Fetches [state]'s camera usage files (ADR 0008 amendment): the listing, then the newest [CameraUsageFeed.keepFiles]
     * yearly files, each only if changed, unzipped and read as they stream, and kept as a small per-code cache. Older
     * years are dropped. A failure keeps the last good copies and marks usage stale.
     */
    suspend fun refreshUsage(state: AuState) {
        val usage = sources(state).usage ?: return
        load()
        refreshLock.withLock {
            internal.update { it.copy(updating = it.updating + state) }
            try {
                withContext(Dispatchers.IO) { refreshUsageFiles(usage) }
            } finally {
                internal.update { it.copy(updating = it.updating - state) }
            }
        }
    }

    private fun isUsagePart(usage: CameraUsageFeed, id: String) =
        id.startsWith(usage.id + "-") && id.removePrefix(usage.id + "-").toIntOrNull() != null

    private fun refreshUsageFiles(usage: CameraUsageFeed) {
        val now = clock.instant()
        val old = internal.value.records[usage.id] ?: FeedRecord()

        fun saveRecord(id: String, record: FeedRecord) {
            store.saveRecord(id, record)
            internal.update { it.copy(records = it.records + (id to record)) }
        }
        fun failed(why: String) = saveRecord(usage.id, old.copy(stale = true, error = why))

        val files = try {
            val listing = usageHttp.execute(FeedCall(usage.listingUrl))
            if (listing.code != 200) return failed("Couldn't check camera use (HTTP ${listing.code})")
            usage.files(listing.body).take(usage.keepFiles)
        } catch (e: CameraListFormatException) {
            return failed("The camera use listing changed")
        } catch (e: IOException) {
            return failed("Couldn't check camera use (${e.javaClass.simpleName})")
        }
        if (files.isEmpty()) return failed("No camera use files listed")

        var problem: String? = null
        for ((year, url) in files) {
            val id = "${usage.id}-$year"
            val record = internal.value.records[id] ?: FeedRecord()
            val have = id in internal.value.usageParts
            val call = if (have && record.url == url) FeedCall(url, ifNoneMatch = record.etag, ifModifiedSince = record.lastModified) else FeedCall(url)
            try {
                val response = usageHttp.execute(call)
                when {
                    response.code == 304 && have -> saveRecord(id, record.copy(checkedAtMs = now.toEpochMilli(), stale = false, error = null))
                    response.code == 200 -> {
                        val part = readZippedCsv(response.body, usage)
                        store.writeCopy(id, part.encode())
                        internal.update { it.copy(usageParts = it.usageParts + (id to part)) }
                        saveRecord(
                            id,
                            FeedRecord(
                                fetchedAtMs = now.toEpochMilli(), checkedAtMs = now.toEpochMilli(),
                                etag = response.etag, lastModified = response.lastModified, url = url,
                            ),
                        )
                    }
                    else -> problem = "Couldn't download camera use (HTTP ${response.code})"
                }
            } catch (e: CameraListFormatException) {
                problem = "The camera use file's format changed"
            } catch (e: IOException) {
                problem = "Couldn't download camera use (${e.javaClass.simpleName})"
            }
        }

        // Years the longest window no longer reaches.
        val keep = files.map { "${usage.id}-${it.first}" }.toSet()
        val gone = (internal.value.records.keys + internal.value.usageParts.keys).filter { isUsagePart(usage, it) && it !in keep }.toSet()
        for (id in gone) store.remove(id)
        internal.update { it.copy(records = it.records - gone, usageParts = it.usageParts - gone) }

        saveRecord(
            usage.id,
            if (problem == null) FeedRecord(fetchedAtMs = now.toEpochMilli(), checkedAtMs = now.toEpochMilli(), url = usage.listingUrl)
            else old.copy(stale = true, error = problem),
        )
    }

    /** The first CSV in a zip, read as it unzips (SA's yearly file is about 10 MB zipped, over 100 MB unzipped). */
    private fun readZippedCsv(zip: ByteArray, usage: CameraUsageFeed): MobileCameraUsage =
        ZipInputStream(zip.inputStream()).use { input ->
            generateSequence { input.nextEntry }.firstOrNull { !it.isDirectory && it.name.endsWith(".csv", ignoreCase = true) }
                ?: throw CameraListFormatException("No CSV in the camera use file")
            usage.read(input)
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

        fun saved(call: FeedCall, response: FeedResponse, alerts: List<Alert>) {
            store.writeCopy(feed.id, response.body)
            // A usage feed's codes belong to this list's sites: read them again with it.
            for (usage in usageFeeds.filter { it.sitesFeed == feed.id }) {
                runCatching { usage.codesBySite(response.body) }.onSuccess { codes ->
                    internal.update { it.copy(siteCodes = it.siteCodes + (usage.id to codes)) }
                }
            }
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

        val request = feed.request
        if (request is FeedRequest.Overpass) {
            // Each endpoint in turn, until one answers with something the reader takes (Overpass's busy and error
            // pages can come back as 200).
            var problem = "Couldn't download"
            for (url in request.urls()) {
                val call = FeedCall(url)
                try {
                    val response = overpassHttp.execute(call)
                    if (response.code != 200) {
                        problem = "Couldn't download (HTTP ${response.code})"
                        continue
                    }
                    val alerts = feed.read(response.body, now)
                    if (alerts.isEmpty()) {
                        problem = "The list came back empty"
                        continue
                    }
                    return saved(call, response, alerts)
                } catch (e: CameraListFormatException) {
                    problem = "The list's format changed"
                } catch (e: IOException) {
                    problem = "Couldn't download (${e.javaClass.simpleName})"
                }
            }
            return failed(problem)
        }

        try {
            val call = when (request) {
                is FeedRequest.Get -> conditional(FeedCall(request.url), old, haveCopy)
                is FeedRequest.Post -> FeedCall(request.url, postJson = request.jsonBody)
                is FeedRequest.LinkedFrom -> {
                    val page = http.execute(FeedCall(request.pageUrl))
                    if (page.code != 200) return failed("Couldn't download (HTTP ${page.code})")
                    val link = request.findLink(page.body) ?: return failed("The list's page has changed")
                    conditional(FeedCall(link), old, haveCopy)
                }
                is FeedRequest.Overpass -> error("fetched above")
            }
            val response = http.execute(call)
            when {
                response.code == 304 && haveCopy ->
                    record(old.copy(checkedAtMs = now.toEpochMilli(), stale = false, error = null))
                response.code == 200 -> {
                    val alerts = feed.read(response.body, now)
                    if (alerts.isEmpty()) return failed("The list came back empty")
                    saved(call, response, alerts)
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

    /** A feed's published Alerts and matches, kept to the sites used in the hotspot window where usage is known. */
    private class FeedView(val published: List<Alert>, val matches: SiteMatches?) {
        /** The Alerts as drawn: matched sites as their road sections in place of the published street and suburb. */
        val shown: List<Alert>
            get() {
                val m = matches ?: return published
                val placed = m.matched.mapTo(HashSet()) { SiteMatches.siteIdOf(it.id) }
                return published.filterNot { it.shape is AlertShape.StreetInSuburb && it.id in placed } + m.matched
            }
    }

    private fun view(
        i: Internal,
        feedId: String,
        used: Map<AlertSource, Map<String, Int>>,
        window: HotspotWindow,
        showAll: Boolean,
    ): FeedView {
        val published = withCameraUsage(i.alerts[feedId].orEmpty(), used, window, showAll)
        val keep = published.mapTo(HashSet()) { it.id }
        val matches = i.matches[feedId]?.takeIf { feedId in i.alerts }?.let { m ->
            SiteMatches(withCameraUsage(m.matched, used, window, showAll), m.unmatched.filter { it.alert.id in keep })
        }
        return FeedView(published, matches)
    }

    /** The last merge of each usage feed's yearly files, kept while the files are the same objects. */
    private val merged = java.util.concurrent.ConcurrentHashMap<String, Pair<List<MobileCameraUsage>, MobileCameraUsage>>()

    /** All the usage files read for [usage], as one. */
    private fun usageOf(i: Internal, usage: CameraUsageFeed): MobileCameraUsage {
        val parts = i.usageParts.filterKeys { isUsagePart(usage, it) }.toSortedMap().values.toList()
        merged[usage.id]?.takeIf { (kept, _) -> kept.size == parts.size && kept.indices.all { kept[it] === parts[it] } }?.let { return it.second }
        return MobileCameraUsage.merge(parts).also { merged[usage.id] = parts to it }
    }

    private fun build(i: Internal, enabled: Set<AuState>, window: HotspotWindow, showAll: Boolean): DrivingDataSnapshot {
        // Days used per site, for each state whose usage data and site codes are both on the phone.
        val used = AuState.entries.mapNotNull { state ->
            val usage = sources(state).usage ?: return@mapNotNull null
            val data = usageOf(i, usage).takeIf { it.latestDay != null } ?: return@mapNotNull null
            val codes = i.siteCodes[usage.id] ?: return@mapNotNull null
            val source = AlertSource.entries.firstOrNull { it.state == state } ?: return@mapNotNull null
            source to usedDaysBySite(data, codes, window)
        }.toMap()

        val states = AuState.entries.map { state ->
            val source = sources(state)
            val records = source.feeds.mapNotNull { i.records[it.id] }
            val raw = source.feeds.flatMap { i.alerts[it.id].orEmpty() }
            val views = source.feeds.map { view(i, it.id, used, window, showAll) }
            val published = views.flatMap { it.published }
            val matches = views.mapNotNull { it.matches }
            val unmatched = unmatchedSiteCount(published) - matches.sumOf { it.shownCount }
            val stateSource = AlertSource.entries.firstOrNull { it.state == state }
            val usageStatus = source.usage?.let { usage ->
                val record = i.records[usage.id]
                HotspotUsageStatus(
                    name = usage.name,
                    latestDay = usageOf(i, usage).latestDay,
                    window = window,
                    sitesUsed = used[stateSource]?.size ?: 0,
                    lastChecked = record?.checkedAtMs?.let(Instant::ofEpochMilli),
                    stale = record?.stale == true,
                    error = record?.error,
                )
            }
            StateDrivingStatus(
                source = source,
                enabled = state in enabled,
                lastUpdated = records.mapNotNull { it.fetchedAtMs }.maxOrNull()?.let(Instant::ofEpochMilli),
                stale = records.any { it.stale },
                error = records.firstNotNullOfOrNull { it.error },
                updating = state in i.updating,
                alertCount = raw.size,
                unmatchedCount = unmatched,
                shownSiteCount = matches.sumOf { it.shownCount },
                needDownloadCount = unmatched - matches.sumOf { it.notFoundCount },
                usage = usageStatus,
                usedShownCount = matches.flatMap { it.matched }.filter { (it.hotspot?.days ?: 0) > 0 }
                    .map { SiteMatches.siteIdOf(it.id) }.distinct().size,
                approvedOnlyMobile = stateSource !in used && raw.any { it.type in app.calm.maps.core.driving.MOBILE_CAMERA_TYPES },
                types = raw.mapTo(HashSet()) { it.type },
            )
        }
        val alerts = AuState.entries.filter { it in enabled }
            .flatMap { s -> sources(s).feeds.flatMap { view(i, it.id, used, window, showAll).shown } }
        return DrivingDataSnapshot(alerts, states)
    }
}
