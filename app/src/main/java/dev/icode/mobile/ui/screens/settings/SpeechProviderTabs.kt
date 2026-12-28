package dev.icode.mobile.ui.screens.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LabeledTextField
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SettingRow
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.voice.Voices
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.ui.LocalICodeGateway

@Composable
internal fun ProviderGeneralTab(
    kind: SpeechProviderKind,
    saved: SpeechProvider?,
    name: String,
    onName: (String) -> Unit,
    address: String,
    onAddress: (String) -> Unit,
    language: String,
    onLanguage: (String) -> Unit,
    keyFrom: String?,
    onKeyFrom: (String?) -> Unit,
    assistantKeys: List<Pair<String, String>>,
    key: String,
    onKey: (String) -> Unit,
    replacingKey: Boolean,
    onReplacingKey: (Boolean) -> Unit,
    onRemove: (() -> Unit)?,
) {
    val android = kind == SpeechProviderKind.Android
    if (android) {
        IcodeSection("Android") {
            Text(
                "Android provides the speech service and keeps its voice choices in system settings.",
                style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
            )
        }
    } else {
        IcodeSection("Provider") {
            LabeledTextField("Name", name, onName, placeholder = kind.uiLabel)
            if (kind == SpeechProviderKind.OpenAI && assistantKeys.isNotEmpty()) {
                val options = listOf<String?>(null) + assistantKeys.map { it.first } + listOfNotNull(keyFrom?.takeIf { current -> assistantKeys.none { it.first == current } })
                IcodeSelect(
                    options = options,
                    selected = keyFrom,
                    optionLabel = { id -> assistantKeys.firstOrNull { it.first == id }?.second ?: if (id == null) "A key of its own" else "Linked assistant key" },
                    onSelect = onKeyFrom,
                    label = "API key",
                )
            }
            if (keyFrom == null) {
                when {
                    saved?.hasKey == true && !replacingKey -> SettingRow(
                        title = "API key",
                        modifier = Modifier.fillMaxWidth(),
                        subtitle = "Saved, never shown again",
                        leadingIcon = Icons.Outlined.GraphicEq,
                        onClick = { onReplacingKey(true) },
                    ) { SecondaryButton("Replace", { onReplacingKey(true) }, compact = true) }
                    else -> LabeledTextField("API key", key, onKey, placeholder = if (kind.needsKey) "Paste the key" else "Optional", secret = true)
                }
            }
            if (kind.asksAddress) LabeledTextField("Server address", address, onAddress, placeholder = "https://… or http://127.0.0.1:…", literal = true)
        }
    }
    IcodeSection {
        LabeledTextField("Language", language, onLanguage, placeholder = "Automatic: the phone's", literal = true)
    }
    onRemove?.let { remove ->
        IcodeSection {
            SettingRow(
                title = "Remove provider",
                modifier = Modifier.fillMaxWidth(),
                subtitle = "Forget its saved key and settings",
                leadingIcon = Icons.Outlined.DeleteOutline,
                leadingTint = IcodeColors.Error,
                titleColor = IcodeColors.Error,
                onClick = remove,
            )
        }
    }
}

