package app.calm.calendar.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import app.calm.calendar.data.Snapshot
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.calm.calendar.data.Repository
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime

/** Overlay screens on top of the home (agenda / month). */
sealed interface Screen {
    data class Day(val date: LocalDate) : Screen
    /** New event (eventId null) or an existing occurrence. */
    data class Editor(
        val eventId: String? = null,
        val recurrenceId: String? = null,
        val date: LocalDate? = null,
        val time: LocalTime? = null,
    ) : Screen
    data class QuickAdd(val date: LocalDate?) : Screen
    data object Search : Screen
    data object Settings : Screen
}

@Composable
fun CalmRoot(repo: Repository) {
    val snap by repo.state.collectAsState()
    var month by rememberSaveable { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(LocalDate.now()) }
    var jump by remember { mutableStateOf(0) } // bumps when the agenda should scroll to `anchor`
    val stack = remember { mutableStateListOf<Screen>() }
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) { delay(30_000); today = LocalDate.now() }
    }

    fun open(s: Screen) { stack.add(s) }
    fun close() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    fun goToAgenda(d: LocalDate) { anchor = d; month = false; jump++ }

    // A tapped reminder: wait for the first load (cold start), then show the agenda at that
    // day with the occurrence's editor on top. A vanished event just lands on the agenda.
    val openRequest by repo.openRequest.collectAsState()
    LaunchedEffect(openRequest, snap.loaded) {
        val r = openRequest ?: return@LaunchedEffect
        if (!snap.loaded) return@LaunchedEffect
        stack.clear()
        r.date?.let { goToAgenda(it) }
        if (snap.events.any { it.id == r.eventId && it.isLive() }) open(Screen.Editor(r.eventId, r.recurrenceId))
        repo.requestOpen(null)
    }

    BackHandler(enabled = stack.isNotEmpty() || month) {
        if (stack.isNotEmpty()) close() else month = false
    }

    CompositionLocalProvider(LocalSnapshot provides snap) {
    Box(Modifier.fillMaxSize().background(Calm.colors.background)) {
        Box(Modifier.fillMaxSize().systemBarsPadding().pinch(
            onPinchOut = { month = true },
            onPinchIn = { month = false; jump++ },
        )) {
            if (month) {
                MonthScreen(
                    snap = snap, today = today, initial = anchor,
                    onDay = { goToAgenda(it) },
                    onLongDay = { open(Screen.QuickAdd(it)) },
                    onTitle = { goToAgenda(anchor) },
                    onVisibleMonth = { anchor = it },
                    onSearch = { open(Screen.Search) }, onSettings = { open(Screen.Settings) },
                )
            } else {
                AgendaScreen(
                    snap = snap, today = today, anchor = anchor, jump = jump,
                    onAnchor = { anchor = it },
                    onTitle = { month = true },
                    onOpen = { o -> open(Screen.Editor(o.event.id, o.recurrenceId)) },
                    onDay = { open(Screen.Day(it)) },
                    onLongDay = { open(Screen.QuickAdd(it)) },
                    onSearch = { open(Screen.Search) }, onSettings = { open(Screen.Settings) },
                )
            }
            // "+" at the bottom right: a flat ink-edged square on Paper, a rounded raised tile on Daylight
            // (amber stays reserved for today and now).
            val c = Calm.colors
            val fab = if (c.cards) RoundedCornerShape(18.dp) else RectangleShape
            Box(
                Modifier.align(Alignment.BottomEnd).padding(20.dp).size(56.dp).clip(fab)
                    .background(if (c.cards) c.surface else c.background, fab)
                    .border(1.dp, if (c.cards) c.ink2 else c.ink, fab),
                contentAlignment = Alignment.Center,
            ) { IconAction(CalmIcon.PLUS, "Quick add", 22.dp) { open(Screen.QuickAdd(null)) } }
        }

        stack.forEach { s ->
            Box(Modifier.fillMaxSize().background(Calm.colors.background).systemBarsPadding()) {
                when (s) {
                    is Screen.Day -> DayScreen(
                        snap, s.date, today, onBack = ::close,
                        onOpen = { o -> open(Screen.Editor(o.event.id, o.recurrenceId)) },
                        onNewAt = { d, t -> open(Screen.Editor(date = d, time = t)) },
                    )
                    is Screen.Editor -> EditorScreen(repo, snap, s, onDone = ::close)
                    is Screen.QuickAdd -> QuickAddScreen(
                        repo, snap, s.date, today, onDone = ::close,
                        onMore = { d -> close(); open(Screen.Editor(date = d)) },
                    )
                    Screen.Search -> SearchScreen(snap, today, onBack = ::close, onOpen = { o -> open(Screen.Editor(o.event.id, o.recurrenceId)) })
                    Screen.Settings -> SettingsScreen(repo, snap, onBack = ::close)
                }
            }
        }
    }
    }
}

val LocalSnapshot = compositionLocalOf<Snapshot?> { null }
