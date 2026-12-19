package app.calm.maps.data.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.speech.SpeechRecognizer
import android.util.Log
import app.calm.maps.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Voice search on this phone: the system recognisers it has, and Calm Maps' own Vosk model, which is downloaded on
 * first use into `no_backup/voice/` (never in the APK, never backed up). One per app, so a download carries on
 * when the search screen closes.
 */
class PhoneVoiceInput private constructor(private val context: Context) : VoiceInput {
    override val model: VoiceModel = VoiceModel.SMALL_ENGLISH

    private val root = File(context.noBackupFilesDir, "voice")
    private val modelDir = File(root, model.folder)
    private val readyMark = File(root, "${model.folder}.ready")

    private val state = MutableStateFlow<ModelState>(if (readyMark.exists() && modelDir.isDirectory) ModelState.Ready else ModelState.Missing)
    override val modelState: StateFlow<ModelState> = state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun choice(): VoiceChoice = VoiceChoice.of(
        VoiceAbilities(
            systemOnDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(context),
            system = SpeechRecognizer.isRecognitionAvailable(context),
            offlineModelReady = state.value == ModelState.Ready,
        ),
    )

    override fun recognizer(choice: VoiceChoice): VoiceRecognizer = when (choice) {
        VoiceChoice.SystemOnDevice -> SystemVoiceRecognizer(context, onDevice = true)
        VoiceChoice.System -> SystemVoiceRecognizer(context, onDevice = false)
        VoiceChoice.OfflineModel, VoiceChoice.DownloadModel -> OfflineVoiceRecognizer(modelDir)
    }

    override fun onWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun on(event: ModelEvent) = synchronized(state) { state.value = model.next(state.value, event) }

    override fun download() {
        val before = state.value
        on(ModelEvent.Start)
        if (before == state.value) return // already downloading, or ready
        scope.launch { fetch() }
    }

    private fun fetch() {
        val zip = File(root, "${model.folder}.zip.part")
        try {
            root.mkdirs()
            if (root.usableSpace < model.bytes * 3) return on(ModelEvent.Error(ModelProblem.NO_SPACE))
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val connection = URL(model.url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("User-Agent", "CalmMaps/${BuildConfig.VERSION_NAME} (Android)")
                if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.use { input ->
                    zip.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var shown = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            bytes += n
                            if (bytes - shown >= model.bytes / 100) {
                                shown = bytes
                                on(ModelEvent.Progress(bytes))
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            on(ModelEvent.Downloaded(bytes, digest.digest().joinToString("") { "%02x".format(it) }))
            if (state.value != ModelState.Unpacking) return
            unpack(zip)
            readyMark.writeText(model.url)
            on(ModelEvent.Unpacked)
        } catch (e: IOException) {
            Log.w(VoskNative.TAG, "Speech model download failed", e)
            on(ModelEvent.Error(ModelProblem.NO_CONNECTION))
        } finally {
            zip.delete()
        }
    }

    /** Unzips into a scratch folder, then moves the model into place; entries that would land outside are refused. */
    private fun unpack(zip: File) {
        val scratch = File(root, "unpack.tmp").apply { deleteRecursively(); mkdirs() }
        val base = scratch.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                val target = File(scratch, entry.name)
                if (!target.canonicalPath.startsWith(base)) throw IOException("Bad entry ${entry.name}")
                if (entry.isDirectory) target.mkdirs() else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) }
                }
            }
        }
        val unpacked = File(scratch, model.folder)
        if (!unpacked.isDirectory) throw IOException("No ${model.folder} in the zip")
        modelDir.deleteRecursively()
        if (!unpacked.renameTo(modelDir)) throw IOException("Couldn't move the model into place")
        scratch.deleteRecursively()
    }

    companion object {
        @Volatile private var instance: PhoneVoiceInput? = null

        fun get(context: Context): PhoneVoiceInput =
            instance ?: synchronized(this) { instance ?: PhoneVoiceInput(context.applicationContext).also { instance = it } }
    }
}
