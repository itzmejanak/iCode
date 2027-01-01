package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeActionBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.DownloadsRules
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.OnboardingRoute
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LinuxMissing
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Linux runtime installation, repair, and reset. Opening it starts nothing: while Linux is missing it
 * says what is downloaded and asks ([LinuxMissing]). Then:
 * Calm Glass Wash liquid progress hero card + 4-stage pipeline + slide-up Terminal Output Sheet.
 */
@Composable
fun RuntimeInstallingScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val runtime = state.runtime
    val reason = state.runtimeInstallReason
    var showSheet by rememberSaveable { mutableStateOf(false) }

    // Built anew it has no tools: they are chosen next, unless the first start brings them.
    LaunchedEffect(actions.captureMode, runtime, reason, state.setup.loaded) {
        if (actions.captureMode || runtime !is RuntimeState.Ready) return@LaunchedEffect
        val next = OnboardingRoute.afterRuntime(state.setup, state.runtimeTools.offerPending)
        if (next == Route.RuntimeTools || !actions.canGoBack) actions.replace(next) else actions.back()
    }

    val failed = runtime as? RuntimeState.Failed
    val install = { gateway.dispatch(reason.intent) }
    val leave = { if (actions.canGoBack) actions.back() else actions.replace(Route.LauncherHome) }
    if (runtime is RuntimeState.NotInstalled) {
        Column(Modifier.fillMaxSize()) {
            IcodeTopBar("Linux Runtime", onBack = leave)
            LinuxMissing(install, Modifier.weight(1f))
        }
        return
    }
    val storage = state.storage
    val bar: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            TerminalOutputBar(
                liveLine = failed?.reason ?: runtimeDetailOf(runtime) ?: runtimeLabelOf(runtime),
                onClick = { showSheet = true },
                label = if (failed != null) "Logs" else "Output",
                error = failed != null,
            )
            IcodeActionBar(
                title = storage?.let { "${ByteSize.format(it.availableBytes)} free on phone" } ?: "Checking available storage…",
                caption = storage?.let { "of ${ByteSize.format(it.totalBytes)}" },
                leading = { Icon(Icons.Outlined.Storage, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconMd)) },
            ) {
                if (failed != null) {
                    SecondaryButton("Back", leave)
                    if (failed.recoverable) PrimaryButton("Retry", install)
                } else {
                    SecondaryButton("Downloads", { actions.navigate(Route.Downloads) })
                }
            }
        }
    }

    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(IcodeSpacing.Gutter),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space5),
        ) {
            if (failed != null) {
                RuntimeFailureView(failed)
            } else {
                PageHeading(
                    title = when (reason) {
                        RuntimeInstallReason.Initial -> "Installing Linux"
                        RuntimeInstallReason.Repair -> "Repairing Linux"
                        RuntimeInstallReason.Reset -> "Resetting Linux"
                    },
                    description = "Ubuntu 24.04 LTS · ARM64 container",
                )
                RuntimeHeroLiquidCard(runtime)
                RuntimePipeline(runtime)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(
            title = when (reason) {
                RuntimeInstallReason.Initial -> "Linux Runtime"
                RuntimeInstallReason.Repair -> "Repair Runtime"
                RuntimeInstallReason.Reset -> "Reset Runtime"
            },
            subtitle = "Ubuntu 24.04 · Safe to run in background",
            onBack = leave,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) { body() }
        bar()
    }

    if (showSheet) {
        TerminalOutputSheet(
            title = "Linux",
            words = failed?.reason ?: runtimeStepLabel(runtime),
            lines = DownloadsRules.runtimeLog(runtime),
            onClose = { showSheet = false },
            tone = if (failed != null) IcodeTone.Error else IcodeTone.Neutral,
            fraction = if (failed != null) 1f else runtimeFractionOf(runtime),
        )
    }
}
