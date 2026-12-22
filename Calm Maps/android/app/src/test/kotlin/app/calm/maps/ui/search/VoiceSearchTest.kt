package app.calm.maps.ui.search

import app.calm.maps.core.search.VoiceQuery
import app.calm.maps.data.voice.Heard
import app.calm.maps.data.voice.ModelState
import app.calm.maps.data.voice.VoiceChoice
import app.calm.maps.data.voice.VoiceInput
import app.calm.maps.data.voice.VoiceModel
import app.calm.maps.data.voice.VoiceRecognizer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSearchTest {
    /** A recogniser that says whatever the test sends it. */
    private class FakeRecognizer : VoiceRecognizer {
        val said = Channel<Heard>(Channel.UNLIMITED)
        var stopped = false
        override fun listen(): Flow<Heard> = said.consumeAsFlow()
        override fun stop() { stopped = true }
    }

    private class FakeInput(var choice: VoiceChoice) : VoiceInput {
        val recognizer = FakeRecognizer()
        val used = mutableListOf<VoiceChoice>()
        var downloads = 0
        var wifi = true
        override val model = VoiceModel.SMALL_ENGLISH
        override val modelState = MutableStateFlow<ModelState>(ModelState.Missing)
        override fun choice() = choice
        override fun recognizer(choice: VoiceChoice): VoiceRecognizer { used += choice; return recognizer }
        override fun download() { downloads++ }
        override fun onWifi() = wifi
    }

    private val searched = mutableListOf<String>()

    private fun TestScope.voice(input: FakeInput) = VoiceSearch(
        input = input,
        scope = backgroundScope,
        clean = { VoiceQuery.clean(it) },
        onHeard = { searched += it },
    )

    @Test
    fun partialTextShowsWhileListeningAndTheCleanedTextIsSearched() = runTest(UnconfinedTestDispatcher()) {
        val input = FakeInput(VoiceChoice.OfflineModel)
        val voice = voice(input)
        voice.start()
        assertEquals(VoiceUi.Listening(""), voice.ui)
        input.recognizer.said.send(Heard.Partial("three slash"))
        assertEquals(VoiceUi.Listening("three slash"), voice.ui)
        input.recognizer.said.send(Heard.Final("three slash twelve smith street"))
        assertEquals(listOf("3/12 smith st"), searched)
        assertEquals(VoiceUi.Idle, voice.ui)
        assertEquals(listOf(VoiceChoice.OfflineModel), input.used)
    }

    @Test
    fun tappingWhileListeningStopsTheRecogniser() = runTest(UnconfinedTestDispatcher()) {
        val input = FakeInput(VoiceChoice.System)
        val voice = voice(input)
        voice.start()
        voice.tap()
        assertTrue(input.recognizer.stopped)
    }

    @Test
    fun withNoRecogniserTheModelIsOfferedThenUsedOnceDownloaded() = runTest(UnconfinedTestDispatcher()) {
        val input = FakeInput(VoiceChoice.DownloadModel)
        val voice = voice(input)
        voice.start()
        assertEquals("Download 41 MB", (voice.ui as VoiceUi.Offer).offer.download)
        voice.download()
        assertEquals(1, input.downloads)
        input.modelState.value = ModelState.Downloading(10_000_000, 40_000_000)
        assertEquals(VoiceUi.Downloading(0.25f), voice.ui)
        input.choice = VoiceChoice.OfflineModel
        input.modelState.value = ModelState.Ready
        assertEquals(VoiceUi.Listening(""), voice.ui)
        assertEquals(listOf(VoiceChoice.OfflineModel), input.used)
    }

    @Test
    fun offWifiTheOfferSaysMobileData() = runTest(UnconfinedTestDispatcher()) {
        val input = FakeInput(VoiceChoice.DownloadModel).apply { wifi = false }
        val voice = voice(input)
        voice.start()
        assertTrue((voice.ui as VoiceUi.Offer).offer.offWifi)
    }

    @Test
    fun onlyFillerWordsMeansNothingWasHeard() = runTest(UnconfinedTestDispatcher()) {
        val input = FakeInput(VoiceChoice.OfflineModel)
        val voice = voice(input)
        voice.start()
        input.recognizer.said.send(Heard.Final("um"))
        assertTrue(voice.ui is VoiceUi.Problem)
        assertTrue(searched.isEmpty())
    }
}
