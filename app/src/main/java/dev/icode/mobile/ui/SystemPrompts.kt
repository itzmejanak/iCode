package dev.icode.mobile.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SystemPermission

/**
 * Android's own prompts and pages: what iCode asks to be allowed, and Android's settings pages.
 *
 * Shared by in-app [IcodeApp] and floating [dev.icode.mobile.ui.phone.PhonePermissionActivity] so
 * every surface asks Android identically and returns directly to what the user was doing (#73).
 */
class SystemPrompts internal constructor(
    private val context: Context,
    private val answered: (SystemPermission) -> Unit,
    private val storagePage: ActivityResultLauncher<Intent>,
    private val notificationDialog: ActivityResultLauncher<String>,
    private val notificationPage: ActivityResultLauncher<Intent>,
    private val batteryDialog: ActivityResultLauncher<Intent>,
    private val installPage: ActivityResultLauncher<Intent>,
    private val microphoneDialog: ActivityResultLauncher<String>,
    private val microphonePage: ActivityResultLauncher<Intent>,
    private val settingsPage: ActivityResultLauncher<Intent>,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private var pendingMicFallback = false
    private var pendingSettings: SystemPermission? = null

    /** Shows Android's prompt for [permission]. */
    // The battery prompt is the owner's decision; Google Play limits it to
    // listed use cases (docs/runtime-and-terminal.md).
    @SuppressLint("BatteryLife")
    fun request(permission: SystemPermission) {
        when (permission) {
            // All Files Access has no dialog: Android's page for this app, else its list of apps.
            SystemPermission.Storage ->
                if (Environment.isExternalStorageManager()) answered(permission)
                else launch(
                    storagePage, permission,
                    appPage(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION),
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                )
            // Android 13 introduced the dialog; before it notifications are
            // on unless the user switched them off on the settings page.
            SystemPermission.Notifications ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationDialog.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    launch(notificationPage, permission, notificationSettings())
                }
            SystemPermission.Battery -> launch(
                batteryDialog, permission,
                appPage(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            )
            // Install unknown apps has no dialog either: Android's page for this app.
            SystemPermission.InstallApps ->
                if (context.packageManager.canRequestPackageInstalls()) answered(permission)
                else launch(installPage, permission, appPage(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
            // Runtime dialog first; if Android permanently suppressed it ("Don't ask again"), falls
            // back to App info › Permissions so tapping Allow never dead-ends (#73).
            SystemPermission.Microphone -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    answered(permission)
                } else {
                    val activity = context.findActivity()
                    val wasAsked = prefs.getBoolean(ASKED_MICROPHONE, false)
                    val couldAskBefore = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
                    prefs.edit { putBoolean(ASKED_MICROPHONE, true) }
                    pendingMicFallback = wasAsked && !couldAskBefore
                    microphoneDialog.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    /** Handles Android's runtime result for [SystemPermission.Microphone], opening App info if suppressed. */
    internal fun onMicrophoneDialogResult(granted: Boolean) {
        val fallback = pendingMicFallback
        pendingMicFallback = false
        val canAskAfter = context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
        if (!granted && fallback && !canAskAfter) {
            launch(microphonePage, SystemPermission.Microphone, appPage(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
        } else {
            answered(SystemPermission.Microphone)
        }
    }

    /** Completes [openSettingsForResult] when Android's settings page closes. */
    internal fun onSettingsPageResult() {
        val permission = pendingSettings ?: return
        pendingSettings = null
        answered(permission)
    }

    /** Opens Android's settings page for [permission]; the change is read on return. */
    fun openSettings(permission: SystemPermission) {
        startFirst(settingsIntent(permission), appPage(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
    }

    /** Opens Android's settings page for [permission] and reports [answered] when the page closes. */
    fun openSettingsForResult(permission: SystemPermission) {
        pendingSettings = permission
        launch(settingsPage, permission, settingsIntent(permission), appPage(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
    }

    private fun settingsIntent(permission: SystemPermission): Intent = when (permission) {
        SystemPermission.Storage -> appPage(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        SystemPermission.Notifications -> notificationSettings()
        SystemPermission.Battery -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        SystemPermission.InstallApps -> appPage(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
        SystemPermission.Microphone -> appPage(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    }

    /** Starts the first of [pages] this phone has; false when it has none. */
    private fun startFirst(vararg pages: Intent): Boolean = pages.any { page ->
        try {
            context.startActivity(page)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /** Tries each page in turn; with none available the prompt counts as answered, so nothing waits on it. */
    private fun launch(launcher: ActivityResultLauncher<Intent>, permission: SystemPermission, vararg pages: Intent) {
        for (page in pages) {
            try {
                launcher.launch(page)
                return
            } catch (_: ActivityNotFoundException) {
                // A phone without this page; try the next.
            } catch (_: SecurityException) {
                // A ROM that blocks this settings page; try the next.
            }
        }
        if (pendingSettings == permission) pendingSettings = null
        answered(permission)
    }

    private fun appPage(action: String) = Intent(action, Uri.fromParts("package", context.packageName, null))

    private fun notificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    private companion object {
        const val PREFERENCES = "system_prompts"
        const val ASKED_MICROPHONE = "asked.microphone"
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun rememberSystemPrompts(gateway: ICodeGateway): SystemPrompts {
    val context = LocalContext.current
    fun answered(permission: SystemPermission) = gateway.dispatch(ICodeIntent.SystemPermissionAnswered(permission))
    val promptsRef = remember { arrayOfNulls<SystemPrompts>(1) }
    val storagePage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answered(SystemPermission.Storage)
    }
    val notificationDialog = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        answered(SystemPermission.Notifications)
    }
    val notificationPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answered(SystemPermission.Notifications)
    }
    val batteryDialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answered(SystemPermission.Battery)
    }
    val installPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answered(SystemPermission.InstallApps)
    }
    val microphoneDialog = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        promptsRef[0]?.onMicrophoneDialogResult(granted) ?: answered(SystemPermission.Microphone)
    }
    val microphonePage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answered(SystemPermission.Microphone)
    }
    val settingsPage = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        promptsRef[0]?.onSettingsPageResult()
    }
    val prompts = remember(
        context, gateway, storagePage, notificationDialog, notificationPage, batteryDialog,
        installPage, microphoneDialog, microphonePage, settingsPage,
    ) {
        SystemPrompts(
            context, ::answered, storagePage, notificationDialog, notificationPage, batteryDialog,
            installPage, microphoneDialog, microphonePage, settingsPage,
        )
    }
    promptsRef[0] = prompts
    return prompts
}
