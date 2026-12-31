package dev.icode.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.MissingPage
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.isBusy

/**
 * Linux is not there yet, or its repair was interrupted: the one page for it, behind iCode's mark on
 * Home and in the terminal. It says what is downloaded, and only its button starts it.
 */
@Composable
internal fun LinuxMissing(onInstall: () -> Unit, modifier: Modifier = Modifier) {
    val state = LocalICodeSnapshot.current
    val interrupted = state.runtimeInstallReason != RuntimeInstallReason.Initial
    val size = (state.runtime as? RuntimeState.NotInstalled)?.size
    val free = state.storage?.availableBytes
    val tight = size != null && free != null && free < size.freeBytes
    MissingPage(
        title = if (interrupted) "The repair was interrupted" else "Linux is not installed",
        description = if (interrupted) "Your home folder is safe." else "The terminal, Git and coding agents run in it.",
        modifier = modifier,
        icon = IcodeIcons.Runtime,
        needed = true,
        note = size?.let {
            listOfNotNull(
                "Ubuntu 24.04",
                it.downloadBytes?.let(ByteSize::format),
                "needs ${ByteSize.format(it.freeBytes)} free",
                free?.takeIf { tight }?.let { left -> "you have ${ByteSize.format(left)}" },
            ).joinToString(" · ")
        },
        noteColor = if (tight) IcodeColors.Amber else IcodeColors.TextMuted,
    ) {
        IcodeButton(if (interrupted) "Repair" else "Install", onInstall, Modifier.fillMaxWidth(), busy = state.isBusy(BusyAction.Runtime))
    }
}
