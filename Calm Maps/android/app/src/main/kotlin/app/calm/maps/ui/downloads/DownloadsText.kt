package app.calm.maps.ui.downloads

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.HomeAddressState
import app.calm.maps.data.index.HomeAddressStatus
import app.calm.maps.data.index.HomeAddresses
import app.calm.maps.data.offline.AreaStates
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.DownloadCameras
import app.calm.maps.data.offline.CityWithParts
import app.calm.maps.data.offline.PartState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** The words on the downloads screen, kept apart from the drawing so they can be tested. */
object DownloadsText {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

    /** "98 MB", "1.4 GB" (decimal units, as phones show storage). */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
        else -> "${(bytes / 1e6).roundToLong().coerceAtLeast(1)} MB"
    }

    /** Megabytes without the unit, for "45 of 98 MB". */
    private fun mb(bytes: Long) = (bytes / 1e6).roundToLong().toString()

    /** The row's second line: progress, what it's waiting for, why it failed, or its size and age. */
    fun status(city: CityWithParts, mobileData: Boolean, today: LocalDate, zone: ZoneId): String {
        val map = city.part(CityPart.MAP) ?: return "Not started"
        val updating = city.city.updatedAt > 0
        // Once the map's bytes are in, the job is on to the other parts: say which, not a frozen "27 of 27 MB".
        val mapIn = map.state == PartState.READY || (map.totalBytes > 0 && map.doneBytes >= map.totalBytes)
        // A finished part stays RUNNING until the city swaps in, so the most recently started running part is the step.
        val building = listOf(CityPart.SEARCH, CityPart.ADDRESSES, CityPart.ROUTES)
            .mapNotNull { city.part(it)?.takeIf { p -> p.state == PartState.RUNNING } }
            .maxByOrNull { it.updatedAt }?.part
        if (mapIn && building != null) return when (building) {
            CityPart.SEARCH -> "Building search"
            CityPart.ADDRESSES -> "Getting addresses"
            else -> "Building routes"
        }
        return when (map.state) {
            PartState.RUNNING ->
                if (map.totalBytes > 0) "${if (updating) "Updating" else "Downloading"} · ${mb(map.doneBytes)} of ${mb(map.totalBytes)} MB"
                else if (updating) "Updating" else "Starting"
            PartState.QUEUED -> if (mobileData) "Waiting for a connection" else "Waiting for Wi-Fi"
            PartState.FAILED -> map.error ?: "Didn't finish"
            PartState.READY, PartState.NOT_STARTED -> "${size(city.totalSize)} · Updated ${day(city.city.updatedAt, today, zone)}"
        }
    }

    /** How far the map has got, 0 to 1, while it downloads; null otherwise. */
    fun progress(city: CityWithParts): Float? {
        val map = city.part(CityPart.MAP) ?: return null
        if (map.state != PartState.RUNNING || map.totalBytes <= 0) return null
        return (map.doneBytes.toFloat() / map.totalBytes).coerceIn(0f, 1f)
    }

    /** What of the download works offline now: "Map offline · search, addresses and routes later". */
    fun parts(city: CityWithParts): String {
        val ready = CityPart.entries.filter { city.part(it)?.state == PartState.READY }
        val later = CityPart.entries.filter { city.part(it)?.state == PartState.NOT_STARTED }
        val failed = CityPart.entries.filter { city.part(it)?.state == PartState.FAILED }
        val bits = mutableListOf<String>()
        if (ready.isNotEmpty()) bits += "${join(ready).replaceFirstChar(Char::uppercase)} offline"
        if (failed.isNotEmpty()) bits += "${join(failed)} failed"
        if (later.isNotEmpty()) bits += "${join(later)} later"
        return bits.joinToString(" · ").replaceFirstChar(Char::uppercase)
    }

    /**
     * The camera lists that came with a download ([DownloadCameras]): "Cameras · SA", a state the user has turned off
     * since, or a state with no list the phone can read. Null outside Australia.
     */
    fun cameras(area: Bbox, enabled: Set<AuState>): String? {
        val states = AreaStates.of(area).sortedBy { it.ordinal }
        if (states.isEmpty()) return null
        val (readable, unreadable) = states.partition(DownloadCameras::readable)
        val (on, off) = readable.partition { it in enabled }
        return buildList {
            if (on.isNotEmpty()) add("Cameras · " + on.joinToString(", ") { it.code })
            if (off.isNotEmpty()) add(off.joinToString(", ") { it.code } + " cameras off in Driving data")
            if (unreadable.isNotEmpty()) add("No camera list the phone can read for " + unreadable.joinToString(" or ") { it.fullName })
        }.joinToString(" · ")
    }

    /** The home state's addresses row's second line: what it is, its progress, why it waits or failed, or its age. */
    fun addresses(s: HomeAddressStatus, stateName: String, mobileData: Boolean, today: LocalDate, zone: ZoneId): String {
        val charging = "best while charging"
        return when (s.state) {
            HomeAddressState.NONE -> "About ${size(HomeAddresses.ESTIMATED_BYTES)} · finds every street address in $stateName"
            HomeAddressState.QUEUED -> "${s.error ?: if (mobileData) "Waiting for a connection" else "Waiting for Wi-Fi"} · $charging"
            HomeAddressState.RUNNING -> {
                val doing = if (s.onPhone) "Updating" else "Getting addresses"
                val percent = if (s.total > 0) " · ${s.done * 100 / s.total}%" else ""
                "$doing$percent · $charging"
            }
            HomeAddressState.FAILED -> s.error ?: "Didn't finish"
            HomeAddressState.READY -> buildList {
                add(size(s.sizeBytes))
                s.version?.let { add("G-NAF ${release(it)}") }
                if (s.updatedAt > 0) add("Updated ${day(s.updatedAt, today, zone)}")
                s.newerRelease?.let { add("${release(it)} is out") }
            }.joinToString(" · ")
        }
    }

    /** How far the addresses have got, 0 to 1, while they build; null otherwise. */
    fun addressesProgress(s: HomeAddressStatus): Float? =
        if (s.state == HomeAddressState.RUNNING && s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else null

    /** A G-NAF release, `2026-11`, as "Nov 2026". */
    private fun release(version: String): String = runCatching {
        java.time.YearMonth.parse(version).format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK))
    }.getOrDefault(version)

    private fun join(parts: List<CityPart>): String {
        val names = parts.map { name(it) }
        return if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    private fun name(part: CityPart) = when (part) {
        CityPart.MAP -> "map"
        CityPart.SEARCH -> "search"
        CityPart.ADDRESSES -> "addresses"
        CityPart.ROUTES -> "routes"
    }

    private fun day(millis: Long, today: LocalDate, zone: ZoneId): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return when (date) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> date.format(dayMonth)
        }
    }
}
