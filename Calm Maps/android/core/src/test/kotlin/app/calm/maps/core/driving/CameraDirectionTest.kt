package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Camera alerts that know the direction of travel, against real rows from the saved state lists in
 * `src/test/resources/driving/` (see [VicCameraReaderTest] and [StateCameraReadersTest] for where each came from).
 * Only the routes are made up: straight lines through a camera's published position at a given heading.
 */
class CameraDirectionTest {
    private val now = Instant.parse("2026-12-19T04:20:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    private val vic by lazy { VicCameraReader.readFixed(sample("vic-fixed-road-safety-cameras.json"), now).associateBy { it.id } }
    private val act by lazy { ActCameraReader.read(sample("act-traffic-speed-camera-locations.csv"), now) }
    private val nswFixed by lazy { NswCameraReader.readFixed(sample("nsw-fixed-speed-cameras.csv"), now) }
    private val nswRedLight by lazy { NswCameraReader.readRedLightSpeed(sample("nsw-red-light-speed-cameras.csv"), now) }

    private fun at(alert: Alert) = (alert.shape as AlertShape.Point).at

    /** A straight 2 km road heading [bearing] degrees that passes [rightMetres] to the left of [through]. */
    private fun road(through: LatLng, bearing: Double, rightMetres: Double = 0.0): List<LatLng> {
        val b = Math.toRadians(bearing)
        val r = Math.toRadians(bearing + 90)
        fun move(p: LatLng, metres: Double, angle: Double) = LatLng(
            p.lat + metres * cos(angle) / 111_195.0,
            p.lng + metres * sin(angle) / (111_195.0 * cos(Math.toRadians(p.lat))),
        )
        val centre = move(through, -rightMetres, r)
        return (-10..10).map { move(centre, it * 100.0, b) }
    }

    private fun chip(route: List<LatLng>, alert: Alert) =
        nextAlertAhead(route, progressMetres = 0.0, alerts = listOf(alert), now = now, lookAheadMetres = 2_000.0)

    @Test
    fun directionWordsInTheListAreRead() {
        assertEquals(0.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:H99N")))
        assertEquals(180.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:M11S")))
        assertEquals(90.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:WE"))) // "Western Ring Road, Eastbound"
        val tuggeranongNorth = act.single { it.label.startsWith("TUGGERANONG PARKWAY") && it.label.endsWith("NORTHBOUND") }
        assertEquals(0.0, CameraDirection.travelBearing(tuggeranongNorth))
        val m1South = nswFixed.single { it.label.startsWith("M1 Princes Motorway (Southbound)") }
        assertEquals(180.0, CameraDirection.travelBearing(m1South))
    }

    @Test
    fun victoriasCameraCodesCarryTheDirectionWhenTheWordsDont() {
        // "Westgate, Altona North, Main Carriageway & approximately 1310 metres after Millers Road": no direction in
        // the words, but the code ends WB; and intersection cameras like D50N / D50S on Rosanna Road.
        assertEquals(270.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:W33WB")))
        assertEquals(0.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:D50N")))
        assertEquals(225.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:D36SW")))
        // "EB" on its own is EastLink's camera code, not a direction ("EastLink, Southbound"): the words win.
        assertEquals(180.0, CameraDirection.travelBearing(vic.getValue("vic-fixed:EB")))
        // A trailing A is not a direction.
        assertNull(CameraDirection.travelBearing(vic.getValue("vic-fixed:W33WA")))
    }

    @Test
    fun aCitySaysWhichWayItFaces() {
        // "Princes Freeway, Melbourne Bound, Williams Landing": Melbourne lies to the north-east.
        val bearing = assertNotNull(CameraDirection.travelBearing(vic.getValue("vic-fixed:GG")))
        assertEquals(true, bearing in 45.0..90.0, "bearing to Melbourne was $bearing")
    }

    @Test
    fun aRampNamedInTheListIsNotTheCamerasDirection() {
        val silverwater = nswRedLight.first { it.label.startsWith("Silverwater Road and M4 Westbound On Ramp") }
        assertNull(CameraDirection.travelBearing(silverwater))
    }

    @Test
    fun theOtherCarriagewaysCameraOnTheHumeIsIgnored() {
        // H99N and H99S are published at the very same point (Seymour, 240 m east of the Goulburn Valley Highway).
        val north = vic.getValue("vic-fixed:H99N")
        val south = vic.getValue("vic-fixed:H99S")
        assertEquals(at(north), at(south))
        val northbound = road(at(north), bearing = 40.0)
        assertEquals("vic-fixed:H99N", chip(northbound, north)?.alert?.id)
        assertNull(chip(northbound, south))
        val southbound = road(at(south), bearing = 220.0)
        assertEquals("vic-fixed:H99S", chip(southbound, south)?.alert?.id)
        assertNull(chip(southbound, north))
    }

    @Test
    fun melbourneBoundAndGeelongBoundCamerasOnThePrincesFreeway() {
        val geelongBound = vic.getValue("vic-fixed:GB") // Point Cook, Forsyth Road Bridge
        assertNull(chip(road(at(geelongBound), bearing = 60.0), geelongBound), "heading to Melbourne")
        assertNotNull(chip(road(at(geelongBound), bearing = 240.0), geelongBound), "heading to Geelong")
    }

    @Test
    fun theTuggeranongParkwayPairByTheirWords() {
        val northCamera = act.single { it.label.startsWith("TUGGERANONG PARKWAY") && it.label.endsWith("NORTHBOUND") }
        val southCamera = act.single { it.label.startsWith("TUGGERANONG PARKWAY") && it.label.endsWith("SOUTHBOUND") }
        val northbound = road(at(northCamera), bearing = 0.0)
        // The southbound camera is 28 m away, within the 30 m on-route tolerance, but faces the other way.
        val chipFor = nextAlertAhead(northbound, 0.0, listOf(southCamera, northCamera), now, lookAheadMetres = 2_000.0)
        assertEquals(northCamera.id, chipFor?.alert?.id)
        assertNull(chip(northbound, southCamera))
    }

    @Test
    fun withNoDirectionACameraOnTheOtherCarriagewayIsIgnoredBySide() {
        // King Georges Road, Beverly Hills: two school-zone cameras 26 m apart across the road, no direction given.
        // Driving on the left, the northbound carriageway is the western one.
        val pair = nswFixed.filter { it.label.startsWith("King Georges Road, between Stoney Creek Road and Edgbaston Road") }
        assertEquals(2, pair.size)
        val west = pair.minBy { at(it).lng }
        val east = pair.maxBy { at(it).lng }
        assertNull(CameraDirection.travelBearing(west))
        val northbound = road(at(west), bearing = 0.0)
        assertEquals(west.id, chip(northbound, west)?.alert?.id)
        assertNull(chip(northbound, east), "the eastern camera is 26 m to the right: the southbound carriageway")
        val southbound = road(at(east), bearing = 180.0)
        assertEquals(east.id, chip(southbound, east)?.alert?.id)
        assertNull(chip(southbound, west))
    }

    @Test
    fun aCameraALittleToTheRightOnAnUndividedRoadStillCounts() {
        val west = nswFixed.first { it.label.startsWith("King Georges Road, between Stoney Creek Road and Edgbaston Road") }
        val road = road(at(west), bearing = 0.0, rightMetres = 6.0)
        assertNotNull(chip(road, west))
    }

    @Test
    fun hazardsAndRbtMarkersAreNotFilteredByDirection() {
        val marker = rbtMarker("rbt", LatLng(-37.8, 144.96), now)
        val southbound = road(at(marker), bearing = 180.0, rightMetres = 20.0)
        assertNotNull(chip(southbound, marker))
    }

    @Test
    fun anOpenStreetMapRelationsDirectionOfTravelDecidesWhichWayACameraWatches() {
        // Camera 147 (Port Adelaide area), enforced from its relation's `from` node towards its `to`: 217° (south-west).
        val sa = OsmCameraReader.read(sample("sa-osm-cameras-overpass.json"), now, Licence.ODBL, AlertSource.SA, "sa-fixed")
        val camera = sa.single { it.id == "sa-fixed:n8660760269" }
        assertEquals(217.3, assertNotNull(CameraDirection.travelBearing(camera)), 0.1)
        assertNotNull(chip(road(at(camera), bearing = 217.0), camera))
        assertNull(chip(road(at(camera), bearing = 37.0), camera), "the other way along the same road")
    }
}
