package dev.icode.mobile.data.phone

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.domain.phone.PhoneProving
import dev.icode.mobile.domain.phone.PhoneReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * The presses Android reports, and whose they were (docs/phone-control-engine.md, 5). They are looked at only
 * during an act of iCode's ([watch]): a press of the user's own is dropped unread. Asking Android for them
 * only then would lose the first, as an app learns late that they are wanted. Texts are never asked for:
 * what iCode typed is read back from its field.
 */
internal class PhoneReports {
    /** A press as it was reported; [source] asks the app for the control, so never on the main thread. */
    class Press(val at: Long, val source: () -> AccessibilityNodeInfo?)

    /** The presses heard during one act on [target]. */
    class Watch(private val target: AccessibilityNodeInfo) {
        val window: Int = target.windowId
        private val waiting = ArrayDeque<Press>()
        private val known = mutableListOf<PhoneReport>()
        private val count = MutableStateFlow(0)

        /** How many were heard. */
        val heard: StateFlow<Int> get() = count

        fun add(press: Press) {
            synchronized(waiting) { waiting += press }
            count.value += 1
        }

        /** Every press so far. Asked for soon after each, as a control may be gone right after it. */
        suspend fun reports(): List<PhoneReport> {
            while (true) {
                val press = synchronized(waiting) { waiting.removeFirstOrNull() } ?: return known.toList()
                known += withContext(Dispatchers.Default) {
                    val source = runCatching(press.source).getOrNull()
                    PhoneReport(press.at, PhoneProving.whose(source, target, AccessibilityNodeInfo::getParent, AccessibilityNodeInfo::isClickable), source?.let(::name).orEmpty())
                }
            }
        }

        private fun name(node: AccessibilityNodeInfo) = (node.text ?: node.contentDescription)?.toString().orEmpty().trim().take(MAX_NAME)
    }

    @Volatile private var watch: Watch? = null

    fun watch(target: AccessibilityNodeInfo): Watch = Watch(target).also { watch = it }

    /** The act is over: what is reported from now on is not its. */
    fun drop() {
        watch = null
    }

    /** True for a press, which is no change of the screen. [press] is only made while one is watched for, in that window. */
    fun heard(type: Int, window: Int, press: () -> Press): Boolean {
        if (type and PRESSES == 0) return false
        watch?.takeIf { it.window == window }?.add(press())
        return true
    }

    private companion object {
        const val PRESSES = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
        const val MAX_NAME = 60
    }
}
