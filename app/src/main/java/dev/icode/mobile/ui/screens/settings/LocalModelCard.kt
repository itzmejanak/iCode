package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * One on-device voice model (#80): its download, which fills the card, and once it is here, [action]
 * on it and the action's [result]. [note] says why this model, beside its size.
 */
@Composable
internal fun LocalModelCard(
    label: String,
    spec: LocalModelSpec,
    inventory: LocalVoiceInventory,
    note: String,
    result: @Composable () -> Unit = {},
    action: @Composable RowScope.() -> Unit = {},
) {
    val ready = inventory.ready(spec)
    val download = inventory.downloading?.takeIf { !ready && it.modelId == spec.id }
    val tone = when {
        ready -> LiquidTone.Done
        download?.error != null -> LiquidTone.Error
        else -> LiquidTone.Accent
    }
    IcodeLiquidCard(
        progress = when {
            ready -> 1f
            download != null -> download.progress
            else -> 0f
        },
        modifier = Modifier.fillMaxWidth(),
        tone = tone,
        footer = if (ready) null else ({ DownloadFooter(spec, inventory, download, note) }),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
            Icon(
                Icons.Outlined.Memory,
                contentDescription = null,
                modifier = Modifier.size(IcodeSizes.IconMd),
                tint = when (tone) {
                    LiquidTone.Done -> IcodeColors.Green
                    LiquidTone.Error -> IcodeColors.Error
                    LiquidTone.Accent -> IcodeColors.Accent
                },
            )
            Column(Modifier.weight(1f)) {
                Text(label, style = IcodeType.Body)
                Text(
                    download?.error ?: if (ready) "${spec.name} · Offline" else spec.name,
                    style = IcodeType.Caption.copy(color = if (download?.error != null) IcodeColors.Error else IcodeColors.TextSecondary),
                )
            }
            if (ready) action()
        }
        if (ready) result()
    }
}

@Composable
private fun RowScope.DownloadFooter(spec: LocalModelSpec, inventory: LocalVoiceInventory, download: LocalModelDownloadState?, note: String) {
    val gateway = LocalICodeGateway.current
    val running = download?.running == true
    // One comes at a time: this one can start once the other is here.
    val waiting = !running && inventory.downloading?.running == true
    val words = when {
        waiting -> "After the model that is downloading now"
        running && download?.progress != null -> with(download) { "${ByteSize.fromMegabytes((progress!! * totalMb).toInt())} of ${ByteSize.fromMegabytes(totalMb)}" }
        running -> download?.status.orEmpty()
        else -> "${ByteSize.fromMegabytes(inventory.missingMb(spec))} · $note"
    }
    Text(
        words,
        modifier = Modifier.weight(1f),
        style = if (running) IcodeType.MonoSmall.copy(color = IcodeColors.Accent) else IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
    )
    when {
        running -> SecondaryButton("Cancel", { gateway.dispatch(LocalModelIntent.CancelDownload) }, compact = true)
        !waiting -> PrimaryButton(if (download?.error != null) "Try again" else "Download", { gateway.dispatch(LocalModelIntent.Download(spec.id)) }, compact = true)
    }
}
