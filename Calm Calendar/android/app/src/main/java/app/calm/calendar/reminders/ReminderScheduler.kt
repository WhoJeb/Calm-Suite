package app.calm.calendar.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.calm.calendar.CalmApp
import app.calm.calendar.MainActivity
import app.calm.calendar.R
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.EntityKind
import app.calm.calendar.core.Event
import app.calm.calendar.core.Override
import app.calm.calendar.core.ReminderPlan
import app.calm.calendar.data.Repository
import java.time.Instant
import java.time.ZoneId

/**
 * Keeps exact alarms for every reminder in the next 14 days. Called after each
 * sync and local edit, on app start and on boot. Previously set alarms are
 * cancelled by request code (kept in SharedPreferences).
 */
object ReminderScheduler {
    const val CHANNEL = "reminders"
    private const val PREFS = "reminder_alarms"
    private const val MAX_ALARMS = 400
    /** Intent extras naming the occurrence a reminder belongs to (alarm → notification → MainActivity). */
    const val EXTRA_EVENT = "open_event_id"
    const val EXTRA_RECURRENCE = "open_recurrence_id"
    const val EXTRA_DATE = "open_date"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Event reminders from Calm Calendar"
                },
            )
        }
    }

    @Synchronized
    fun reschedule(context: Context, repo: Repository) {
        try {
            val store = repo.store
            val events = store.all(EntityKind.EVENT).map { it as Event }
            val overrides = store.all(EntityKind.OVERRIDE).map { it as Override }
            val hidden = store.all(EntityKind.CALENDAR).map { it as Calendar }.filter { it.hidden }.map { it.id }.toSet()
            val alarms = ReminderPlan.compute(events, overrides, Instant.now(), ZoneId.systemDefault(), 14, hidden).take(MAX_ALARMS)
            apply(context, alarms)
        } catch (t: Throwable) {
            Log.w("CalmReminders", "reschedule failed", t)
        }
    }

    /** What an alarm delivers to [ReminderReceiver]. */
    fun alarmIntent(context: Context, a: ReminderPlan.Alarm): Intent = Intent(context, ReminderReceiver::class.java)
        .putExtra("title", a.title).putExtra("text", a.text).putExtra("code", a.key.hashCode())
        .putExtra(EXTRA_EVENT, a.eventId).putExtra(EXTRA_RECURRENCE, a.recurrenceId).putExtra(EXTRA_DATE, a.date?.toString())

    private fun apply(context: Context, alarms: List<ReminderPlan.Alarm>) {
        val am = context.getSystemService(AlarmManager::class.java)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = prefs.getStringSet("codes", emptySet())!!.mapNotNull { it.toIntOrNull() }
        for (code in old) {
            PendingIntent.getBroadcast(context, code, Intent(context, ReminderReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { am.cancel(it); it.cancel() }
        }
        val exact = am.canScheduleExactAlarms()
        val codes = HashSet<String>()
        for (a in alarms) {
            val code = a.key.hashCode()
            val intent = alarmIntent(context, a)
            val pi = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val t = a.at.toEpochMilli()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
            else am.setWindow(AlarmManager.RTC_WAKEUP, t, 10 * 60_000L, pi)
            codes += code.toString()
        }
        prefs.edit().putStringSet("codes", codes).apply()
        Log.i("CalmReminders", "scheduled ${alarms.size} reminders (exact=$exact)")
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReminderScheduler.ensureChannel(context)
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val code = intent.getIntExtra("code", 1)
        // Opens the app on this occurrence's editor. A distinct request code (and data URI)
        // per reminder keeps each notification's extras its own.
        val target = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(android.net.Uri.parse("calm://reminder/$code"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(ReminderScheduler.EXTRA_EVENT, intent.getStringExtra(ReminderScheduler.EXTRA_EVENT))
            .putExtra(ReminderScheduler.EXTRA_RECURRENCE, intent.getStringExtra(ReminderScheduler.EXTRA_RECURRENCE))
            .putExtra(ReminderScheduler.EXTRA_DATE, intent.getStringExtra(ReminderScheduler.EXTRA_DATE))
        val open = PendingIntent.getActivity(context, code, target,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(intent.getStringExtra("title") ?: "Event")
            .setContentText(intent.getStringExtra("text") ?: "")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        NotificationManagerCompat.from(context).notify(code, n)
    }
}

/** Reschedules reminders after boot, app update, time/zone changes and exact-alarm grants. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as CalmApp
        val pending = goAsync()
        Thread {
            try { ReminderScheduler.reschedule(context, app.repository) } finally { pending.finish() }
        }.start()
    }
}
