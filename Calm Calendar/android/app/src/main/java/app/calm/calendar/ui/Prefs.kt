package app.calm.calendar.ui

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Appearance(val label: String) { SYSTEM("Match phone"), LIGHT("Light"), DARK("Dark") }

enum class View(val label: String) { MONTH("Month"), WEEK("Week"), DAY("Day"), AGENDA("Agenda") }

/** Which view the app opens on: one of the four, or the last one used (null). */
enum class OpenOn(val label: String, val view: View?) {
    LAST("Last used", null), MONTH("Month", View.MONTH), WEEK("Week", View.WEEK), DAY("Day", View.DAY), AGENDA("Agenda", View.AGENDA)
}

/** Choices offered for a new event's length, in minutes. */
val EVENT_LENGTHS = listOf(15, 30, 45, 60, 90, 120)

/**
 * Preferences of this phone (as on the Mac, per device and not synced), in the "ui" shared
 * preferences. Week start is the exception: it lives in the store (Repository.setWeekStart),
 * as before. Unknown or missing values fall back to the defaults.
 */
@Stable
class UiPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    var appearance by mutableStateOf(enumOr(prefs.getString("appearance", null), Appearance.SYSTEM)); private set
    var openOn by mutableStateOf(enumOr(prefs.getString("open_on", null), OpenOn.LAST)); private set
    var lastView by mutableStateOf(enumOr(prefs.getString("last_view", null), View.MONTH)); private set
    var defaultLength by mutableStateOf(prefs.getInt("default_length", 60).takeIf { it in 5..1440 } ?: 60); private set
    var defaultCalendarId by mutableStateOf(prefs.getString("default_calendar", null)); private set
    var secondZone by mutableStateOf(prefs.getString("second_zone", null)); private set
    var weekNumbers by mutableStateOf(prefs.getBoolean("week_numbers", true)); private set
    /** Height of an hour in the Day and Week grids, in dp (pinch to change). */
    var hourHeight by mutableStateOf(prefs.getFloat("hour_height", 56f).coerceIn(MIN_HOUR, MAX_HOUR)); private set

    fun updateAppearance(v: Appearance) { appearance = v; prefs.edit().putString("appearance", v.name).apply() }
    fun updateOpenOn(v: OpenOn) { openOn = v; prefs.edit().putString("open_on", v.name).apply() }
    fun updateLastView(v: View) { if (v != lastView) { lastView = v; prefs.edit().putString("last_view", v.name).apply() } }
    fun updateDefaultLength(v: Int) { defaultLength = v; prefs.edit().putInt("default_length", v).apply() }
    fun updateDefaultCalendar(id: String?) { defaultCalendarId = id; prefs.edit().putString("default_calendar", id).apply() }
    fun updateSecondZone(z: String?) { secondZone = z; prefs.edit().putString("second_zone", z).apply() }
    fun updateWeekNumbers(v: Boolean) { weekNumbers = v; prefs.edit().putBoolean("week_numbers", v).apply() }
    fun updateHourHeight(v: Float) { hourHeight = v.coerceIn(MIN_HOUR, MAX_HOUR); prefs.edit().putFloat("hour_height", hourHeight).apply() }

    /** The view to open on at launch. */
    fun startView(): View = openOn.view ?: lastView

    companion object {
        const val MIN_HOUR = 36f
        const val MAX_HOUR = 140f
        inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
