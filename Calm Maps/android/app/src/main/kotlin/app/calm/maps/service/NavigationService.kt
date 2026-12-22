package app.calm.maps.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.text.format.DateFormat
import android.util.Log
import app.calm.maps.CalmMapsApplication
import app.calm.maps.MainActivity
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.ui.navigation.navDistance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * The location foreground service that keeps a drive going with the screen off (ADR 0004 decision 5). It holds the
 * process in the foreground with an ongoing notification: the next turn and the distance to it, and arrival time.
 * The drive itself is [ActiveDrive]; this service only shows it, and ends when the drive does.
 */
class NavigationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var text: GuidanceText
    private var collecting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        text = GuidanceText((application as CalmMapsApplication).container.hookTurns)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            ActiveDrive.stop(this)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification(ActiveDrive.frame.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) {
            // No location permission, or not allowed to start from here: the drive still runs while the app is open.
            Log.w(TAG, "Couldn't start navigation in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (collecting) return START_NOT_STICKY
        collecting = true
        scope.launch {
            ActiveDrive.frame
                .map { frame -> frame?.let { NotificationText.of(it, text, DateFormat.is24HourFormat(this@NavigationService)) } }
                .distinctUntilChanged()
                .collect { shown ->
                    if (shown == null) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(shown))
                    }
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(frame: NavFrame?): Notification =
        build(frame?.let { NotificationText.of(it, text, DateFormat.is24HourFormat(this)) } ?: NotificationText("Navigating", "Finding where you are"))

    private fun build(shown: NotificationText): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val end = PendingIntent.getService(
            this, 1,
            Intent(this, NavigationService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(shown.title)
            .setContentText(shown.text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "End", end).build())
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Navigation", NotificationManager.IMPORTANCE_LOW).apply {
            description = "The next turn while you drive"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "CalmNavigation"
        private const val CHANNEL_ID = "navigation"
        private const val NOTIFICATION_ID = 6
        private const val ACTION_END = "app.calm.maps.END_NAVIGATION"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, NavigationService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't start the navigation service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}

/** The notification's two lines: "Turn right onto King St" and "300 m · Arrive 9:50". */
internal data class NotificationText(val title: String, val text: String) {
    companion object {
        fun of(frame: NavFrame, text: GuidanceText, is24h: Boolean): NotificationText {
            val time = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm")
            if (frame.arrived) return NotificationText("You've arrived", "")
            val title = text.cardText(frame.cards.turn.maneuver)
            val distance = navDistance(stepped(frame.cards.turn.distanceMetres))
            val rest = if (frame.rerouting) "Finding a new route" else "Arrive ${frame.arrival.format(time)}"
            return NotificationText(title, "$distance · $rest")
        }

        /** Distances in the notification move in 50 m steps (10 m under 200 m), so it isn't redrawn every second. */
        private fun stepped(metres: Double): Double = when {
            metres < 200 -> Math.round(metres / 10.0) * 10.0
            metres < 1000 -> Math.round(metres / 50.0) * 50.0
            else -> Math.round(metres / 100.0) * 100.0
        }
    }
}
