package app.calm.maps.data.trips

import androidx.room.Entity
import androidx.room.PrimaryKey

/*
 * The Room tables for trips (ADR 0007 decision 3), added in database version 2 by [TripTablesMigration]. Plain rows
 * only: [TripRows] turns them into `:core` trips and back, so the mapping is tested without a database. Stops are a
 * JSON array of place snapshots: a trip stop is a copy, like a search result, not a link to a saved place.
 */

/** A trip the user saved with a name: its stops, mode and avoid options, never its route. Times are epoch ms. */
@Entity(tableName = "saved_trip")
data class SavedTripEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** The stops as JSON ([TripRows]). */
    val stops: String,
    /** A [app.calm.maps.core.trip.TravelMode] name. */
    val mode: String,
    /** [app.calm.maps.core.trip.Avoid] names, comma-separated. */
    val avoid: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** The one trip in progress (planned or being driven), so "Resume trip?" can bring it back. Always row [ID]. */
@Entity(tableName = "active_trip")
data class ActiveTripEntity(
    @PrimaryKey val id: Int = ID,
    val stops: String,
    val mode: String,
    val avoid: String,
    /** When to leave, `2026-12-20T08:00` in the first stop's local time; null for "now". */
    val departure: String?,
    val name: String?,
    /** Being driven (the stops after the start), rather than planned (the start included). */
    val driving: Boolean,
    /** Stops already passed on the drive. */
    val reached: Int,
    val updatedAt: Long,
) {
    companion object {
        const val ID = 0
    }
}
