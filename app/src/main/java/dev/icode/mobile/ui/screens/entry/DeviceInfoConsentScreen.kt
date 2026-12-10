package dev.icode.mobile.ui.screens.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeActionBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSetupPage
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.WebIntent
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway

private data class PrivacyRow(val label: String, val detail: String, val safe: Boolean = false)

private val privacyRows = listOf(
    PrivacyRow("SHARED", "App & Android version, phone model, language, runtime status."),
    PrivacyRow("NEVER SHARED", "Workspaces, files, Git remotes, keys, terminal, or AI chats.", safe = true),
    PrivacyRow("YOUR CONTROL", "Random install ID. Turn off anytime in Settings to delete sent data."),
)

/**
 * Onboarding's final step: honest 3-row privacy summary for optional anonymous device info.
 */
@Composable
fun DeviceInfoConsentScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    fun answer(shared: Boolean) {
        gateway.dispatch(WebIntent.SetDeviceInfoConsent(shared))
        actions.replace(Route.LauncherHome)
    }
    IcodeSetupPage(
        stage = "Device info · Optional",
        stepIndex = 3,
        bar = {
            IcodeActionBar(title = null) {
                SecondaryButton("Not Now", { answer(false) })
                PrimaryButton("Share Device Info", { answer(true) })
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(IcodeSpacing.Gutter),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space5),
        ) {
            Box(
                modifier = Modifier
                    .size(IcodeSizes.MarkMd)
                    .clip(IcodeShapes.Small)
                    .background(IcodeColors.SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Shield, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconLg))
            }
            PageHeading(
                title = "Anonymous device info",
                description = "Helps prioritize Android versions and devices. Optional — iCode works the same either way.",
            )
            Column(Modifier.fillMaxWidth()) {
                privacyRows.forEach { row ->
                    Divider()
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                    ) {
                        Text(
                            row.label,
                            style = IcodeType.MonoSmall.copy(color = if (row.safe) IcodeColors.Green else IcodeColors.TextSecondary),
                        )
                        Text(row.detail, style = IcodeType.Body)
                    }
                }
                Divider()
            }
        }
    }
}
