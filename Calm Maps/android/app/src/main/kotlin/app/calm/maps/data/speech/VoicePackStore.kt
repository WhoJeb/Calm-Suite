package app.calm.maps.data.speech

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import app.calm.maps.BuildConfig
import app.calm.maps.core.speech.DownloadPlan
import app.calm.maps.core.speech.ResponseStep
import app.calm.maps.core.speech.VoiceArchive
import app.calm.maps.core.speech.VoiceDownload
import app.calm.maps.core.speech.VoicePack
import app.calm.maps.core.speech.VoicePackEvent
import app.calm.maps.core.speech.VoicePackProblem
import app.calm.maps.core.speech.VoicePackState
import app.calm.maps.core.speech.VoicePacks
import app.calm.maps.core.speech.VoicePreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Calm voices on the phone (ADR 0010 decision 4): downloaded on demand into `no_backup/voices/` (never in the APK,
 * never backed up), resumable, checked by size and SHA-256 before unpacking. One voice is kept at a time: a new one
 * replaces the last once it's ready. One per app, so a download carries on when the Voice screen closes.
 */
class VoicePackStore private constructor(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "voices")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val stateFlow = MutableStateFlow(VoicePacks.ALL.associate { it.id to initial(it) })
    /** Each voice's state, by [VoicePack.id]. */
    val states: StateFlow<Map<String, VoicePackState>> = stateFlow.asStateFlow()

    /** Where [pack]'s files are once unpacked. */
    fun dir(pack: VoicePack) = File(root, pack.folder)

    private fun readyMark(pack: VoicePack) = File(root, "${pack.folder}.ready")
    private fun part(pack: VoicePack) = File(root, "${pack.folder}.tar.bz2.part")

    fun installed(pack: VoicePack): Boolean = readyMark(pack).exists() && File(dir(pack), pack.model).isFile

    private fun initial(pack: VoicePack) = if (installed(pack)) VoicePackState.Ready else VoicePackState.NotDownloaded

    fun onWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun on(pack: VoicePack, event: VoicePackEvent) = stateFlow.update { all ->
        all + (pack.id to VoiceDownload.next(pack, all[pack.id] ?: VoicePackState.NotDownloaded, event))
    }

    private fun state(pack: VoicePack) = stateFlow.value[pack.id] ?: VoicePackState.NotDownloaded

    /** Downloads [pack] (carrying on from a partial file), unless it's already downloading or ready. */
    fun download(pack: VoicePack) {
        val before = state(pack)
        if (before is VoicePackState.Downloading || before == VoicePackState.Unpacking || before == VoicePackState.Ready) return
        val plan = VoiceDownload.plan(part(pack).length(), pack)
        on(pack, VoicePackEvent.Start(resumedFrom = (plan as? DownloadPlan.Resume)?.from ?: 0))
        scope.launch { fetch(pack, plan) }
    }

    /** Deletes [pack] from the phone, and any partial download of it. */
    fun delete(pack: VoicePack) {
        if (state(pack) is VoicePackState.Downloading || state(pack) == VoicePackState.Unpacking) return
        readyMark(pack).delete()
        dir(pack).deleteRecursively()
        part(pack).delete()
        stateFlow.update { it + (pack.id to VoicePackState.NotDownloaded) }
    }

    private fun fetch(pack: VoicePack, firstPlan: DownloadPlan) {
        val part = part(pack)
        try {
            root.mkdirs()
            if (root.usableSpace < pack.bytes * 2) return on(pack, VoicePackEvent.Error(VoicePackProblem.NO_SPACE))
            var plan = firstPlan
            if (plan == DownloadPlan.Discard) {
                part.delete()
                plan = DownloadPlan.Fresh
            }
            if (plan != DownloadPlan.Whole) get(pack, plan, part)
            val bytes = part.length()
            val sha = sha256(part)
            on(pack, VoicePackEvent.Downloaded(bytes, sha))
            if (state(pack) != VoicePackState.Unpacking) {
                part.delete() // damaged: never resume from it
                return
            }
            try {
                unpack(pack, part)
            } catch (e: IOException) {
                Log.w(TAG, "Voice didn't unpack", e)
                part.delete()
                return on(pack, VoicePackEvent.Error(VoicePackProblem.DAMAGED))
            }
            on(pack, VoicePackEvent.Unpacked)
            // One voice at a time; a fresh download is the one to speak with.
            VoicePacks.ALL.filter { it != pack }.forEach(::delete)
            VoiceSettings.get(context).run {
                choosePack(pack)
                setPreference(VoicePreference.CALM)
            }
        } catch (e: IOException) {
            // The partial file stays, so Try again carries on where this stopped.
            Log.w(TAG, "Voice download failed", e)
            on(pack, VoicePackEvent.Error(VoicePackProblem.NO_CONNECTION))
        }
    }

    private fun get(pack: VoicePack, plan: DownloadPlan, part: File) {
        val connection = URL(pack.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "CalmMaps/${BuildConfig.VERSION_NAME} (Android)")
            if (plan is DownloadPlan.Resume) connection.setRequestProperty("Range", plan.rangeHeader)
            val append = when (VoiceDownload.onResponse(plan, connection.responseCode)) {
                ResponseStep.APPEND -> true
                ResponseStep.START_OVER -> false
                ResponseStep.FAIL -> throw IOException("HTTP ${connection.responseCode}")
            }
            var bytes = if (append) part.length() else 0L
            on(pack, VoicePackEvent.Progress(bytes))
            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var shown = bytes
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        bytes += n
                        if (bytes > pack.bytes) throw IOException("Longer than the voice")
                        if (bytes - shown >= pack.bytes / 200) {
                            shown = bytes
                            on(pack, VoicePackEvent.Progress(bytes))
                        }
                    }
                }
            }
        } catch (e: IOException) {
            if (part.length() > pack.bytes) part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return VoiceDownload.hex(digest.digest())
    }

    /** Unpacks into a scratch folder, then moves the voice into place and marks it ready. */
    private fun unpack(pack: VoicePack, part: File) {
        val scratch = File(root, "unpack.tmp").apply { deleteRecursively() }
        try {
            val unpacked = part.inputStream().use { VoiceArchive.unpack(it, scratch, pack) }
            dir(pack).deleteRecursively()
            if (!unpacked.renameTo(dir(pack))) throw IOException("Couldn't move the voice into place")
            readyMark(pack).writeText(pack.url)
            part.delete()
        } finally {
            scratch.deleteRecursively()
        }
    }

    companion object {
        private const val TAG = "CalmVoice"

        @Volatile private var instance: VoicePackStore? = null

        fun get(context: Context): VoicePackStore =
            instance ?: synchronized(this) { instance ?: VoicePackStore(context.applicationContext).also { instance = it } }
    }
}
