package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.Duration
import java.time.Instant

/** A list checked this recently isn't fetched again by a city download, so re-downloading doesn't hammer the sources. */
val DOWNLOAD_FRESH_FOR: Duration = Duration.ofDays(1)

/**
 * The driving data a city download fetches (ADR 0008 amendment 2026-12-20).
 *
 * @property feeds every camera list of the download's states not checked within [DOWNLOAD_FRESH_FOR].
 * @property usage the states' camera usage files (SA), on the same rule.
 */
data class DrivingDataFetch(val feeds: List<CameraFeed>, val usage: List<CameraUsageFeed>) {
    val isEmpty: Boolean get() = feeds.isEmpty() && usage.isEmpty()
}

/**
 * What a city download fetches for [states] (the ones its area touches, `DownloadCameras`): all of each state's
 * camera lists and its camera usage files, whatever the daily schedule says, except those confirmed current within
 * [DOWNLOAD_FRESH_FOR]. RBT markers are the user's own and never fetched.
 *
 * @param lastChecked when a list or usage feed (by id) was last confirmed current; null if never.
 */
fun drivingDataForDownload(
    states: Set<AuState>,
    lastChecked: (id: String) -> Instant?,
    now: Instant,
    sources: (AuState) -> StateCameraSource = CameraFeeds::forState,
): DrivingDataFetch {
    fun due(id: String): Boolean {
        val checked = lastChecked(id) ?: return true
        return !now.isBefore(checked + DOWNLOAD_FRESH_FOR)
    }
    val ordered = states.sortedBy { it.ordinal }.map(sources)
    return DrivingDataFetch(
        feeds = ordered.flatMap { it.feeds }.filter { due(it.id) },
        usage = ordered.mapNotNull { it.usage }.filter { due(it.id) },
    )
}
