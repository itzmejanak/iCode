package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneScreen
import kotlin.math.abs

/**
 * Shared safety, deadline, dialog, and in-page freshness guards for [PhoneActionBatch] (#90).
 */
internal object PhoneBatchGuards {
    const val BATCH_DEADLINE_MS = 12_000L
    private const val DIALOG_SCAN_DEPTH = 16
    private const val MAX_DIALOG_NODES = 120
    private const val EXTRA_CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"
    private const val EXTRA_ROLE_DESCRIPTION = "AccessibilityNodeInfo.roleDescription"

    fun isDeadlineExceeded(startedMs: Long, budgetMs: Long = BATCH_DEADLINE_MS): Boolean =
        SystemClock.uptimeMillis() - startedMs >= budgetMs

    fun surpriseReason(
        service: PhoneService,
        own: String,
        startApp: String,
        startWindowVersion: Long,
        checkWebDialog: Boolean,
        hadDialog: Boolean,
        snapshotChanged: Boolean,
    ): String? {
        val activeRoot = service.rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString().orEmpty()
        if (activePkg.isNotEmpty() && activePkg != own && startApp.isNotEmpty() && activePkg != startApp) {
            return "switched to $activePkg"
        }
        if (service.windowVersion > startWindowVersion) {
            return "unexpected dialog or window change"
        }
        if (checkWebDialog && snapshotChanged && !hadDialog && hasVisibleWebDialog(activeRoot)) {
            return "unexpected modal dialog appeared"
        }
        return null
    }

    fun hasVisibleWebDialog(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false
        val budget = intArrayOf(MAX_DIALOG_NODES)
        return scanDialog(root, depth = 0, remaining = budget)
    }

    /** Rejects recycled or shifted nodes after an in-page structural change inside a batch. */
    fun verifyElementStillValid(node: AccessibilityNodeInfo, element: PhoneElement, screen: PhoneScreen): Boolean {
        if (!node.isVisibleToUser) return false
        val live = Rect().also(node::getBoundsInScreen)
        if (!live.isEmpty && !element.bounds.empty) {
            val tol = PhoneSnapshotObserver.shiftTolerancePx(element.bounds)
            if (abs(live.centerX() - element.bounds.centerX) > tol || abs(live.centerY() - element.bounds.centerY) > tol) {
                return false
            }
        }
        if (element.viewId != null && !node.viewIdResourceName.isNullOrEmpty() && node.viewIdResourceName != element.viewId) {
            return false
        }
        if (element.role == "field") {
            val editableNow = node.isEditable || node.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
            if (!editableNow) return false
        } else if (element.label.isNotEmpty()) {
            val liveText = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim().lowercase()
            val expected = element.label.trim().lowercase()
            if (liveText.isNotEmpty() && !liveText.contains(expected) && !expected.contains(liveText)) return false
        } else if (element.className.isNotEmpty()) {
            val liveCls = node.className?.toString().orEmpty()
            if (liveCls.isNotEmpty() && liveCls != element.className) return false
        }
        return true
    }

    private fun scanDialog(root: AccessibilityNodeInfo?, depth: Int, remaining: IntArray): Boolean {
        if (root == null || depth > DIALOG_SCAN_DEPTH || remaining[0] <= 0) return false
        remaining[0]--
        if (root.isVisibleToUser) {
            val cls = root.className?.toString().orEmpty()
            val role = root.extras?.getCharSequence(EXTRA_CHROME_ROLE)?.toString()?.lowercase()
                ?: root.extras?.getCharSequence(EXTRA_ROLE_DESCRIPTION)?.toString()?.lowercase()
            if (cls.contains("Dialog", ignoreCase = true) || role == "dialog" || role == "alertdialog" || role == "alert dialog") {
                val r = Rect().also(root::getBoundsInScreen)
                if (!r.isEmpty) return true
            }
        }
        for (i in 0 until root.childCount) {
            if (remaining[0] <= 0) return false
            if (scanDialog(root.getChild(i), depth + 1, remaining)) return true
        }
        return false
    }
}
