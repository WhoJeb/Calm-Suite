package app.calm.maps.service.speech

/**
 * Something that turns a line into sound (ADR 0010 decision 5): Calm voice ([NeuralSpeechEngine]) or the phone's own
 * text-to-speech ([SystemSpeechEngine]). [app.calm.maps.service.VoiceGuide] is the only user: it owns audio focus,
 * tags, levels and which engine speaks. Engines call [Listener] from their own threads.
 */
interface SpeechEngine {
    interface Listener {
        /** Loaded and ready to speak, or not ([ok] false: the guide moves to the next engine). */
        fun onReady(ok: Boolean)

        /** Line [id] has started playing. */
        fun onStart(id: String)

        /** Line [id] has finished, failed or been cut off: it is no longer being said. */
        fun onDone(id: String)

        /** The engine broke after loading (it couldn't make a line): the guide moves to the next engine. */
        fun onFailed()
    }

    /**
     * Says [text] (already made ready by `SpeechText.normalise`) at [rate] (1 is normal): after anything still being
     * said when [queue], otherwise cutting it off.
     */
    fun speak(id: String, text: String, rate: Float, queue: Boolean)

    /** Makes [text] ahead of time if the engine can, so it plays at once when said. */
    fun prepare(text: String, rate: Float) {}

    /** Stops mid-sentence and drops anything queued. */
    fun stop()

    fun shutdown()
}
