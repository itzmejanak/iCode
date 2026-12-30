package dev.icode.mobile.data.phone

import android.app.KeyguardManager
import android.content.Context
import android.view.accessibility.AccessibilityWindowInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ForegroundSnapshot
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneSnapshotEventRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.domain.phone.ShizukuState

/**
 * Which app is in front, as told by [PhoneService] and optional
 * Shizuku `dumpsys` activity inspection (#83).
 */
internal class PhoneSnapshotObserver(
    private val context: Context,
    private val launcher: PhoneLauncher,
    private val shizuku: ShizukuShell,
) {
    /** [named]: its activity too, from Shizuku when Android did not tell it; starting Shizuku's helper takes some 2 s. */
    suspend fun foreground(named: Boolean = true): ForegroundSnapshot {
        val locked = runCatching { context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true }.getOrDefault(false)
        val svc = PhoneService.current.value
        if (svc != null) {
            val activeWin = runCatching {
                svc.windows.firstOrNull { (it.isActive || it.isFocused) && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            }.getOrNull()
            val activeRoot = runCatching {
                svc.rootInActiveWindow?.takeUnless { it.window?.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            }.getOrNull()
            val activePkg = activeRoot?.packageName?.toString()?.takeIf { it.isNotBlank() }
                ?: activeWin?.root?.packageName?.toString()?.takeIf { it.isNotBlank() }
                ?: svc.foregroundPackage
            var activity = if (svc.foregroundPackage == activePkg) svc.foregroundActivity else null
            var source = "accessibility"
            if (named && activity == null && shizuku.state() == ShizukuState.Ready) {
                val parsed = queryShizukuActivity()
                if (parsed != null && (activePkg.isEmpty() || parsed.first == activePkg)) {
                    activity = parsed.second
                    source = "accessibility+shizuku"
                }
            }
            val title = activeWin?.title?.toString()?.takeIf { it.isNotBlank() } ?: svc.tracker.foregroundWindowTitle
            val winId = activeWin?.id ?: activeRoot?.windowId ?: svc.tracker.foregroundWindowId
            val focused = activeWin?.isFocused == true || activeWin?.isActive == true
            return ForegroundSnapshot(
                packageName = activePkg,
                appLabel = if (activePkg.isNotEmpty()) launcher.label(activePkg) else "",
                activity = activity,
                windowTitle = title,
                windowId = winId,
                focused = focused,
                screenLocked = locked,
                source = source,
            )
        }
        if (shizuku.state() == ShizukuState.Ready) {
            val parsed = queryShizukuActivity()
            if (parsed != null) {
                return ForegroundSnapshot(
                    packageName = parsed.first,
                    appLabel = launcher.label(parsed.first),
                    activity = parsed.second,
                    focused = true,
                    screenLocked = locked,
                    source = "shizuku",
                )
            }
        }
        throw PhoneControlException(
            PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNAVAILABLE,
                message = "Phone control service is off and Shizuku is not ready",
                layer = ControlLayer.Internal,
                recovery = "Enable Phone Control in Settings › Assistant › Phone Control",
            ),
        )
    }

    private suspend fun queryShizukuActivity(): Pair<String, String>? {
        val result = shizuku.run("dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity'") ?: return null
        return if (result.ok) PhoneSnapshotEventRules.parseResumedActivity(result.text) else null
    }
}
