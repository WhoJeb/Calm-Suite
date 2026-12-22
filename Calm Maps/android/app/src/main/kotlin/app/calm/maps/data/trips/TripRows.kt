package app.calm.maps.data.trips

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/** A trip the user saved and named (shown under "Trips" in saved lists). [trip] is a plan: its start included. */
data class SavedTrip(val id: String, val name: String, val trip: Trip)

/** Trip rows to `:core` types and back. Pure, so the mapping is tested without Room. */
object TripRows {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val stopsSerializer = ListSerializer(StopJson.serializer())

    fun toEntity(saved: SavedTrip, now: Instant, createdAt: Instant = now) = SavedTripEntity(
        id = saved.id,
        name = saved.name,
        stops = encodeStops(saved.trip.stops),
        mode = saved.trip.mode.name,
        avoid = encodeAvoid(saved.trip.avoid),
        createdAt = createdAt.toEpochMilli(),
        updatedAt = now.toEpochMilli(),
    )

    /** A saved trip, leaving now; null if its stops can't be read. */
    fun toSavedTrip(row: SavedTripEntity): SavedTrip? {
        val stops = decodeStops(row.stops) ?: return null
        return SavedTrip(row.id, row.name, Trip(stops, mode(row.mode), avoid(row.avoid), departure = null, name = row.name))
    }

    fun toEntity(active: ActiveTrip, now: Instant) = ActiveTripEntity(
        stops = encodeStops(active.trip.stops),
        mode = active.trip.mode.name,
        avoid = encodeAvoid(active.trip.avoid),
        departure = active.trip.departure?.toString(),
        name = active.trip.name,
        driving = active.driving,
        reached = active.reached,
        updatedAt = now.toEpochMilli(),
    )

    /** The trip in progress; null if its stops can't be read (it is then simply not offered back). */
    fun toActiveTrip(row: ActiveTripEntity): ActiveTrip? {
        val stops = decodeStops(row.stops) ?: return null
        val departure = row.departure?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        val trip = Trip(stops, mode(row.mode), avoid(row.avoid), departure, row.name)
        return ActiveTrip(trip, row.driving, row.reached)
    }

    private fun encodeStops(stops: List<Stop>): String = json.encodeToString(stopsSerializer, stops.map(StopJson::of))

    private fun decodeStops(text: String): List<Stop>? =
        runCatching { json.decodeFromString(stopsSerializer, text).map { it.toStop() } }.getOrNull()

    private fun encodeAvoid(avoid: Set<Avoid>) = avoid.map { it.name }.sorted().joinToString(",")

    private fun avoid(text: String): Set<Avoid> =
        text.split(',').mapNotNull { name -> Avoid.entries.firstOrNull { it.name == name.trim() } }.toSet()

    private fun mode(name: String) = TravelMode.entries.firstOrNull { it.name == name } ?: TravelMode.DRIVING
}

/** One stop as stored: where it is, whether it is "Your location", and a snapshot of its place. */
@Serializable
private data class StopJson(val lat: Double, val lon: Double, val here: Boolean = false, val place: PlaceJson? = null) {
    fun toStop() = Stop(LatLng(lat, lon), place?.toPlace(), here)

    companion object {
        fun of(stop: Stop) = StopJson(stop.position.lat, stop.position.lng, stop.isHere, stop.place?.let(PlaceJson::of))
    }
}

/** The parts of a place a stop needs to name it and open its card again (lists and usage stay with saved places). */
@Serializable
private data class PlaceJson(
    val lat: Double,
    val lon: Double,
    val unit: String? = null,
    val unitType: String? = null,
    val level: String? = null,
    val houseNumber: String? = null,
    val street: String? = null,
    val locality: String? = null,
    val state: String? = null,
    val postcode: String? = null,
    val country: String = "AU",
    val name: String? = null,
    val category: String? = null,
    val source: String,
    val sourceId: String? = null,
    val id: String? = null,
    val label: String? = null,
    val note: String? = null,
    val icon: String? = null,
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
    val brand: String? = null,
) {
    fun toPlace() = Place(
        point = LatLng(lat, lon),
        address = Address(unit, unitType, level, houseNumber, street, locality, state, postcode, country),
        name = name,
        category = category,
        source = PlaceSource.entries.firstOrNull { it.name == source } ?: PlaceSource.USER,
        sourceId = sourceId,
        id = id?.let { runCatching { UUID.fromString(it) }.getOrNull() },
        label = label,
        note = note,
        icon = icon,
        phone = phone,
        website = website,
        openingHours = openingHours,
        brand = brand,
    )

    companion object {
        fun of(p: Place) = PlaceJson(
            lat = p.lat, lon = p.lng,
            unit = p.address.unit, unitType = p.address.unitType, level = p.address.level,
            houseNumber = p.address.houseNumber, street = p.address.street, locality = p.address.locality,
            state = p.address.state, postcode = p.address.postcode, country = p.address.country,
            name = p.name, category = p.category, source = p.source.name, sourceId = p.sourceId, id = p.id?.toString(),
            label = p.label, note = p.note, icon = p.icon, phone = p.phone, website = p.website,
            openingHours = p.openingHours, brand = p.brand,
        )
    }
}
