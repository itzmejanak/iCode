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
import dev.icode.mobile.designsystem.IcodeSetupPage
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.SystemAccess
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.OnboardingRoute
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Linux runtime installation, repair, and reset:
 * Calm Glass Wash liquid progress hero card + 4-stage pipeline + slide-up Terminal Output Sheet.
 */
@Composable
fun RuntimeInstallingScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val runtime = state.runtime
    val reason = state.runtimeInstallReason
    var showSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(actions.captureMode, runtime, reason, state.systemAccess) {
        if (actions.captureMode) return@LaunchedEffect
        when (runtime) {
            is RuntimeState.NotInstalled -> gateway.dispatch(installIntent(reason))
            is RuntimeState.Ready -> leave(actions, state.systemAccess, state.runtimeTools.offerPending, state.web.consentPending)
            else -> Unit
        }
    }

    val failed = runtime as? RuntimeState.Failed
    val rebuilding = reason != RuntimeInstallReason.Initial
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
                    SecondaryButton(
                        if (rebuilding) "Back" else "Skip",
                        { leave(actions, state.systemAccess, toolsPending = false, deviceInfoPending = state.web.consentPending) },
                    )
                    if (failed.recoverable) PrimaryButton("Retry", { gateway.dispatch(installIntent(reason)) })
                } else if (rebuilding) {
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

    if (rebuilding) {
        Column(Modifier.fillMaxSize()) {
            IcodeTopBar(
                title = if (reason == RuntimeInstallReason.Repair) "Repair Runtime" else "Reset Runtime",
                subtitle = "Ubuntu 24.04 · Safe to run in background",
                onBack = actions.back,
            )
            Box(Modifier.weight(1f).fillMaxWidth()) { body() }
            bar()
        }
    } else {
        IcodeSetupPage(
            stage = "Linux Runtime",
            stepIndex = 0,
            stepError = failed != null,
            bar = bar,
        ) {
            body()
        }
    }

    if (showSheet) {
        TerminalOutputSheet(
            title = "Linux Runtime · ${runtimeStepLabel(runtime)}",
            subtitle = "Ubuntu 24.04 · ARM64",
            lines = runtimeLogLines(runtime),
            onClose = { showSheet = false },
        )
    }
}

private fun leave(actions: NavigationActions, access: SystemAccess?, toolsPending: Boolean, deviceInfoPending: Boolean) {
    if (toolsPending) {
        actions.replace(Route.RuntimeTools)
        return
    }
    if (actions.canGoBack) {
        actions.back()
        return
    }
    OnboardingRoute.afterRuntime(access, toolsPending = false, deviceInfoPending = deviceInfoPending)?.let { actions.replace(it) }
}

private fun installIntent(reason: RuntimeInstallReason): ICodeIntent = when (reason) {
    RuntimeInstallReason.Initial -> ICodeIntent.InstallRuntime
    RuntimeInstallReason.Repair -> ICodeIntent.RepairRuntime
    RuntimeInstallReason.Reset -> ICodeIntent.ResetRuntime
}
