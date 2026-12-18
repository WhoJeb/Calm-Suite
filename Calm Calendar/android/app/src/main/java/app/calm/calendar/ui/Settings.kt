package app.calm.calendar.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.calm.calendar.BuildConfig
import app.calm.calendar.data.Repository
import app.calm.calendar.data.Snapshot
import app.calm.calendar.sync.SyncEngine
import app.calm.calendar.sync.SyncOutcome
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun formatMeta(s: String): String = runCatching {
    val i = Instant.parse(s.replace(Regex("\\.(\\d{3})\\d*Z$"), ".$1Z"))
    i.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale.UK))
}.getOrDefault(s)

/** Meridian's settings list, with Calm's sync pairing (unchanged behaviour) under SYNC. */
@Composable
fun SettingsPage(repo: Repository, snap: Snapshot, prefs: UiPrefs, onBack: () -> Unit) {
    val c = M.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf(snap.serverUrl) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var notifOk by remember { mutableStateOf(hasNotif(ctx)) }
    var exactOk by remember { mutableStateOf(hasExact(ctx)) }
    LifecycleResumeEffect(Unit) { notifOk = hasNotif(ctx); exactOk = hasExact(ctx); onPauseOrDispose { } }

    fun outcomeText(r: SyncOutcome) = when (r) {
        is SyncOutcome.Ok -> "Done."
        SyncOutcome.NotPaired -> "Pair this phone first."
        is SyncOutcome.Offline -> "The server is not reachable right now. Changes stay on this phone and sync later."
        is SyncOutcome.Unauthorized -> "The server no longer knows this phone. Pair again."
        is SyncOutcome.Failed -> r.message
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar("Settings", onBack = onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("Calendar")
            SettingRow("Week starts on", if (snap.weekStartMonday) "Monday" else "Sunday", onClick = { dialog = "week" })
            SettingRow("Open on", prefs.openOn.label, onClick = { dialog = "open" })
            SettingRow("Default event length", Fmt.length(prefs.defaultLength), onClick = { dialog = "length" })
            SettingRow("Default calendar", snap.defaultCalendar(prefs)?.name ?: "None yet", onClick = { dialog = "calendar" })
            SettingRow("Second time zone", prefs.secondZone?.replace('_', ' ') ?: "Off", onClick = { dialog = "zone" })
            SettingRow("Week numbers", "In the month view", onClick = { prefs.updateWeekNumbers(!prefs.weekNumbers) }) {
                MSwitch(prefs.weekNumbers, { prefs.updateWeekNumbers(it) })
            }

            Section("Look")
            SettingRow("Theme", prefs.appearance.label, onClick = { dialog = "theme" })

            Section("Notifications")
            SettingRow(
                "Allow notifications", if (notifOk) "On" else "Off: reminders can't show",
                icon = Ic.BELL,
                onClick = {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName))
                },
            ) { Icon(Ic.CHEVRON_RIGHT, c.ink2) }
            SettingRow(
                "Exact reminder times", if (exactOk) "On" else "Off: reminders may come a few minutes late",
                icon = Ic.CLOCK,
                onClick = {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:" + ctx.packageName)))
                },
            ) { Icon(Ic.CHEVRON_RIGHT, c.ink2) }

            Section("Sync")
            Text(
                "Your calendars sync only with your own server.", style = M.type.small,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                BoxField(url, { url = it }, "Server URL", Ic.LINK, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (url.trim().trimEnd('/') != snap.serverUrl) TextLink("Use this server") {
                    scope.launch {
                        val dropped = repo.setServerUrl(url)
                        message = if (dropped) "Server saved. This phone was paired with the old server, so enter this server's pairing code below."
                        else "Server saved. Enter its pairing code below."
                    }
                }
                Text(
                    // Always offered: a phone paired with a server that has gone away must be able to pair again.
                    if (snap.paired) "Paired with ${snap.serverUrl}. To pair again, enter a new code." else "Enter the pairing code from your server.",
                    style = M.type.small, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp, start = 4.dp),
                )
                BoxField(code, { code = it }, "Pairing code", Ic.LOCK, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PeachButton(if (snap.paired) "Pair again" else "Pair this phone", enabled = code.isNotBlank()) {
                        scope.launch {
                            if (url.trim().trimEnd('/') != snap.serverUrl) repo.setServerUrl(url)
                            message = "Pairing…"
                            val r = repo.pair(code)
                            message = if (r is SyncOutcome.Ok) "Paired." else outcomeText(r)
                            if (r is SyncOutcome.Ok) code = ""
                        }
                    }
                }
            }
            SettingRow("Status", if (snap.syncing) "Syncing…" else (snap.status ?: if (snap.paired) "Paired" else "Not paired"), icon = Ic.SYNC)
            SettingRow("Last sync", snap.lastSync?.let { formatMeta(it) } ?: "Never", icon = Ic.CLOCK)
            SettingRow("Waiting to send", "${snap.outboxCount} change${if (snap.outboxCount == 1) "" else "s"}", icon = Ic.SHARE)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlineButton("Sync now", icon = Ic.SYNC, enabled = !snap.syncing) { scope.launch { message = outcomeText(repo.sync()) } }
                if (snap.paired) OutlineButton("Unpair", color = c.danger) { dialog = "unpair" }
            }
            message?.let { Text(it, style = M.type.small.copy(color = c.ink), modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }

            Section("About")
            SettingRow("Calm Calendar ${BuildConfig.VERSION_NAME}", "Inter typeface, SIL Open Font License", icon = Ic.INFO)
            Spacer(Modifier.height(40.dp))
        }
    }

    when (dialog) {
        "week" -> ChoiceDialog("Week starts on", listOf(true, false), snap.weekStartMonday, { if (it) "Monday" else "Sunday" }, { dialog = null }) {
            scope.launch { repo.setWeekStart(it) }; dialog = null
        }
        "open" -> ChoiceDialog("Open on", OpenOn.entries, prefs.openOn, { it.label }, { dialog = null }) { prefs.updateOpenOn(it); dialog = null }
        "length" -> ChoiceDialog("Default event length", EVENT_LENGTHS, prefs.defaultLength, { Fmt.length(it) }, { dialog = null }) {
            prefs.updateDefaultLength(it); dialog = null
        }
        "calendar" -> ChoiceDialog("Default calendar", snap.liveCalendars, snap.defaultCalendar(prefs), { it.name }, { dialog = null }) {
            prefs.updateDefaultCalendar(it.id); dialog = null
        }
        "zone" -> ZonePickerDialog("Second time zone", allowOff = true, current = prefs.secondZone, onDismiss = { dialog = null }) {
            prefs.updateSecondZone(it); dialog = null
        }
        "theme" -> ChoiceDialog("Theme", Appearance.entries, prefs.appearance, { it.label }, { dialog = null }) { prefs.updateAppearance(it); dialog = null }
        "unpair" -> MDialog({ dialog = null }, "Unpair this phone?", buttons = {
            TextLink("Cancel", color = c.ink) { dialog = null }
            TextLink("Unpair", color = c.danger) {
                dialog = null
                scope.launch {
                    message = "Unpairing…"
                    message = when (repo.unpair()) {
                        SyncEngine.Unpaired.NOT_REVOKED -> null // the status line says the server couldn't be told
                        else -> "Unpaired. This phone no longer syncs."
                    }
                }
            }
        }) {
            Text(
                "This phone stops syncing with ${snap.serverUrl}. Your calendars stay on the phone.",
                style = M.type.body, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Eyebrow(title, Modifier.fillMaxWidth().padding(start = 20.dp, top = 22.dp, bottom = 4.dp))
}
