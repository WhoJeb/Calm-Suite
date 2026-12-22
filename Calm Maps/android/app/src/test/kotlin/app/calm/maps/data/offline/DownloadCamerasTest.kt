package app.calm.maps.data.offline

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadCamerasTest {
    private val adelaide = Bbox(138.45, -35.20, 138.80, -34.65)
    private val victorHarbor = Bbox(138.55, -35.60, 138.70, -35.50)
    private val hobart = Bbox(147.10, -43.05, 147.50, -42.70)
    private val albury = Bbox(146.80, -36.20, 147.05, -35.98)
    private val dallas = Bbox(-97.10, 32.60, -96.50, 33.10)

    @Test
    fun downloadingAdelaideTurnsOnSouthAustraliasCameras() {
        val change = DownloadCameras.change(mapOf("adelaide" to adelaide), followed = emptyMap(), autoOn = emptySet(), keep = setOf(AuState.VIC))
        assertEquals(setOf(AuState.SA), change.enable)
        assertEquals(mapOf("adelaide" to setOf(AuState.SA)), change.followed)
    }

    @Test
    fun anAdelaideDownloadFetchesSouthAustraliasFixedCamerasToo() {
        // The seam between downloads and the lists: no special case, SA's OpenStreetMap feed is one of its feeds.
        assertEquals(setOf(AuState.SA), DownloadCameras.toFetch(adelaide, enabled = setOf(AuState.SA, AuState.VIC)))
        val feeds = app.calm.maps.core.driving.drivingDataForDownload(
            DownloadCameras.toFetch(adelaide, setOf(AuState.SA)), lastChecked = { null }, now = java.time.Instant.EPOCH,
        ).feeds.map { it.id }
        assertEquals(listOf("sa-mobile", "sa-fixed"), feeds)
    }

    @Test
    fun aDownloadDoesntFetchAStateTheUserTurnedOff() {
        assertEquals(setOf(AuState.VIC), DownloadCameras.toFetch(albury, enabled = setOf(AuState.VIC)))
        assertEquals(emptySet<AuState>(), DownloadCameras.toFetch(hobart, enabled = AuState.entries.toSet()))
        assertEquals(emptySet<AuState>(), DownloadCameras.toFetch(dallas, enabled = AuState.entries.toSet()))
    }

    @Test
    fun aDownloadAcrossTheMurrayTurnsOnBothStates() {
        val change = DownloadCameras.change(mapOf("albury" to albury), emptyMap(), emptySet(), setOf(AuState.VIC))
        assertEquals(setOf(AuState.NSW, AuState.VIC), change.enable)
    }

    @Test
    fun tasmaniaAndPlacesAbroadTurnNothingOn() {
        val change = DownloadCameras.change(mapOf("hobart" to hobart, "dallas" to dallas), emptyMap(), emptySet(), setOf(AuState.VIC))
        assertEquals(emptySet<AuState>(), change.enable)
    }

    @Test
    fun aCityAlreadyFollowedChangesNothing() {
        val change = DownloadCameras.change(mapOf("adelaide" to adelaide), mapOf("adelaide" to setOf(AuState.SA)), setOf(AuState.SA), setOf(AuState.VIC))
        assertEquals(emptySet<AuState>(), change.enable)
        assertEquals(emptySet<AuState>(), change.disable)
    }

    @Test
    fun deletingTheLastCityInAStateTurnsOffWhatADownloadTurnedOn() {
        val change = DownloadCameras.change(emptyMap(), mapOf("adelaide" to setOf(AuState.SA)), autoOn = setOf(AuState.SA), keep = setOf(AuState.VIC))
        assertEquals(setOf(AuState.SA), change.disable)
        assertEquals(emptyMap<String, Set<AuState>>(), change.followed)
    }

    @Test
    fun anotherCityInTheStateKeepsItOn() {
        val change = DownloadCameras.change(
            mapOf("victor" to victorHarbor),
            mapOf("adelaide" to setOf(AuState.SA), "victor" to setOf(AuState.SA)),
            autoOn = setOf(AuState.SA), keep = setOf(AuState.VIC),
        )
        assertEquals(emptySet<AuState>(), change.disable)
    }

    @Test
    fun aStateTheUserTurnedOnByHandStaysOn() {
        val change = DownloadCameras.change(emptyMap(), mapOf("adelaide" to setOf(AuState.SA)), autoOn = emptySet(), keep = setOf(AuState.VIC))
        assertEquals(emptySet<AuState>(), change.disable)
    }

    @Test
    fun homesStateStaysOn() {
        val change = DownloadCameras.change(emptyMap(), mapOf("albury" to setOf(AuState.NSW, AuState.VIC)), setOf(AuState.NSW, AuState.VIC), keep = setOf(AuState.VIC))
        assertEquals(setOf(AuState.NSW), change.disable)
    }

    @Test
    fun deletingADownloadNeverTurnsOffTheHomeStateEvenWhenHomeIsElsewhere() {
        // Home in Victoria, home state chosen as SA: deleting Adelaide keeps SA's cameras.
        val change = DownloadCameras.change(emptyMap(), mapOf("adelaide" to setOf(AuState.SA)), autoOn = setOf(AuState.SA), keep = setOf(AuState.VIC, AuState.SA))
        assertEquals(emptySet<AuState>(), change.disable)
    }
}
