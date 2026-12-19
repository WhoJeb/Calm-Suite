package app.calm.maps.ui.downloads

import app.calm.maps.data.offline.CityPart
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
