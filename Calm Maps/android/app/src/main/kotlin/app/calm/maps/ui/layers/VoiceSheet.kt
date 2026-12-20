package app.calm.maps.ui.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.calm.maps.core.speech.EngineChoice
import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.core.speech.VoicePack
import app.calm.maps.core.speech.VoicePackState
import app.calm.maps.core.speech.VoicePacks
import app.calm.maps.core.speech.VoicePreference
import app.calm.maps.core.speech.VoiceDownload
import app.calm.maps.data.speech.VoicePackStore
import app.calm.maps.data.speech.VoiceSettings
import app.calm.maps.service.VoiceGuide
import app.calm.maps.ui.components.Chip
import app.calm.maps.ui.components.ChipStyle
import app.calm.maps.ui.components.OutlinedButton
import app.calm.maps.ui.components.PrimaryButton
import app.calm.maps.ui.theme.CalmIcons
import app.calm.maps.ui.theme.M

/** Everything the Voice screen shows. */
data class VoiceUi(
    val preference: VoicePreference,
    /** The Calm voice shown: the chosen one, or one tapped to look at before downloading. */
    val pack: VoicePack,
    val packState: VoicePackState,
    /** Whether [pack] is the one downloaded and chosen, so it can speak. */
    val packReady: Boolean,
    val calmFellBack: Boolean,
    val onWifi: Boolean,
    val level: VoiceLevel,
)

/** What the Voice screen's controls do. */
data class VoiceActions(
    val onPreference: (VoicePreference) -> Unit = {},
    val onPack: (VoicePack) -> Unit = {},
    val onDownload: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onTryAgain: () -> Unit = {},
    val onTest: () -> Unit = {},
    val onLevel: (VoiceLevel) -> Unit = {},
)

/**
 * "Voice", reached from Layers → Driving (ADR 0010 decision 11): who speaks (the phone's voice or Calm voice), which
 * Calm voice and its download, Test voice, and how much it says. Settings, the download and the test voice live
 * outside the screen, so a download carries on when it closes.
 */
@Composable
fun VoicePage(visibleHeight: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { VoiceSettings.get(context) }
    val store = remember { VoicePackStore.get(context) }
    val states by store.states.collectAsState()
    val chosen by settings.pack.collectAsState()
    val level by settings.level.collectAsState()
    val choice by settings.preferenceChoice.collectAsState()
    val broken by settings.calmBrokenOnVersion.collectAsState()
    var looking by remember { mutableStateOf<VoicePack?>(null) }
    var tester by remember { mutableStateOf<VoiceGuide?>(null) }
    DisposableEffect(Unit) { onDispose { tester?.shutdown() } }

    val chosenReady = states[chosen.id] == VoicePackState.Ready
    val facts = voiceFacts(choice, broken, chosenReady)
    val shown = looking ?: chosen
    val ui = VoiceUi(
        preference = facts.preference,
        pack = shown,
        packState = states[shown.id] ?: VoicePackState.NotDownloaded,
        packReady = shown == chosen && chosenReady,
        calmFellBack = EngineChoice.calmFellBack(facts),
        onWifi = remember(states) { store.onWifi() },
        level = level,
    )
    VoiceContent(
        ui = ui,
        visibleHeight = visibleHeight,
        onBack = onBack,
        actions = VoiceActions(
            onPreference = settings::setPreference,
            onPack = { p ->
                if (states[p.id] == VoicePackState.Ready) {
                    settings.choosePack(p)
                    looking = null
                } else {
                    looking = p.takeIf { it != chosen }
                }
            },
            onDownload = { store.download(shown) },
            onDelete = { store.delete(shown) },
            onTryAgain = settings::clearCalmBroken,
            onTest = { (tester ?: VoiceGuide(context).also { tester = it }).say(TEST_VOICE_LINE) },
            onLevel = settings::setLevel,
        ),
    )
}

