package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeEnvIcon
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.domain.RuntimeInstallStep
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.percentOf

@Composable
internal fun RuntimeHeroLiquidCard(runtime: RuntimeState) {
    val fraction = runtimeFractionOf(runtime)
    val tone = if (runtime is RuntimeState.Ready) LiquidTone.Done else LiquidTone.Accent
    IcodeLiquidCard(
        progress = fraction,
        tone = tone,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space4),
        ) {
            IcodeEnvIcon(modifier = Modifier.size(IcodeSizes.EnvIconHero))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        when {
                            runtime is RuntimeState.Ready -> "100%"
                            fraction != null -> percentOf(fraction)
                            else -> "…"
                        },
                        style = IcodeType.Display,
                    )
                    runtimeDetailOf(runtime)?.let { detail ->
                        Text(detail, style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(runtimeLabelOf(runtime), style = IcodeType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun RuntimePipeline(runtime: RuntimeState) {
    val activeIdx = activePhaseIndex(runtime)
    val detail = runtimeDetailOf(runtime)
    val stages = listOf(
        PhaseSpec("Download Ubuntu 24.04", if (activeIdx == 0) detail ?: "Downloading archive…" else if (activeIdx > 0) "SHA-256 verified" else "Pinned rootfs archive"),
        PhaseSpec("Extract root filesystem", if (activeIdx == 1) detail ?: "Unpacking files…" else if (activeIdx > 1) "Files unpacked" else "Direct unpack into runtime"),
        PhaseSpec("Configure environment", if (activeIdx == 2) "Writing shell, sudo & GnuPG…" else if (activeIdx > 2) "Guest configured" else "Shell prompt, sudo & GnuPG"),
        PhaseSpec("Verify health check", if (activeIdx == 3) "Running boot check…" else if (activeIdx > 3) "Ubuntu ready" else "Boot check inside PRoot"),
    )
    Column(Modifier.fillMaxWidth()) {
        Divider()
        stages.forEachIndexed { index, spec ->
            val done = index < activeIdx
            val active = index == activeIdx
            val tag = when {
                done -> "Done"
                active -> runtimeFractionOf(runtime)?.let(::percentOf) ?: "Active"
                else -> "Queued"
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
            ) {
                Box(Modifier.size(IcodeSizes.PhaseDot), contentAlignment = Alignment.Center) {
                    when {
                        done -> Icon(Icons.Outlined.Check, contentDescription = null, tint = IcodeColors.Green, modifier = Modifier.size(IcodeSizes.IconSm))
                        active -> IcodeSpinner(size = IcodeSizes.IconSm)
                        else -> Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.DotMd))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        spec.title,
                        style = IcodeType.Body.copy(
                            color = when {
                                active -> IcodeColors.TextPrimary
                                done -> IcodeColors.TextSecondary
                                else -> IcodeColors.TextMuted
                            },
                        ),
                    )
                    Text(spec.subtitle, style = IcodeType.MonoSmall.copy(color = if (active) IcodeColors.TextSecondary else IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    tag,
                    style = IcodeType.MonoSmall.copy(
                        color = when {
                            done -> IcodeColors.Green
                            active -> IcodeColors.Accent
                            else -> IcodeColors.TextMuted
                        },
                    ),
                )
            }
            Divider()
        }
    }
}

@Composable
internal fun RuntimeFailureView(failed: RuntimeState.Failed) {
    Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space4)) {
        Box(
            Modifier
                .size(IcodeSizes.MarkMd)
                .clip(IcodeShapes.Small)
                .background(IcodeColors.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = IcodeColors.Error, modifier = Modifier.size(IcodeSizes.IconLg))
        }
        PageHeading(
            title = "Couldn’t install Linux",
            description = if (failed.recoverable) "Retry now, or skip and set it up later from Settings." else "This device cannot run the Linux runtime.",
        )
        IcodeLiquidCard(progress = 1f, tone = LiquidTone.Error, modifier = Modifier.fillMaxWidth()) {
            Text("Installation stopped", style = IcodeType.Title.copy(color = IcodeColors.Error))
            Text(failed.reason, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary))
        }
    }
}

private data class PhaseSpec(val title: String, val subtitle: String)

private fun activePhaseIndex(runtime: RuntimeState): Int = when (runtime) {
    is RuntimeState.Downloading, is RuntimeState.NotInstalled, RuntimeState.Unknown -> 0
    is RuntimeState.Installing -> when (runtime.step) {
        RuntimeInstallStep.Preparing -> 0
        RuntimeInstallStep.Extracting -> 1
        RuntimeInstallStep.Configuring -> 2
        RuntimeInstallStep.Verifying -> 3
    }
    is RuntimeState.Ready -> 4
    is RuntimeState.Failed -> 0
}

internal fun runtimeFractionOf(runtime: RuntimeState): Float? = when (runtime) {
    is RuntimeState.Downloading -> runtime.fraction
    is RuntimeState.Installing -> runtime.fraction
    is RuntimeState.Ready -> 1f
    else -> null
}

internal fun runtimeStepLabel(runtime: RuntimeState): String = when (runtime) {
    is RuntimeState.Downloading -> "Downloading"
    is RuntimeState.Installing -> runtime.step.name
    is RuntimeState.Ready -> "Ready"
    is RuntimeState.Failed -> "Failed"
    is RuntimeState.NotInstalled, RuntimeState.Unknown -> "Starting"
}

internal fun runtimeLabelOf(runtime: RuntimeState): String = when (runtime) {
    is RuntimeState.Downloading -> runtime.label
    is RuntimeState.Installing -> runtime.label
    is RuntimeState.Ready -> "Ready: ${runtime.release}"
    is RuntimeState.Failed -> runtime.reason
    is RuntimeState.NotInstalled -> runtime.reason
    RuntimeState.Unknown -> "Checking runtime…"
}

internal fun runtimeDetailOf(runtime: RuntimeState): String? = when (runtime) {
    is RuntimeState.Downloading -> runtime.transferred
    is RuntimeState.Installing -> runtime.counts?.let { "$it files" }
    else -> null
}

internal fun runtimeLogLines(runtime: RuntimeState): List<String> = buildList {
    add("$ icode-runtime install --base ubuntu-24.04-arm64")
    when (runtime) {
        is RuntimeState.Downloading -> {
            add(runtime.label)
            add("Transferred: ${runtime.transferred}")
        }
        is RuntimeState.Installing -> {
            add("✓ archive SHA-256 verified")
            add(runtime.label)
            runtime.counts?.let { add("Progress: $it files") }
        }
        is RuntimeState.Failed -> add("Error: ${runtime.reason}")
        is RuntimeState.Ready -> add("✓ ${runtime.release}")
        is RuntimeState.NotInstalled -> add(runtime.reason)
        RuntimeState.Unknown -> add("Checking runtime state…")
    }
}
