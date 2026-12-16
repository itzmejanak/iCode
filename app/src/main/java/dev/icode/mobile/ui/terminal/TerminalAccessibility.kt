package dev.icode.mobile.ui.terminal

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.termux.view.TerminalView
import dev.icode.mobile.R

/**
 * Exposes a [TerminalView]'s live visible viewport text to Android Accessibility on demand
 * (Issue #55). Termux's built-in `mAccessibilityEnabled` flag is frozen in the constructor and
 * skipped on attach/replay/scroll-back; querying the emulator buffer inside
 * [View.AccessibilityDelegate.onInitializeAccessibilityNodeInfo] stays accurate with zero
 * per-frame cost and keeps Compose's `AndroidViewHolder` visible in accessibility dumps.
 */
internal fun installTerminalAccessibility(view: TerminalView) {
    view.id = R.id.terminal_view
    view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    view.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = TerminalView::class.java.name
            val terminal = host as? TerminalView ?: return
            val transcript = readVisibleViewport(terminal)
            if (!transcript.isNullOrBlank()) info.contentDescription = transcript
        }
    }
    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(attached: View) {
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