@Composable
fun VoiceContent(ui: VoiceUi, visibleHeight: Dp, onBack: () -> Unit, actions: VoiceActions) {
    val c = M.colors
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxWidth().height((visibleHeight - 15.dp).coerceAtLeast(0.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).background(c.surface2, CircleShape).clip(CircleShape).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(CalmIcons.Chevron, "Back to layers", tint = c.ink, modifier = Modifier.size(18.dp).rotate(180f))
                }
                Column {
                    Text("LAYERS", style = M.type.eyebrow)
                    Text("Voice", style = M.type.title.copy(fontSize = 24.sp, lineHeight = 27.sp))
                }
            }

            Label("Who speaks", top = 14.dp)
            ChoiceRow(
                title = "Phone\u2019s voice",
                sub = PHONE_VOICE_LINE,
                selected = ui.preference == VoicePreference.PHONE || ui.calmFellBack,
                onClick = { actions.onPreference(VoicePreference.PHONE) },
            )
            ChoiceRow(
                title = "Calm voice",
                sub = calmVoiceLine(ui.pack, ui.packState, ui.calmFellBack, ui.onWifi),
                selected = ui.preference == VoicePreference.CALM && ui.packReady && !ui.calmFellBack,
                enabled = ui.packReady,
                onClick = { actions.onPreference(VoicePreference.CALM) },
            )

            Label("Calm voice", top = 14.dp)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for (p in VoicePacks.ALL) {
                    Chip(p.name, style = if (p == ui.pack) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { actions.onPack(p) })
                }
            }
            Text(
                "${ui.pack.description} \u00B7 ${VoiceDownload.megabytes(ui.pack)} MB",
                style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp, color = c.ink),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp),
            )
            when (val s = ui.packState) {
                is VoicePackState.Downloading -> Progress(s.fraction)
                VoicePackState.Unpacking -> Progress(1f)
                else -> {}
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (ui.packState) {
                    VoicePackState.NotDownloaded, is VoicePackState.Failed ->
                        PrimaryButton(
                            (if (ui.packState is VoicePackState.Failed) "Try again: " else "") + VoiceDownload.offer(ui.pack, ui.onWifi),
                            actions.onDownload,
                        )
                    VoicePackState.Ready -> {
                        if (ui.calmFellBack) OutlinedButton("Try Calm voice again", actions.onTryAgain, Modifier.weight(1f))
                        OutlinedButton("Delete voice", actions.onDelete, Modifier.weight(1f))
                    }
                    else -> {}
                }
            }
            OutlinedButton(
                "Test voice", actions.onTest,
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp),
                icon = app.calm.maps.ui.navigation.NavigationIcons.Volume,
            )

            Label("How much it says", top = 16.dp)
            Row(
                Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                for (l in VoiceLevel.entries) {
                    Chip(l.label, style = if (l == ui.level) ChipStyle.ON else ChipStyle.OUTLINED, onClick = { actions.onLevel(l) })
                }
            }
            Text(
                voiceLevelLine(ui.level),
                style = M.type.small.copy(fontSize = 13.sp, lineHeight = 18.sp),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp),
            )
            Text(
                "The voice button while driving switches between these too.",
                style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 4.dp),
            )

            Text(
                "${ui.pack.name}: ${ui.pack.credit}. Runs on sherpa-onnx and espeak-ng.",
                style = M.type.small.copy(fontSize = 11.5.sp, lineHeight = 15.sp),
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp),
            )
            Spacer(Modifier.height(40.dp + navBottom))
        }
    }
}

/** `.label`: 11sp bold caps, 0.14em apart, muted. */
@Composable
private fun Label(text: String, top: Dp) {
    Text(
        text.uppercase(),
        style = M.type.eyebrow.copy(letterSpacing = 0.14.em),
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = top),
    )
}

/** One of two choices: a peach dot when chosen, the title and a line under it. Faded and not tappable when not [enabled]. */
@Composable
private fun ChoiceRow(title: String, sub: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val c = M.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(start = 22.dp, end = 22.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(22.dp).alpha(if (enabled) 1f else 0.4f).border(2.dp, if (selected) c.accent else c.hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(11.dp).background(c.accent, CircleShape))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = M.type.chip.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (enabled) c.ink else c.ink2),
            )
            Text(sub, style = M.type.small.copy(fontSize = 12.5.sp, lineHeight = 16.sp), modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** A thin peach bar for the download. */
@Composable
private fun Progress(fraction: Float) {
    val c = M.colors
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 10.dp).height(6.dp).background(c.surface2, shape)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(c.accent, shape))
    }
}
