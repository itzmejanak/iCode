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
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeActionBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PageHeading
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.SystemPermission

private data class PermissionPoint(val icon: ImageVector, val text: String)

private data class PermissionStep(
    val icon: ImageVector,
    val title: String,
    val description: String,
    val points: List<PermissionPoint>,
    val allowLabel: String,
)

private fun stepOf(permission: SystemPermission): PermissionStep = when (permission) {
    SystemPermission.Notifications -> PermissionStep(
        icon = Icons.Outlined.Notifications,
        title = "Terminal notifications",
        description = "Keep downloads and running terminals reachable when you switch apps.",
        points = listOf(
            PermissionPoint(Icons.AutoMirrored.Outlined.ArrowForward, "Tap a notification to jump straight to Downloads or Terminal"),
            PermissionPoint(Icons.Outlined.Tune, "Keep awake or cancel active runs from the shade"),
            PermissionPoint(Icons.Outlined.CheckCircle, "Optional — everything still works without this"),
        ),
        allowLabel = "Allow Notifications",
    )
    SystemPermission.Battery -> PermissionStep(
        icon = Icons.Outlined.BatteryChargingFull,
        title = "Background runs",
        description = "Prevent Android from pausing installs, builds, and servers while idle.",
        points = listOf(
            PermissionPoint(Icons.Outlined.Wifi, "Keeps downloads and network active when locked"),
            PermissionPoint(Icons.Outlined.BatteryChargingFull, "Lets Keep Awake hold CPU for long installs"),
            PermissionPoint(Icons.Outlined.Tune, "Change anytime in Terminal Settings"),
        ),
        allowLabel = "Allow Background Use",
    )
    SystemPermission.Storage -> PermissionStep(
        icon = Icons.Outlined.FolderOpen,
        title = "All Files Access",
        description = "Read and edit files on shared phone storage beside your workspaces.",
        points = listOf(
            PermissionPoint(Icons.Outlined.FolderOpen, "Browse phone storage directly in iCode's explorer"),
            PermissionPoint(Icons.AutoMirrored.Outlined.ArrowForward, "Copy or move folders between phone storage and workspaces"),
            PermissionPoint(Icons.Outlined.Tune, "Workspaces work without this — change anytime in Storage Settings"),
        ),
        allowLabel = "Allow Access",
    )
    SystemPermission.InstallApps -> PermissionStep(
        icon = Icons.Outlined.SystemUpdate,
        title = "Install apps",
        description = "Let Build & Run and in-app updates hand verified APKs to Android's installer.",
        points = listOf(
            PermissionPoint(Icons.Outlined.Security, "Android always shows its own confirmation before installing"),
            PermissionPoint(Icons.Outlined.CheckCircle, "Only installs apps you build or updates you approve"),
            PermissionPoint(Icons.Outlined.Tune, "Change anytime in Android's settings for iCode"),
        ),
        allowLabel = "Allow Installs",
    )
    SystemPermission.Microphone -> PermissionStep(
        icon = Icons.Outlined.Mic,
        title = "Microphone",
        description = "Speak directly to the assistant in chat, Live Voice, or the floating panel.",
        points = listOf(
            PermissionPoint(Icons.Outlined.Mic, "Used only while listening or in an active Live Voice session"),
            PermissionPoint(Icons.Outlined.CheckCircle, "Works across chat, speech tests, and over other apps"),
            PermissionPoint(Icons.Outlined.Tune, "Change anytime in Android's permissions for iCode"),
        ),
        allowLabel = "Allow Microphone",
    )
}

/** In-page explanation and actions where a feature asks for [permission] directly. */
@Composable
internal fun PermissionExplanation(
    permission: SystemPermission,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        PermissionReasons(permission, Modifier.weight(1f))
        PrimaryButton(stepOf(permission).allowLabel, onAllow, Modifier.fillMaxWidth())
        SecondaryButton("Not Now", onNotNow, Modifier.fillMaxWidth().padding(top = IcodeSpacing.Space3))
    }
}

/** Clean icon mark + short heading + 3 scannable hairline rows. */
@Composable
internal fun PermissionReasons(permission: SystemPermission, modifier: Modifier = Modifier) {
    val step = stepOf(permission)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space5)) {
        Box(
            modifier = Modifier
                .size(IcodeSizes.MarkMd)
                .clip(IcodeShapes.Small)
                .background(IcodeColors.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(step.icon, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconLg))
        }
        PageHeading(title = step.title, description = step.description)
        Column(Modifier.fillMaxWidth()) {
            step.points.forEach { point ->
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = IcodeSpacing.Space3),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                ) {
                    Icon(point.icon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                    Text(point.text, modifier = Modifier.weight(1f), style = IcodeType.Body)
                }
            }
            Divider()
        }
    }
}

/** Onboarding setup bar: Not Now and Allow. */
@Composable
internal fun PermissionBar(permission: SystemPermission, onAllow: () -> Unit, onNotNow: () -> Unit) {
    IcodeActionBar(title = null) {
        SecondaryButton("Not Now", onNotNow)
        PrimaryButton(stepOf(permission).allowLabel, onAllow)
    }
}
