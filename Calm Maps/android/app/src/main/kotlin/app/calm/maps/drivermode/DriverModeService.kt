package app.calm.maps.drivermode

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import app.calm.maps.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps Driver mode calling with the screen off (ADR 0009 decision 7): a location foreground service with an ongoing
 * notification ("Lap 3 · best 1:42.3") and an End action, as [app.calm.maps.service.NavigationService] does for
 * drives. The run itself is [DriverMode]; this only shows it, and ends when it does.
 */
class DriverModeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collecting = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_ID, "Driver mode", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Pace notes while you drive a course"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            DriverMode.stop(this)
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, build(DriverModeText.notification(DriverMode.run.value, DriverMode.frame.value, DriverMode.lap.value)), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start Driver mode in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (collecting) return START_NOT_STICKY
        collecting = true
        scope.launch {
            combine(DriverMode.run, DriverMode.frame, DriverMode.lap) { run, frame, lap ->
                run?.let { DriverModeText.notification(it, frame, lap) }
            }.distinctUntilChanged().collect { shown ->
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

    private fun build(shown: DriverModeText.Lines): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val end = PendingIntent.getService(
            this, 2, Intent(this, DriverModeService::class.java).setAction(ACTION_END),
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

    companion object {
        private const val TAG = "CalmDriverMode"
        private const val CHANNEL_ID = "drivermode"
        private const val NOTIFICATION_ID = 9
        private const val ACTION_END = "app.calm.maps.END_DRIVER_MODE"

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, DriverModeService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Couldn't start the Driver mode service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DriverModeService::class.java))
        }
    }
}
