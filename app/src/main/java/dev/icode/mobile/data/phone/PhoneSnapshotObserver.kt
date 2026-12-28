package dev.icode.mobile.data.phone

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ForegroundSnapshot
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneSnapshotEventRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.domain.phone.ShizukuState
import kotlin.math.abs

/**
 * Authoritative foreground and snapshot-freshness observer backed by [PhoneService] and optional
 * Shizuku `dumpsys` activity inspection (#83).
 */
internal class PhoneSnapshotObserver(
    private val context: Context,
    private val launcher: PhoneLauncher,
    private val shizuku: ShizukuShell,
    private val ownPackage: String,
) {
    suspend fun foreground(): ForegroundSnapshot {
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
            if (activity == null && shizuku.state() == ShizukuState.Ready) {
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
                snapshotVersion = svc.snapshotVersion,
                windowVersion = svc.windowVersion,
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
                    snapshotVersion = 0L,
                    windowVersion = 0L,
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

    /** Instant pre-action freshness guard raising [PhoneErrorCode.SCREEN_CHANGED] before touching the screen. */
    fun verifyFreshness(
        service: PhoneService,
        read: PhoneTree.Read?,
        expectedVersion: Long?,
        targetElement: PhoneElement? = null,
        targetNode: AccessibilityNodeInfo? = null,
    ) {
        if (expectedVersion != null && expectedVersion > service.snapshotVersion) {
            throw screenChanged(expectedVersion, service.snapshotVersion, service.foregroundPackage)
        }
        if (read != null && read.screen.windowVersion > 0L && service.windowVersion != read.screen.windowVersion) {
            throw screenChanged(read.screen.snapshotVersion, service.snapshotVersion, service.foregroundPackage)
        }
        if (read != null) {
            val activePkg = runCatching {
                service.rootInActiveWindow?.takeUnless { it.window?.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }?.packageName?.toString()
            }.getOrNull()
            if (!activePkg.isNullOrEmpty() && read.screen.app.isNotEmpty() && activePkg != read.screen.app && activePkg != ownPackage) {
                throw screenChanged(read.screen.snapshotVersion, service.snapshotVersion, activePkg)
            }
            if (expectedVersion != null && read.screen.snapshotVersion > 0L && expectedVersion < read.screen.snapshotVersion) {
                throw screenChanged(expectedVersion, service.snapshotVersion, activePkg ?: service.foregroundPackage)
            }
        }
        val contentAdvanced = (read != null && read.screen.snapshotVersion > 0L && service.snapshotVersion > read.screen.snapshotVersion) ||
            (expectedVersion != null && service.snapshotVersion > expectedVersion)
        if (contentAdvanced && targetElement != null) {
            if (targetNode == null || !targetNode.refresh() || !targetNode.isVisibleToUser) {
                throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
            }
            val live = Rect().also(targetNode::getBoundsInScreen)
            if (!live.isEmpty && !targetElement.bounds.empty) {
                val tolerance = shiftTolerancePx(targetElement.bounds)
                val dx = abs(live.centerX() - targetElement.bounds.centerX)
                val dy = abs(live.centerY() - targetElement.bounds.centerY)
                if (dx > tolerance || dy > tolerance) {
                    throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
                }
            }
            val liveViewId = targetNode.viewIdResourceName
            if (targetElement.viewId != null && !liveViewId.isNullOrEmpty() && liveViewId != targetElement.viewId) {
                throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
            }
            if (targetElement.role == "field") {
                val editableNow = targetNode.isEditable || targetNode.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
                if (!editableNow) {
                    throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
                }
                val liveHint = (targetNode.hintText?.toString() ?: targetNode.contentDescription?.toString()).orEmpty().trim().lowercase()
                val expectedHint = targetElement.label.trim().lowercase()
                if (expectedHint.isNotEmpty() && liveHint.isNotEmpty() && !liveHint.contains(expectedHint) && !expectedHint.contains(liveHint)) {
                    throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
                }
            } else if (targetElement.label.isNotEmpty()) {
                val liveText = (targetNode.text?.toString() ?: targetNode.contentDescription?.toString()).orEmpty().trim().lowercase()
                val expectedLabel = targetElement.label.trim().lowercase()
                if (liveText.isNotEmpty() && !liveText.contains(expectedLabel) && !expectedLabel.contains(liveText)) {
                    throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
                }
            } else if (targetElement.className.isNotEmpty()) {
                val liveClass = targetNode.className?.toString().orEmpty()
                if (liveClass.isNotEmpty() && liveClass != targetElement.className) {
                    throw screenChanged(expectedVersion ?: read?.screen?.snapshotVersion ?: 0L, service.snapshotVersion, service.foregroundPackage)
                }
            }
        }
    }

    private suspend fun queryShizukuActivity(): Pair<String, String>? {
        val result = shizuku.run("dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity'") ?: return null
        return if (result.ok) PhoneSnapshotEventRules.parseResumedActivity(result.text) else null
    }

    private fun screenChanged(expected: Long, actual: Long, fg: String) = PhoneControlException(
        PhoneStepOutcome.Error(
            code = PhoneErrorCode.SCREEN_CHANGED,
            message = "Screen changed before acting (foreground: ${fg.ifEmpty { "unknown" }})",
            layer = ControlLayer.Ui,
            recovery = "Call phone_screen to observe the updated screen and retry",
            expectedVersion = expected,
            actualVersion = actual,
        ),
    )

    companion object {
        private const val MAX_SHIFT_TOLERANCE_PX = 48
        private const val MIN_SHIFT_TOLERANCE_PX = 16

        /** Adaptive element-proportional shift tolerance so tiny icons cannot jump onto neighbors. */
        fun shiftTolerancePx(bounds: dev.icode.mobile.domain.phone.PhoneBounds): Int {
            val smallest = minOf(bounds.width, bounds.height)
            return if (smallest <= 0) MIN_SHIFT_TOLERANCE_PX
            else (smallest / 2).coerceIn(MIN_SHIFT_TOLERANCE_PX, MAX_SHIFT_TOLERANCE_PX)
        }
    }
}
