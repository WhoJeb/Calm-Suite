package app.calm.maps.data.voice

import app.calm.maps.data.voice.ModelEvent.Downloaded
import app.calm.maps.data.voice.ModelEvent.Progress
import app.calm.maps.data.voice.ModelEvent.Start
import app.calm.maps.data.voice.ModelEvent.Unpacked
import app.calm.maps.data.voice.ModelState.Downloading
import app.calm.maps.data.voice.ModelState.Failed
import app.calm.maps.data.voice.ModelState.Missing
import app.calm.maps.data.voice.ModelState.Ready
import app.calm.maps.data.voice.ModelState.Unpacking
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceModelTest {
    private val model = VoiceModel(url = "https://example.invalid/m.zip", bytes = 1_000L, sha256 = "ab12", folder = "m")

    private fun run(vararg events: ModelEvent, from: ModelState = Missing) = events.fold(from) { s, e -> model.next(s, e) }

    @Test
    fun aDownloadCountsUpThenUnpacksThenIsReady() {
        assertEquals(Downloading(0, 1_000), run(Start))
        assertEquals(Downloading(400, 1_000), run(Start, Progress(400)))
        assertEquals(Unpacking, run(Start, Progress(1_000), Downloaded(1_000, "AB12")))
        assertEquals(Ready, run(Start, Progress(1_000), Downloaded(1_000, "ab12"), Unpacked))
    }

    @Test
    fun aDamagedDownloadFailsAndCanBeTriedAgain() {
        assertEquals(Failed(ModelProblem.DAMAGED), run(Start, Downloaded(999, "ab12")))
        assertEquals(Failed(ModelProblem.DAMAGED), run(Start, Downloaded(1_000, "ffff")))
        assertEquals(Downloading(0, 1_000), run(Start, Downloaded(1_000, "ffff"), Start))
    }

    @Test
    fun startingAgainWhileDownloadingOrReadyChangesNothing() {
        assertEquals(Downloading(400, 1_000), run(Start, from = Downloading(400, 1_000)))
        assertEquals(Ready, run(Start, from = Ready))
    }

    @Test
    fun noSignalFailsTheDownload() {
        assertEquals(Failed(ModelProblem.NO_CONNECTION), run(Start, Progress(10), ModelEvent.Error(ModelProblem.NO_CONNECTION)))
    }

    @Test
    fun theOfferSaysHowBigItIsAndWarnsOffWifi() {
        val big = model.copy(bytes = 41_205_931)
        val wifi = big.offer(onWifi = true)
        assertEquals("Download 41 MB", wifi.download)
        assertEquals(false, wifi.offWifi)
        val mobile = big.offer(onWifi = false)
        assertEquals("Download 41 MB on mobile data", mobile.download)
        assertEquals(true, mobile.offWifi)
    }
}
