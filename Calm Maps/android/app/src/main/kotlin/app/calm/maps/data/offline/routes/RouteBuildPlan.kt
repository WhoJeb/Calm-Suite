package app.calm.maps.data.offline.routes

import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.trip.AreaKind
import app.calm.maps.core.trip.PeakHourProfile
import app.calm.maps.core.trip.RoadClass
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * The steps of building a route area's route files on the phone (ADR 0005 decision 2.5), in order. The notification
 * counts them ("Melbourne: building routes, 3 of 9"), and a build that's stopped picks up at the first unfinished
 * one: each writes a done marker, and Valhalla keeps its working files between its stages.
 */
object RouteBuildPlan {
    /** One step. [from]..[to] are valhalla_build_tiles stages; native steps without them are the app's own. */
    data class Step(val key: String, val label: String, val from: String? = null, val to: String? = null)

    val DOWNLOAD = Step("download", "Downloading map data")

    /**
     * Valhalla's own stages, grouped so each group can start from what the last one left on disk. The parse stages
     * must run together: only later stages read their results back from the working files. On the Pixel (spike) the
     * groups took about 21, 12, 27, 5 and 25 seconds for Melbourne.
     */
    val TILE_STEPS = listOf(
        Step("parse", "Reading the roads", "initialize", "buildareas"),
        Step("graph", "Joining the roads up", "constructedges", "build"),
        Step("enhance", "Adding road details", "enhance", "enhance"),
        Step("hierarchy", "Sorting roads by size", "filter", "hierarchy"),
        Step("restrictions", "Turn rules and checks", "shortcuts", "validate"),
        Step("cleanup", "Tidying up", "cleanup", "cleanup"),
    )

    val SPEEDS = Step("speeds", "Adding peak-hour speeds")
    val PACK = Step("pack", "Packing the route files")

    val ALL: List<Step> = listOf(DOWNLOAD) + TILE_STEPS + SPEEDS + PACK

    /** The 1-based number of [step] in [ALL], for "3 of 9". */
    fun number(step: Step): Int = ALL.indexOf(step) + 1

    /**
     * Central business districts where [AreaKind.CBD]'s slowdown applies to every road. Melbourne's Hoddle Grid
     * with Southbank and Docklands' edge; others can be added as their peaks are learnt.
     */
    val CBD_AREAS = listOf(Bbox(west = 144.9440, south = -37.8270, east = 144.9760, north = -37.8060))

    /** Valhalla's predicted-speed week: 2016 five-minute slots from Sunday 00:00, local time. */
    const val SLOTS = 7 * 24 * 12

    /**
     * The time-of-week profiles for the native step (ADR 0007 decision 4a), from `:core`'s [PeakHourProfile]: a
     * factor of each road's own speed per slot, by road class outside the CBD and one for any road inside it.
     */
    fun speedProfiles(cbd: List<Bbox> = CBD_AREAS): String = buildJsonObject {
        putJsonObject("profiles") {
            put("motorway", week(RoadClass.MOTORWAY, AreaKind.OTHER))
            put("arterial", week(RoadClass.ARTERIAL, AreaKind.OTHER))
            put("local", week(RoadClass.LOCAL, AreaKind.OTHER))
            // One profile for every road in the box: the CBD main-road factor (the grid streets carry the traffic);
            // `:core` slows CBD lanes a little less, which this single profile doesn't split out.
            put("cbd", week(RoadClass.ARTERIAL, AreaKind.CBD))
        }
        putJsonArray("cbd") {
            for (b in cbd) add(JsonArray(listOf(b.west, b.south, b.east, b.north).map(::JsonPrimitive)))
        }
    }.toString()

    /** One road class's factors for the whole week. */
    fun week(road: RoadClass, area: AreaKind): JsonArray = JsonArray(
        (0 until SLOTS).map { slot ->
            val minute = slot * 5
            val day = DAYS_FROM_SUNDAY[minute / (24 * 60)]
            val time = LocalTime.of(minute % (24 * 60) / 60, minute % 60)
            JsonPrimitive(PeakHourProfile.speedFactor(road, area, day, time))
        },
    )

    private val DAYS_FROM_SUNDAY = listOf(
        DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
    )
}
