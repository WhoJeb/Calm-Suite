package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A saved course's file: small JSON, written once and read whole (ADR 0009 decision 5). */
object CourseFile {
    @Serializable
    private data class Stored(
        val version: Int = 1,
        val id: String,
        val name: String,
        val closed: Boolean,
        val source: String,
        val createdAtMillis: Long = 0,
        /** Latitude, longitude, latitude, longitude… */
        val points: List<Double>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(course: Course): String = json.encodeToString(
        Stored.serializer(),
        Stored(
            id = course.id, name = course.name, closed = course.closed, source = course.source.name,
            createdAtMillis = course.createdAtMillis, points = course.points.flatMap { listOf(it.lat, it.lng) },
        ),
    )

    /** The course in [text]; null for anything damaged, foreign or out of range. */
    fun decode(text: String): Course? {
        val stored = runCatching { json.decodeFromString(Stored.serializer(), text) }.getOrNull() ?: return null
        val source = CourseSource.entries.firstOrNull { it.name == stored.source } ?: return null
        if (stored.points.size < 4 || stored.points.size % 2 != 0) return null
        val points = stored.points.chunked(2).map { (lat, lng) -> LatLng.orNull(lat, lng) ?: return null }
        return Course(stored.id, stored.name, points, stored.closed, source, stored.createdAtMillis)
    }
}
