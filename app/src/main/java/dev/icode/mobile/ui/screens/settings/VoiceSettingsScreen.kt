package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.IcodeBottomBar
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IcodeToggle
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.designsystem.behindSheet
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private enum class VoiceSettingsTab { Voice, Providers }

/**
 * Settings › Assistant › Voice (docs/voice-and-phone-control.md): who listens and who speaks, and the
 * providers they are chosen from.
 */
@Composable
fun VoiceSettingsScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val voice = LocalICodeSnapshot.current.voice
    var tab by rememberSaveable { mutableStateOf(VoiceSettingsTab.Voice) }
    var choosing by rememberSaveable { mutableStateOf<SpeechWay?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    RefreshOnResume { gateway.dispatch(VoiceIntent.Refresh) }

    fun openProvider(provider: SpeechProvider) {
        adding = false
        choosing = null
        gateway.dispatch(SpeechIntent.Edit(provider))
        actions.navigate(Route.SpeechProvider)
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().behindSheet(choosing != null || adding)) {
            IcodeTopBar(
                title = "Voice",
                subtitle = if (tab == VoiceSettingsTab.Voice) "Who hears you and reads aloud" else "Add one, or change one",
                onBack = actions.back,
                actions = {
                    if (tab == VoiceSettingsTab.Providers) {
                        IconButton(onClick = { adding = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "Add provider", tint = IcodeColors.TextPrimary)
                        }
                    }
                },
            )
            IcodePageColumn(Modifier.weight(1f)) {
                when (tab) {
                    VoiceSettingsTab.Voice -> VoiceTab(
                        voice = voice,
                        onChoose = { choosing = it },
                        onAllowMicrophone = { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone)) },
                        onReadAloud = { enabled ->
                            gateway.dispatch(VoiceIntent.ChooseSpokenReplies(if (enabled) SpokenReplies.InBubble else SpokenReplies.Off))
                        },
                        onSample = { gateway.dispatch(if (voice.speaking) VoiceIntent.Silence else VoiceIntent.Sample) },
                    )
                    VoiceSettingsTab.Providers -> SpeechProvidersTab(voice, ::openProvider)
                }
            }
            IcodeBottomBar(
                items = listOf(
                    BottomBarItem("Voice", onClick = { tab = VoiceSettingsTab.Voice }, active = tab == VoiceSettingsTab.Voice),
                    BottomBarItem(
                        label = "Providers",
                        onClick = { tab = VoiceSettingsTab.Providers },
                        active = tab == VoiceSettingsTab.Providers,
                        count = voice.providers.size,
                        countTone = if (voice.failures.isEmpty()) IcodeTone.Neutral else IcodeTone.Error,
                        alert = voice.failures.isNotEmpty(),
                    ),
                ),
            )
        }
        choosing?.let { way ->
            IcodeSheetOverlay(onClose = { choosing = null }) {
                SpeechChooserSheet(
                    way = way,
                    voice = voice,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    onClose = { choosing = null },
                    onProviders = {
                        choosing = null
                        tab = VoiceSettingsTab.Providers
                    },
                )
            }
        }
        if (adding) {
            IcodeSheetOverlay(onClose = { adding = false }) {
                SpeechKindSheet(Modifier.align(Alignment.BottomCenter), onClose = { adding = false }) { kind ->
                    openProvider(SpeechProvider("", kind, kind.label))
                }
            }
        }
    }
}

@Composable
private fun VoiceTab(
    voice: VoiceState,
    onChoose: (SpeechWay) -> Unit,
    onAllowMicrophone: () -> Unit,
    onReadAloud: (Boolean) -> Unit,
    onSample: () -> Unit,
) {
    if (!voice.microphone) {
        IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Amber.copy(alpha = 0.6f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Mic, contentDescription = null, tint = IcodeColors.Amber)
                Column(Modifier.weight(1f)) {
                    Text("Microphone", style = IcodeType.Body)
                    Text("Allow it to speak to the assistant", style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
                }
                PrimaryButton("Allow", onAllowMicrophone, compact = true)
            }
        }
    }
    IcodeSection("Listening") {
        val listener = voice.chosen(SpeechWay.Listening)
        ChoiceRow(listener.name, listener, SpeechRules.where(listener), onClick = { onChoose(SpeechWay.Listening) })
    }
    IcodeSection("Speaking") {
        val reads = voice.spoken != SpokenReplies.Off
        SettingRow(
            title = "Read aloud",
            modifier = Modifier.fillMaxWidth(),
            subtitle = "Answers in the floating assistant",
            leadingIcon = Icons.Outlined.RecordVoiceOver,
            onClick = { onReadAloud(!reads) },
        ) {
            IcodeToggle(checked = reads, onCheckedChange = onReadAloud)
        }
        val speaker = voice.chosen(SpeechWay.Speaking)
        ChoiceRow("Voice", speaker, if (voice.speaking) "Playing a sample…" else SpeechRules.where(speaker, SpeechWay.Speaking), onClick = { onChoose(SpeechWay.Speaking) }) {
            IconButton(onClick = onSample) {
                Icon(
                    if (voice.speaking) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                    contentDescription = if (voice.speaking) "Stop the sample" else "Play a sample",
                    tint = IcodeColors.Accent,
                )
            }
        }
    }
}

/** The provider chosen for one way, and where what it does goes. */
@Composable
private fun ChoiceRow(title: String, provider: SpeechProvider, words: String, onClick: () -> Unit, action: RowAction = {}) {
    IcodeListRow(
        card = true,
        title = title,
        subtitle = words,
        onClick = onClick,
        leading = { KindBadge(provider, highlighted = true) },
        trailing = {
            action()
            Chevron()
        },
    )
}
