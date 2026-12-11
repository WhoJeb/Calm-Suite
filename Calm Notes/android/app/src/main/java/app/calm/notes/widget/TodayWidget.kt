package app.calm.notes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.calm.notes.CalmApp
import app.calm.notes.MainActivity
import app.calm.notes.R
import app.calm.notes.core.Notes
import app.calm.notes.core.plainText
import app.calm.notes.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Home-screen widget: today's note at a glance (its date and first lines).
 * Tap it to open today's note (made then if missing — the widget itself only
 * reads, so it never creates pages); tap "+" for quick capture.
 *
 * Widgets are drawn by the launcher from RemoteViews (not Compose), so this
 * uses a plain XML layout (res/layout/widget_today.xml). It refreshes when the
 * system asks (at most every 30 min, see res/xml/today_widget.xml), after every
 * local edit and after a sync brings changes.
 */
class TodayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refresh(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, TodayWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch {
                val notes = (app as CalmApp).repository.notes
                val day = notes.today()
                val id = notes.findDailyNote(day)
                val title = id?.let { notes.title(it) }?.ifEmpty { null } ?: Notes.journalTitle(day)
                val body = id?.let { pid ->
                    notes.blocks(pid).asSequence().map { plainText(it["text"]).trim() }.filter { it.isNotEmpty() }.take(4).joinToString("\n")
                }.orEmpty().ifEmpty { "Nothing written yet. Tap to start today's note." }
                val views = RemoteViews(app.packageName, R.layout.widget_today).apply {
                    setTextViewText(R.id.widget_title, title)
                    setTextViewText(R.id.widget_body, body)
                    setOnClickPendingIntent(R.id.widget_root, pending(app, MainActivity.ACTION_TODAY, 1))
                    setOnClickPendingIntent(R.id.widget_add, pending(app, MainActivity.ACTION_CAPTURE, 2))
                }
                manager.updateAppWidget(ids, views)
            }
        }

        private fun pending(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getActivity(
            context, code,
            Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
