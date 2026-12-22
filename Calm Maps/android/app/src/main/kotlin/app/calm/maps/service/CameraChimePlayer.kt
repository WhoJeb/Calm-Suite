package app.calm.maps.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import app.calm.maps.core.guidance.ChimeTone

/**
 * Plays the camera chime (ADR 0008 amendment 2026-12-20 (3)): `:core`'s [ChimeTone], made in code, through a small
 * static [AudioTrack]. It is navigation guidance, like the voice ([VoiceGuide]), with transient may-duck audio focus,
 * so music dips under it instead of stopping. When to chime is decided elsewhere (`:core` `CameraChime`).
 *
 * Main thread only.
 */
class CameraChimePlayer(context: Context) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()
    private val handler = Handler(Looper.getMainLooper())
    private val giveBackFocus = Runnable { audio.abandonAudioFocusRequest(focus) }

    /** Built on first use; null if the phone wouldn't make one (then the chime is skipped, never the drive). */
    private var track: AudioTrack? = null
    private var built = false

    /** Plays the chime from the start, cutting short one still playing. */
    fun play() {
        val t = track() ?: return
        runCatching {
            handler.removeCallbacks(giveBackFocus)
            audio.requestAudioFocus(focus)
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
            handler.postDelayed(giveBackFocus, ChimeTone.DURATION_MILLIS + FOCUS_SLACK_MILLIS)
        }
    }

    /** Stops a chime mid-way (mute). */
    fun stop() {
        track?.let { t -> runCatching { if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop() } }
        handler.removeCallbacks(giveBackFocus)
        audio.abandonAudioFocusRequest(focus)
    }

    fun release() {
        stop()
        track?.release()
        track = null
        built = false
    }

    private fun track(): AudioTrack? {
        if (built) return track
        built = true
        track = runCatching {
            val samples = ChimeTone.samples(SAMPLE_RATE)
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build()
                .also { it.write(samples, 0, samples.size) }
        }.getOrNull()
        return track
    }

    private companion object {
        const val SAMPLE_RATE = 44_100

        /** Focus is held a little past the sound, so music doesn't jump back up on its last ring. */
        const val FOCUS_SLACK_MILLIS = 150L
    }
}
