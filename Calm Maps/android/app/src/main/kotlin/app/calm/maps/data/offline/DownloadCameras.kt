package app.calm.maps.data.offline

import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox

/**
 * Camera lists come with a city download: every Australian state its area touches ([AreaStates]) has its camera
 * list turned on, if the phone can read one ([readable]), and the download job fetches those states' lists and camera
 * usage files itself ([toFetch], `CityDownloadRun`). A download outside Australia brings none.
 *
 * Deleting the last download in a state turns that state off again, but only if a download turned it on (the user
 * never switched it on by hand) and it isn't the home state or Home's state.
 */
object DownloadCameras {
    /** What to switch, and which states each download has brought, by download id, to keep for next time. */
    data class Change(val enable: Set<AuState>, val disable: Set<AuState>, val followed: Map<String, Set<AuState>>)

    /** Whether the phone reads a camera list for [state] (not Tasmania or the Northern Territory). */
    fun readable(state: AuState): Boolean = CameraFeeds.forState(state).feeds.isNotEmpty()

    /** The states whose camera lists come with a download of [area]. */
    fun statesFor(area: Bbox): Set<AuState> = AreaStates.of(area).filterTo(LinkedHashSet(), ::readable)

    /**
     * The states whose driving data a download of [area] fetches as part of the download (ADR 0008 amendment
     * 2026-12-20): those [statesFor] gives that are on in Driving data. A state the user turned off stays unfetched.
     */
    fun toFetch(area: Bbox, enabled: Set<AuState>): Set<AuState> = statesFor(area).filterTo(LinkedHashSet()) { it in enabled }

    /**
     * @param cities every download on the phone (or on its way), by id.
     * @param followed the states each download brought last time, by id.
     * @param autoOn states a download turned on, not the user.
     * @param keep states never turned off here: the home state and the state Home is in.
     */
    fun change(cities: Map<String, Bbox>, followed: Map<String, Set<AuState>>, autoOn: Set<AuState>, keep: Set<AuState>): Change {
        val now = cities.mapValues { (id, area) -> followed[id] ?: statesFor(area) }
        val enable = cities.keys.filter { it !in followed }.flatMapTo(LinkedHashSet()) { now.getValue(it) }
        val gone = followed.filterKeys { it !in cities }.values.flatten().toSet()
        val stillWanted = now.values.flatten().toSet()
        val disable = gone.filterTo(LinkedHashSet()) { it in autoOn && it !in stillWanted && it !in keep }
        return Change(enable, disable, now)
    }
}