@Composable
internal fun ProviderListeningTab(
    kind: SpeechProviderKind,
    draft: SpeechProvider,
    saved: SpeechProvider?,
    voice: VoiceState,
    model: String,
    onModel: (String) -> Unit,
    language: String,
    changed: Boolean,
    onDownload: (String) -> Unit,
    onCancelDownload: () -> Unit,
) {
    ProviderRouteLine("Audio", SpeechRules.where(draft))
    IcodeSection("Listening") {
        when {
            kind == SpeechProviderKind.Local -> LocalSpeechModelControl(
                language = language.ifBlank { null },
                inventory = voice.localModels,
                voice = voice,
                provider = saved,
                testEnabled = !changed,
                onDownload = onDownload,
                onCancel = onCancelDownload,
            )
            kind.models.isNotEmpty() -> IcodeSelect(kind.models, model.ifEmpty { kind.models.first() }, { it }, onModel, label = "Model")
            kind.asksAddress -> LabeledTextField("Recognition model", model, onModel, placeholder = "The server's model", literal = true)
        }
        if (kind == SpeechProviderKind.Android) {
            AndroidSettings("Voice input", "Android speech recognition settings", Icons.Outlined.GraphicEq, Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } else if (kind != SpeechProviderKind.Local && saved != null) {
            Test(voice, saved, enabled = !changed)
        }
        saved?.let { InUse(voice, it, SpeechWay.Listening, enabled = !changed) }
    }
}

@Composable
internal fun ProviderSpeakingTab(
    kind: SpeechProviderKind,
    draft: SpeechProvider,
    saved: SpeechProvider?,
    voice: VoiceState,
    region: String,
    onRegion: (String) -> Unit,
    voiceName: String,
    onVoiceName: (String) -> Unit,
    voiceModel: String,
    onVoiceModel: (String) -> Unit,
    speed: Float?,
    onSpeed: (Float) -> Unit,
    changed: Boolean,
    onDownload: (String) -> Unit,
    onCancelDownload: () -> Unit,
) {
    val speaking = kind.speaking ?: return
    val gateway = LocalICodeGateway.current
    ProviderRouteLine("Text", SpeechRules.where(draft, SpeechWay.Speaking))
    IcodeSection("Speaking") {
        val choices = saved?.let { voice.choices[it.id] }
        if (saved != null && speaking.voices == Voices.Listed) {
            LaunchedEffect(saved) { gateway.dispatch(SpeechIntent.Choices(saved.id)) }
        }
        speaking.regions?.let { RegionField(it, region, onRegion) }
        if (kind == SpeechProviderKind.Local) {
            val selectedId = voiceModel.ifBlank { voice.localModels.activeTtsId }
            val modelVoices = LocalModelCatalog.byId(selectedId)?.speakers.orEmpty()
            if (modelVoices.size > 1) FixedVoice(draft, Voices.Fixed(modelVoices, own = true), voiceName, onVoiceName)
            else WhereItGoes("This model uses its built-in voice.")
        } else {
            when (val voices = speaking.voices) {
                Voices.Android -> AndroidSettings("Voice and language", "Android text-to-speech settings", Icons.Outlined.RecordVoiceOver, Intent(TTS_SETTINGS))
                Voices.Listed -> Listed("Voice", saved, choices, choices?.voices, voiceName, onVoiceName)
                is Voices.Typed -> LabeledTextField("Voice", voiceName, onVoiceName, placeholder = "${voices.example}, or the server's own", literal = true)
                is Voices.Fixed -> FixedVoice(draft, voices, voiceName, onVoiceName)
            }
        }
        when {
            kind == SpeechProviderKind.Local -> LocalTtsModelControl(
                selectedId = voiceModel,
                inventory = voice.localModels,
                onSelect = onVoiceModel,
                onDownload = onDownload,
                onCancel = onCancelDownload,
            )
            speaking.models.isNotEmpty() -> IcodeSelect(speaking.models, voiceModel.ifEmpty { speaking.models.first() }, { it }, onVoiceModel, label = "Model")
            speaking.listsModels -> choices?.takeIf { it.problem == null }?.let { ListedSelect("Model", it.models, voiceModel, onVoiceModel) }
            kind.asksAddress -> LabeledTextField("Speech model", voiceModel, onVoiceModel, placeholder = "The server's model", literal = true)
        }
        if (speaking.speeds.isNotEmpty()) IcodeSelect(speaking.speeds, speed ?: 1f, VoiceRules::speedLabel, onSpeed, label = "Speed")
        speaking.note?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary)) }
        saved?.let {
            HearIt(voice, it, enabled = !changed)
            InUse(voice, it, SpeechWay.Speaking, enabled = !changed)
        }
    }
}

@Composable
private fun ProviderRouteLine(label: String, destination: String) {
    IcodeSection {
        Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            Text("$label →", style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted))
            Text(destination.ifBlank { "not configured" }, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary), maxLines = 1)
        }
    }
}
