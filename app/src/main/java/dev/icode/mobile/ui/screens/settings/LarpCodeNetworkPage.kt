package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeToggle
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.IndeterminateProgressTrack
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.SectionLabel
import dev.icode.mobile.designsystem.SegmentedControl
import dev.icode.mobile.designsystem.TwoColumnActions
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeNetworkState
import dev.icode.mobile.domain.LarpCodeWarpProtocol
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * Clean, responsive LarpCode Network sheet (`Direct` | `WARP` only; Tor stays available in the
 * browser UI). Optimistic state transitions keep selections and error cards accurate on every tap.
 */
@Composable
internal fun LarpCodeNetworkPage(
    state: LarpCodeNetworkState,
    modifier: Modifier,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val settings = state.settings
    val egress = state.egressState
    val locked = settings.envLockedKeys
    val friendlyError = state.humanError()
    val isConnecting = egress.isTransitioning || state.busyAction in setOf("connect", "rotate")
    val isTesting = state.busyAction == "test"
    val showError = !isConnecting && (egress.phase == "failed" || friendlyError != null)
    val isDirect = settings.egress == LarpCodeEgressMode.Direct
    val routeLocked = "egress" in locked
    val protoLocked = "warpProtocol" in locked

    LaunchedEffect(Unit) { gateway.dispatch(CodingAgentIntent.LoadLarpCodeNetwork()) }

    IcodeBottomSheet(
        title = "Network",
        subtitle = "Applies to LarpCode only",
        onBack = onBack,
        onClose = onClose,
        modifier = modifier,
    ) {
        IcodeCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
                Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Route", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                        SegmentedControl(
                            values = LarpCodeEgressMode.uiModes.map { it.label },
                            active = if (settings.egress in LarpCodeEgressMode.uiModes) settings.egress.label else "",
                            enabled = !routeLocked,
                        ) { label ->
                            val picked = LarpCodeEgressMode.uiModes.firstOrNull { it.label == label } ?: return@SegmentedControl
                            if (picked != settings.egress || showError) {
                                gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(egress = picked))
                            }
                        }
                    }
                    val routeCaption = when {
                        routeLocked -> "Locked by environment variable"
                        settings.egress == LarpCodeEgressMode.Tor -> "Tor is active (managed in browser). Choose Direct or WARP to switch."
                        else -> settings.egress.description
                    }
                    Text(routeCaption, style = IcodeType.Caption)
                }

                if (settings.egress == LarpCodeEgressMode.Warp) {
                    Divider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Protocol", style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
                            Text(
                                if (protoLocked) "Locked by environment variable" else settings.warpProtocol.description,
                                style = IcodeType.Caption,
                            )
                        }
                        SegmentedControl(
                            values = LarpCodeWarpProtocol.entries.map { it.label },
                            active = settings.warpProtocol.label,
                            enabled = !protoLocked,
                        ) { label ->
                            val picked = LarpCodeWarpProtocol.entries.firstOrNull { it.label == label } ?: return@SegmentedControl
                            if (picked != settings.warpProtocol || showError) {
                                gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(warpProtocol = picked))
                            }
                        }
                    }
                }
            }
        }

        if (state.loading || !isDirect || friendlyError != null) {
            val tone = when {
                isConnecting || state.loading -> IcodeTone.Info
                showError -> IcodeTone.Error
                egress.isReady -> IcodeTone.Success
                else -> IcodeTone.Info
            }
            val icon = when (tone) {
                IcodeTone.Error -> Icons.Outlined.ErrorOutline
                IcodeTone.Success -> Icons.Outlined.CheckCircle
                else -> Icons.Outlined.Info
            }
            val title = if (!state.loaded && state.loading) "Loading network…" else state.summaryLine()
            val detail = when {
                isConnecting -> if (!egress.installingLabel.isNullOrBlank()) "Downloading tunnel helper…" else egress.step ?: "Connecting…"
                showError -> friendlyError
                isTesting -> "Testing route…"
                else -> state.statusMessage ?: egress.lastRotationSummary?.let { "Last rotation: $it" }
            }
            NoticeCard(tone, Modifier.fillMaxWidth(), title = title, icon = icon) {
                if (state.loading || isConnecting || isTesting) IndeterminateProgressTrack(Modifier.fillMaxWidth())
                if (!detail.isNullOrBlank()) Text(detail, style = IcodeType.Caption)
                if (!isDirect && !isConnecting && egress.isReady) {
                    TwoColumnActions(
                        left = {
                            SecondaryButton(
                                "Rotate IP",
                                { gateway.dispatch(CodingAgentIntent.RunLarpCodeEgressAction("rotate")) },
                                Modifier.fillMaxWidth(),
                                enabled = !isTesting,
                                compact = true,
                            )
                        },
                        right = {
                            SecondaryButton(
                                if (isTesting) "Testing…" else "Test",
                                { gateway.dispatch(CodingAgentIntent.RunLarpCodeEgressAction("test")) },
                                Modifier.fillMaxWidth(),
                                enabled = !isTesting,
                                compact = true,
                            )
                        },
                    )
                } else if (!isDirect && showError) {
                    TwoColumnActions(
                        left = {
                            SecondaryButton(
                                "Retry",
                                { gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(egress = settings.egress)) },
                                Modifier.fillMaxWidth(),
                                compact = true,
                            )
                        },
                        right = {
                            if (settings.egress == LarpCodeEgressMode.Warp) {
                                val other = if (settings.warpProtocol == LarpCodeWarpProtocol.Masque) {
                                    LarpCodeWarpProtocol.WireGuard
                                } else LarpCodeWarpProtocol.Masque
                                SecondaryButton(
                                    "Try ${other.label}",
                                    { gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(warpProtocol = other)) },
                                    Modifier.fillMaxWidth(),
                                    enabled = !protoLocked,
                                    compact = true,
                                )
                            } else {
                                SecondaryButton(
                                    "Use Direct",
                                    { gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(egress = LarpCodeEgressMode.Direct)) },
                                    Modifier.fillMaxWidth(),
                                    enabled = !routeLocked,
                                    compact = true,
                                )
                            }
                        },
                    )
                }
            }
        }

        if (!isDirect) {
            SectionLabel("Auto-Rotation")
            IcodeCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    SettingToggleRow(
                        title = "Auto-rotate on limit",
                        subtitle = if ("autoRotate" in locked) "Locked by environment variable" else "Switch IP on rate limit (${settings.autoRotateMaxPerHour}/hr max)",
                        checked = settings.autoRotate,
                        enabled = "autoRotate" !in locked,
                    ) { gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(autoRotate = it)) }
                    Divider()
                    SettingToggleRow(
                        title = "Retry after rotation",
                        subtitle = when {
                            "resumeAfterRotation" in locked -> "Locked by environment variable"
                            !settings.autoRotate -> "Requires auto-rotate"
                            else -> "Automatically resend the paused request"
                        },
                        checked = settings.resumeAfterRotation,
                        enabled = settings.autoRotate && "resumeAfterRotation" !in locked,
                    ) { gateway.dispatch(CodingAgentIntent.UpdateLarpCodeNetwork(resumeAfterRotation = it)) }
                }
            }
            if (state.burnedCount > 0) {
                IcodeTextButton(
                    "Clear burned IPs (${state.burnedCount})",
                    { gateway.dispatch(CodingAgentIntent.RunLarpCodeEgressAction("clear_burned")) },
                    Modifier.fillMaxWidth(),
                    enabled = !isConnecting,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = IcodeType.Caption)
        }
        IcodeToggle(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}
