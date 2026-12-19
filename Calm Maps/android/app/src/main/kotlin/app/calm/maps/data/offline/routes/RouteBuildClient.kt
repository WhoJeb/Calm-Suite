package app.calm.maps.data.offline.routes

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.channels.Channel

/** The build process stopped without answering: Android ended it, most likely for memory. */
class RouteBuildDied : Exception("Android stopped the route build part-way, probably to free memory")

/** The build process answered with an error. */
class RouteBuildFailed(message: String) : Exception(message)

/**
 * Runs a build in [RouteBuildService]'s process from the download job, and waits for it. Binding (rather than
 * starting) means the build process lives only while a job wants it, and that its death reaches us here as
 * [RouteBuildDied] instead of taking the app down.
 */
class RouteBuildClient(private val context: Context) {
    private sealed interface Event {
        data class Step(val key: String) : Event
        data object Done : Event
        data class Failed(val message: String) : Event
        data object Died : Event
    }

    /** Runs [spec]'s unfinished native steps; [onStep] hears each step's key as it starts. */
    suspend fun build(spec: RouteBuildSpec, onStep: suspend (String) -> Unit) {
        val events = Channel<Event>(Channel.UNLIMITED)
        val replies = Messenger(Handler(Looper.getMainLooper()) { msg ->
            when (msg.what) {
                RouteBuildService.MSG_STEP -> events.trySend(Event.Step(msg.data.getString(RouteBuildService.KEY_STEP).orEmpty()))
                RouteBuildService.MSG_DONE -> events.trySend(Event.Done)
                RouteBuildService.MSG_FAILED ->
                    events.trySend(Event.Failed(msg.data.getString(RouteBuildService.KEY_MESSAGE) ?: "The route build failed"))
            }
            true
        })
        var service: Messenger? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val m = Messenger(binder ?: return)
                service = m
                try {
                    m.send(Message.obtain(null, RouteBuildService.MSG_BUILD).apply {
                        replyTo = replies
                        data = Bundle().apply { putString(RouteBuildService.KEY_SPEC, spec.encode()) }
                    })
                } catch (e: RemoteException) {
                    events.trySend(Event.Died)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                events.trySend(Event.Died)
            }

            override fun onBindingDied(name: ComponentName?) {
                events.trySend(Event.Died)
            }

            override fun onNullBinding(name: ComponentName?) {
                events.trySend(Event.Failed("The route builder couldn't start"))
            }
        }
        val intent = Intent(context, RouteBuildService::class.java)
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
            context.unbindService(connection)
            throw RouteBuildFailed("The route builder couldn't start")
        }
        var finished = false
        try {
            for (event in events) {
                when (event) {
                    is Event.Step -> onStep(event.key)
                    Event.Done -> {
                        finished = true
                        return
                    }
                    is Event.Failed -> {
                        finished = true
                        throw RouteBuildFailed(event.message)
                    }
                    Event.Died -> throw RouteBuildDied()
                }
            }
        } finally {
            // Stopped part-way (the job was cancelled: unplugged, off Wi-Fi, replaced): end the build process too.
            if (!finished) runCatching { service?.send(Message.obtain(null, RouteBuildService.MSG_CANCEL)) }
            runCatching { context.unbindService(connection) }
            events.close()
        }
    }
}
