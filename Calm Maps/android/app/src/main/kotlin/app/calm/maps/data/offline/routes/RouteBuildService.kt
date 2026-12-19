package app.calm.maps.data.offline.routes

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.util.Log
import app.calm.maps.data.routing.ValhallaNative
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs Valhalla's route-file build in its own process, `:routebuild` (AndroidManifest), so that if Android kills it
 * for memory (the spike peaked at 1.65 GB) the app itself carries on: the download job sees the process die
 * ([RouteBuildClient]) and tries again later. It does only the native steps (Valhalla's tile stages, then the
 * time-of-week speeds); downloading and packing stay in the app's process.
 *
 * Protocol (a [Messenger], one build at a time): the client sends [MSG_BUILD] with [KEY_SPEC] (see [RouteBuildSpec]);
 * the service answers [MSG_STEP] as each step starts, then [MSG_DONE] or [MSG_FAILED] ([KEY_MESSAGE]).
 * [MSG_CANCEL] ends the process at once: a native stage can't be stopped part-way, and its working files are
 * remade when the step runs again.
 */
class RouteBuildService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var messenger: Messenger
    private val busy = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("route-build").apply { start() }
        messenger = Messenger(Handler(thread.looper) { msg -> handle(msg); true })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    /** The job let go: end the process, so the native heap the build used goes back to the phone at once. */
    override fun onUnbind(intent: Intent?): Boolean {
        Process.killProcess(Process.myPid())
        return false
    }

    override fun onDestroy() {
        thread.quitSafely()
        super.onDestroy()
    }

    private fun handle(msg: Message) {
        when (msg.what) {
            MSG_CANCEL -> {
                Log.i(TAG, "Route build cancelled")
                Process.killProcess(Process.myPid())
            }
            MSG_BUILD -> {
                val reply = msg.replyTo ?: return
                if (!busy.compareAndSet(false, true)) {
                    send(reply, MSG_FAILED, Bundle().apply { putString(KEY_MESSAGE, "A route build is already running") })
                    return
                }
                val spec = msg.data.getString(KEY_SPEC).orEmpty()
                try {
                    run(RouteBuildSpec.decode(spec), reply)
                } catch (e: Exception) {
                    Log.w(TAG, "Route build failed", e)
                    send(reply, MSG_FAILED, Bundle().apply { putString(KEY_MESSAGE, e.message ?: "The route build failed") })
                } finally {
                    busy.set(false)
                }
            }
        }
    }

    private fun run(spec: RouteBuildSpec, reply: Messenger) {
        check(ValhallaNative.isAvailable) { "Offline routing isn't available on this phone" }
        val work = File(spec.workDir)
        // The steps this run was given (RouteFilesWorker fits them in its time), else all that are left.
        val steps = (RouteBuildPlan.TILE_STEPS + RouteBuildPlan.SPEEDS).filter { spec.steps.isEmpty() || it.key in spec.steps }
        for (step in steps) {
            val marker = File(work, "${step.key}.done")
            if (marker.isFile) continue
            send(reply, MSG_STEP, Bundle().apply { putString(KEY_STEP, step.key) })
            val started = System.nanoTime()
            val answer = if (step == RouteBuildPlan.SPEEDS) {
                ValhallaNative.applySpeedProfiles(spec.config, spec.profiles)
            } else {
                ValhallaNative.buildTiles(spec.config, spec.inputs.toTypedArray(), step.from!!, step.to!!)
            }
            nativeError(answer)?.let { throw IllegalStateException(it) }
            Log.i(TAG, "${step.key} took ${(System.nanoTime() - started) / 1_000_000} ms: $answer")
            marker.writeText(answer)
        }
        send(reply, MSG_DONE, Bundle())
    }

    private fun send(to: Messenger, what: Int, data: Bundle) {
        try {
            to.send(Message.obtain(null, what).apply { this.data = data })
        } catch (e: RemoteException) {
            // The app went away; the job will start again and pick up from the markers.
            Log.i(TAG, "Nobody to tell: ${e.message}")
        }
    }

    companion object {
        const val MSG_BUILD = 1
        const val MSG_CANCEL = 2
        const val MSG_STEP = 10
        const val MSG_DONE = 11
        const val MSG_FAILED = 12
        const val KEY_SPEC = "spec"
        const val KEY_STEP = "step"
        const val KEY_MESSAGE = "message"
        private const val TAG = "RouteBuild"
        private val json = Json { ignoreUnknownKeys = true }

        /** The error in a native answer (`{"error":"..."}`), or null for `{"ok":true,...}`. */
        fun nativeError(answer: String): String? {
            val obj = runCatching { json.parseToJsonElement(answer).jsonObject }.getOrNull()
                ?: return "The route builder answered something unexpected"
            return obj["error"]?.jsonPrimitive?.contentOrNull
        }
    }
}

/**
 * What the build process is asked to do: Valhalla's config, the extracts, the speed profiles and its folder, and which
 * native steps to run this time ([steps], by key; empty runs every unfinished one). Finished steps are always skipped.
 */
@kotlinx.serialization.Serializable
data class RouteBuildSpec(
    val config: String,
    val inputs: List<String>,
    val profiles: String,
    val workDir: String,
    val steps: List<String> = emptyList(),
) {
    fun encode(): String = Json.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): RouteBuildSpec = Json.decodeFromString(serializer(), text)
    }
}
