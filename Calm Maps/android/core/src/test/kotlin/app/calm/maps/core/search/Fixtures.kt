package app.calm.maps.core.search

import app.calm.maps.core.place.Address
import app.calm.maps.core.place.LatLon
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.math.cos

/** Real Australian spots for tests. The user stands on King St, Newtown NSW 2042 unless a test says otherwise. */
object Fixtures {
    val newtownUser = LatLon(-33.8978, 151.1794)
    val fitzroyUser = LatLon(-37.7990, 144.9780)

    /** A point [north] metres north and [east] metres east of [from] (flat-earth; fine for a few km). */
    fun offset(from: LatLon, north: Double, east: Double): LatLon = LatLon(
        from.lat + north / 111_320.0,
        from.lon + east / (111_320.0 * cos(Math.toRadians(from.lat))),
    )

    fun address(
        number: String?,
        street: String?,
        locality: String,
        state: String,
        postcode: String,
        at: LatLon,
        unit: String? = null,
        source: PlaceSource = PlaceSource.GNAF,
        sourceId: String? = "GA${state}_${number}_${street}_$locality".replace(' ', '_'),
    ) = Place(
        lat = at.lat, lon = at.lon, source = source, sourceId = sourceId,
        address = Address(unit = unit, houseNumber = number, street = street, locality = locality, state = state, postcode = postcode),
    )

    /** The mockup's five "12 Smith St" addresses, placed at their mockup distance and direction from Newtown. */
    val smithStNewtown = address("12", "Smith St", "Newtown", "NSW", "2042", offset(newtownUser, 0.0, -400.0))
    val smithStMarrickville = address("12", "Smith St", "Marrickville", "NSW", "2204", offset(newtownUser, -1626.0, -1626.0))
    val smithStSurryHills = address("12", "Smith St", "Surry Hills", "NSW", "2010", offset(newtownUser, 2404.0, 2404.0))
    val smithStSummerHill = address("12", "Smith St", "Summer Hill", "NSW", "2130", offset(newtownUser, 0.0, -4100.0))
    val smithStBalmain = address("12", "Smith St", "Balmain", "NSW", "2041", offset(newtownUser, 5000.0, 0.0))
    val smithStFitzroy = address("12", "Smith St", "Fitzroy", "VIC", "3065", fitzroyUser)

    val marloweAndFinch = Place(
        lat = offset(newtownUser, 0.0, -1100.0).lat, lon = offset(newtownUser, 0.0, -1100.0).lon,
        name = "Marlowe & Finch", category = "cafe", openingHours = "Mo-Su 07:00-15:00",
        source = PlaceSource.OSM, sourceId = "node/1001",
        address = Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
    )
}
