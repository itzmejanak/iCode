package dev.icode.mobile.ui.terminal

import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.termux.view.TerminalView
import dev.icode.mobile.R

/**
 * Exposes a [TerminalView]'s live visible viewport text to Android Accessibility on demand
 * (Issue #55) and handles `ACTION_PASTE` so automated clipboard/image paste bridges cleanly (#57).
 * [hostView] is the [TerminalInputHost] (or [view] itself in standalone tests).
 */
internal fun installTerminalAccessibility(
    view: TerminalView,
    hostView: View = view,
    onPaste: (() -> Boolean)? = null,
) {
    view.id = R.id.terminal_view
    view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    hostView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    view.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = TerminalView::class.java.name
            if (onPaste != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE)
            val transcript = readVisibleViewport(view)
            if (!transcript.isNullOrBlank()) info.contentDescription = transcript
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (action == AccessibilityNodeInfo.ACTION_PASTE && onPaste?.invoke() == true) return true
            return super.performAccessibilityAction(host, action, args)
        }
    }
    if (hostView !== view && onPaste != null) {
        hostView.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE)
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action == AccessibilityNodeInfo.ACTION_PASTE && onPaste.invoke()) return true
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }
    hostView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(attached: View) {
            attached.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            (attached.parent as? View)?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        override fun onViewDetachedFromWindow(detached: View) = Unit
    })
}

private fun readVisibleViewport(view: TerminalView): String? = runCatching {
    val emulator = view.currentSession?.emulator ?: return null
    if (emulator.mColumns <= 0 || emulator.mRows <= 0) return null
    val top = view.topRow
    emulator.screen.getSelectedText(0, top, emulator.mColumns, top + emulator.mRows)
}.getOrNull()
