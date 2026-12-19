package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.isRbtMarkerExpired
import app.calm.maps.core.driving.rbtMarker
import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Serializable
private data class StoredMarker(val id: String, val lat: Double, val lng: Double, val seenAtMs: Long)

/**
 * The user's own "RBT seen here" marks (GLOSSARY "RBT marker", ADR 0008 point 6): one small JSON file on the phone,
 * never sent, shared, imported or exported. Each fades over its lifetime (`:core` [rbtMarker]) and is dropped once
 * it has faded out.
 */
class RbtMarkerRepository(private val file: File, private val clock: Clock) {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(read())

    /** Markers still fading, oldest first. */
    val markers: StateFlow<List<Alert>> = state.asStateFlow()

    /** One tap: "RBT seen here" at [at], now. */
    @Synchronized
    fun add(at: LatLng): Alert {
        val marker = rbtMarker(id = "rbt-${UUID.randomUUID()}", at = at, seenAt = clock.instant())
        save(live(state.value) + marker)
        return marker
    }

    @Synchronized
    fun remove(id: String) = save(state.value.filterNot { it.id == id })

    /** Drops markers that have faded out; call now and then (the map does as it refreshes their fade). */
    @Synchronized
    fun prune() {
        val live = live(state.value)
        if (live.size != state.value.size) save(live)
    }

    private fun live(markers: List<Alert>): List<Alert> = markers.filterNot { isRbtMarkerExpired(it, clock.instant()) }

    private fun save(markers: List<Alert>) {
        state.value = markers
        val stored = markers.mapNotNull { m ->
            val at = (m.shape as? AlertShape.Point)?.at ?: return@mapNotNull null
            StoredMarker(m.id, at.lat, at.lng, (m.validity.from ?: m.fetchedAt).toEpochMilli())
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(stored))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun read(): List<Alert> {
        val stored = runCatching { json.decodeFromString<List<StoredMarker>>(file.readText()) }.getOrDefault(emptyList())
        return live(stored.mapNotNull { s ->
            LatLng.orNull(s.lat, s.lng)?.let { rbtMarker(s.id, it, Instant.ofEpochMilli(s.seenAtMs)) }
        })
    }
}
