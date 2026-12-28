package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSelect
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.VoiceState

@Composable
internal fun LocalSpeechModelControl(
    language: String?,
    inventory: LocalVoiceInventory,
    voice: VoiceState,
    provider: SpeechProvider?,
    testEnabled: Boolean,
    onDownload: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val model = LocalModelCatalog.recommendedSttFor(language)
    LocalModelDownloadCard(model, inventory, onDownload, onCancel, "Speech model", voice, provider, testEnabled)
}

@Composable
internal fun LocalTtsModelControl(
    selectedId: String,
    inventory: LocalVoiceInventory,
    onSelect: (String) -> Unit,
    onDownload: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val models = LocalModelCatalog.ttsModels()
    val selected = models.firstOrNull { it.id == selectedId } ?: models.firstOrNull { it.id == inventory.activeTtsId } ?: models.first()
    IcodeSelect(
        options = models,
        selected = selected,
        optionLabel = { it.name },
        optionDescription = { "${ByteSize.fromMegabytes(it.sizeMb)} · ${it.ramTier.label}" },
        onSelect = { onSelect(it.id) },
        label = "Voice model",
    )
    LocalModelDownloadCard(selected, inventory, onDownload, onCancel, "Voice model")
}

@Composable
private fun LocalModelDownloadCard(
    model: LocalModelSpec,
    inventory: LocalVoiceInventory,
    onDownload: (String) -> Unit,
    onCancel: () -> Unit,
    label: String,
    voice: VoiceState? = null,
    provider: SpeechProvider? = null,
    testEnabled: Boolean = false,
) {
    val installed = model.id in inventory.installedIds
    val download = inventory.downloading?.takeIf { it.modelId == model.id }
    val blockedByOtherDownload = inventory.downloading != null && download == null
    val progress = when {
        installed -> 1f
        download != null -> download.progress
        else -> 0f
    }
    val tone = when {
        download?.error != null -> LiquidTone.Error
        installed -> LiquidTone.Done
        else -> LiquidTone.Accent
    }
    IcodeLiquidCard(progress = progress, tone = tone, modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                    Text(label, style = IcodeType.Label.copy(color = IcodeColors.TextPrimary))
                    Text(model.name, style = IcodeType.Body)
                }
                if (provider != null && voice != null) SpeechTestActions(voice, provider, testEnabled)
            }
            if (provider != null && voice != null) SpeechTestFeedback(voice, provider)
            Text(
                when {
                    installed -> "Offline · ${model.license}"
                    download?.error != null -> download.error
                    download != null -> download.status + (download.progress?.let { " · ${(it * 100).toInt()}%" } ?: "")
                    blockedByOtherDownload -> "Another model is downloading."
                    else -> "${ByteSize.fromMegabytes(model.sizeMb)} · ${model.ramTier.label} RAM · ${model.license}"
                },
                style = IcodeType.Caption.copy(color = if (download?.error != null) IcodeColors.Error else IcodeColors.TextSecondary),
            )
            when {
                installed -> Unit
                download?.error != null -> PrimaryButton("Try again", { onDownload(model.id) }, compact = true)
                download != null -> SecondaryButton("Cancel", onCancel, compact = true)
                blockedByOtherDownload -> Unit
                else -> PrimaryButton("Download", { onDownload(model.id) }, compact = true)
            }
        }
    }
}
