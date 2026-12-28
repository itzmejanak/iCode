package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.GraphicEq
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.BottomBarItem
import dev.icode.mobile.designsystem.IcodeBottomBar
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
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
import dev.icode.mobile.domain.AiIconResolver
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.AiIconBadge
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

private enum class VoiceSettingsTab { Voice, Providers }

/**
 * Settings › Assistant › Voice: the listening and speaking choices share one page with their
 * providers.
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
                title = if (tab == VoiceSettingsTab.Voice) "Voice" else "Providers",
                subtitle = if (tab == VoiceSettingsTab.Voice) "Listening and spoken answers" else "Providers that hear you or read aloud",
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
                    VoiceSettingsTab.Voice -> VoiceTabContent(
                        voice = voice,
                        onChoose = { choosing = it },
                        onAllowMicrophone = { gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone)) },
                        onReadAloud = { enabled ->
                            gateway.dispatch(VoiceIntent.ChooseSpokenReplies(if (enabled) SpokenReplies.InBubble else SpokenReplies.Off))
                        },
                        onSample = { gateway.dispatch(if (voice.speaking) VoiceIntent.Silence else VoiceIntent.Sample) },
                    )
                    VoiceSettingsTab.Providers -> SpeechProvidersTabContent(voice, ::openProvider)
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
                    openProvider(SpeechProvider("", kind, kind.uiLabel))
                }
            }
        }
    }
}

@Composable
private fun VoiceTabContent(
    voice: dev.icode.mobile.domain.voice.VoiceState,
    onChoose: (SpeechWay) -> Unit,
    onAllowMicrophone: () -> Unit,
    onReadAloud: (Boolean) -> Unit,
    onSample: () -> Unit,
) {
    if (!voice.microphone) {
        IcodeSection("Microphone") {
            IcodeCard(Modifier.fillMaxWidth(), borderColor = IcodeColors.Amber.copy(alpha = 0.55f)) {
                Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Mic, contentDescription = null, tint = IcodeColors.Amber)
                        Column(Modifier.weight(1f)) {
                            Text("Allow microphone", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                            Text("Needed when you speak to the assistant", style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
                        }
                    }
                    PrimaryButton("Allow", onAllowMicrophone, Modifier.fillMaxWidth(), compact = true)
                }
            }
        }
    }
    IcodeSection("Listening") {
        SpeechChoiceRow(
            label = "Speech recognition",
            provider = voice.chosen(SpeechWay.Listening),
            way = SpeechWay.Listening,
            onChoose = { onChoose(SpeechWay.Listening) },
        )
    }
    IcodeSection("Speaking") {
        SettingRow(
            title = "Read aloud",
            modifier = Modifier.fillMaxWidth(),
            subtitle = if (voice.spoken == SpokenReplies.Off) "Answers stay on screen" else "Floating assistant answers are spoken",
            leadingIcon = Icons.Outlined.RecordVoiceOver,
            onClick = { onReadAloud(voice.spoken == SpokenReplies.Off) },
        ) {
            IcodeToggle(checked = voice.spoken != SpokenReplies.Off, onCheckedChange = onReadAloud)
        }
        SpeechChoiceRow(
            label = "Voice",
            provider = voice.chosen(SpeechWay.Speaking),
            way = SpeechWay.Speaking,
            playing = voice.speaking,
            onChoose = { onChoose(SpeechWay.Speaking) },
            onSample = onSample,
        )
    }
}

@Composable
private fun SpeechChoiceRow(
    label: String,
    provider: SpeechProvider,
    way: SpeechWay,
    playing: Boolean = false,
    onChoose: () -> Unit,
    onSample: (() -> Unit)? = null,
) {
    SettingRow(
        title = label,
        modifier = Modifier.fillMaxWidth(),
        subtitle = "${provider.uiName} · ${shortDestination(provider, way)}",
        leading = {
            AiIconBadge(
                AiIconResolver.resolveSpeechProvider(provider),
                highlighted = true,
                fallback = if (way == SpeechWay.Listening) Icons.Outlined.GraphicEq else Icons.Outlined.RecordVoiceOver,
            )
        },
        onClick = onChoose,
    ) {
        if (onSample != null) {
            IconButton(onClick = onSample) {
                Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, contentDescription = if (playing) "Stop sample" else "Play sample", tint = IcodeColors.Accent)
            }
        }
        Chevron()
    }
}

private fun shortDestination(provider: SpeechProvider, way: SpeechWay): String = when (provider.kind) {
    SpeechProviderKind.Android -> if (way == SpeechWay.Listening) "Android speech service" else "This phone"
    SpeechProviderKind.Local -> "This phone · offline"
    else -> SpeechRules.where(provider, way).ifBlank { "Server" }
}
