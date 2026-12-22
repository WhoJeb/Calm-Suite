package app.calm.maps.core.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Downloading a voice: resuming, checking and the states the screen shows (ADR 0010 decision 4). */
class VoiceDownloadTest {
    private val pack = VoicePack(
        id = "test", name = "Test", description = "A test voice", url = "https://example.invalid/v.tar.bz2",
        bytes = 1_000, sha256 = "ab".repeat(32), folder = "vits-test", model = "test.onnx", credit = "Nobody",
    )

    @Test
    fun `the catalogue pins three British voices, Cori first`() {
        assertEquals(listOf("cori", "alba", "northern-male"), VoicePacks.ALL.map { it.id })
        assertEquals(VoicePacks.CORI, VoicePacks.DEFAULT)
        VoicePacks.ALL.forEach { p ->
            assertTrue(p.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"), p.id)
            assertTrue(p.url.endsWith("/${p.folder}.tar.bz2"), p.id)
            assertTrue(Regex("[0-9a-f]{64}").matches(p.sha256), p.id)
            assertTrue(p.bytes in 60_000_000..70_000_000, p.id)
            assertTrue(p.model.endsWith(".onnx") && p.credit.isNotBlank(), p.id)
        }
        assertEquals(VoicePacks.ALBA, VoicePacks.byId("alba"))
        assertNull(VoicePacks.byId("alan"))
    }

    @Test
    fun `a fresh download asks for the whole file, a partial one for the rest`() {
        assertEquals(DownloadPlan.Fresh, VoiceDownload.plan(partBytes = 0, pack))
        assertEquals(DownloadPlan.Resume(from = 400), VoiceDownload.plan(partBytes = 400, pack))
        assertEquals("bytes=400-", (VoiceDownload.plan(400, pack) as DownloadPlan.Resume).rangeHeader)
        assertEquals(DownloadPlan.Whole, VoiceDownload.plan(partBytes = 1_000, pack), "already all there: just check it")
        assertEquals(DownloadPlan.Discard, VoiceDownload.plan(partBytes = 1_200, pack), "longer than the voice: start again")
    }

    @Test
    fun `the server's answer says whether to append, start over or give up`() {
        val resume = DownloadPlan.Resume(400)
        assertEquals(ResponseStep.APPEND, VoiceDownload.onResponse(resume, 206))
        assertEquals(ResponseStep.START_OVER, VoiceDownload.onResponse(resume, 200), "range ignored: the whole file is coming")
        assertEquals(ResponseStep.START_OVER, VoiceDownload.onResponse(resume, 416))
        assertEquals(ResponseStep.START_OVER, VoiceDownload.onResponse(DownloadPlan.Fresh, 200))
        assertEquals(ResponseStep.FAIL, VoiceDownload.onResponse(DownloadPlan.Fresh, 206), "a part we didn't ask for")
        assertEquals(ResponseStep.FAIL, VoiceDownload.onResponse(DownloadPlan.Fresh, 404))
        assertEquals(ResponseStep.FAIL, VoiceDownload.onResponse(resume, 503))
    }

    @Test
    fun `only the exact size and hash pass`() {
        assertTrue(VoiceDownload.verified(pack, 1_000, "AB".repeat(32)), "hex case doesn't matter")
        assertFalse(VoiceDownload.verified(pack, 999, "ab".repeat(32)))
        assertFalse(VoiceDownload.verified(pack, 1_000, "cd".repeat(32)))
    }

    @Test
    fun `hashing gives lowercase hex`() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", VoiceDownload.hex(java.security.MessageDigest.getInstance("SHA-256").digest("abc".toByteArray())))
    }

    @Test
    fun `states run Start, Progress, Downloaded, Unpacked`() {
        var s: VoicePackState = VoicePackState.NotDownloaded
        s = VoiceDownload.next(pack, s, VoicePackEvent.Start(resumedFrom = 400))
        assertEquals(VoicePackState.Downloading(400, 1_000), s)
        s = VoiceDownload.next(pack, s, VoicePackEvent.Progress(700))
        assertEquals(0.7f, (s as VoicePackState.Downloading).fraction)
        s = VoiceDownload.next(pack, s, VoicePackEvent.Downloaded(1_000, "ab".repeat(32)))
        assertEquals(VoicePackState.Unpacking, s)
        s = VoiceDownload.next(pack, s, VoicePackEvent.Unpacked)
        assertEquals(VoicePackState.Ready, s)
        assertEquals(VoicePackState.Ready, VoiceDownload.next(pack, s, VoicePackEvent.Start()), "Start once ready changes nothing")
    }

    @Test
    fun `a damaged file fails, and failure can be retried`() {
        val downloading = VoicePackState.Downloading(1_000, 1_000)
        val failed = VoiceDownload.next(pack, downloading, VoicePackEvent.Downloaded(1_000, "00".repeat(32)))
        assertEquals(VoicePackState.Failed(VoicePackProblem.DAMAGED), failed)
        assertIs<VoicePackState.Downloading>(VoiceDownload.next(pack, failed, VoicePackEvent.Start()))
        assertEquals(
            VoicePackState.Failed(VoicePackProblem.NO_CONNECTION),
            VoiceDownload.next(pack, downloading, VoicePackEvent.Error(VoicePackProblem.NO_CONNECTION)),
        )
        assertEquals(downloading, VoiceDownload.next(pack, downloading, VoicePackEvent.Start()), "already downloading")
    }

    @Test
    fun `the button says the size, and mobile data out loud`() {
        assertEquals("Download 67 MB", VoiceDownload.offer(VoicePacks.CORI, onWifi = true))
        assertEquals("Download 67 MB on mobile data", VoiceDownload.offer(VoicePacks.CORI, onWifi = false))
        assertNotNull(VoicePackProblem.DAMAGED.message)
    }
}
