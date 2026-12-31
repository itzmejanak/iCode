package dev.icode.mobile.data.phone.shizuku

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Turns on a service in Android's `enabled_accessibility_services` setting.
 *
 * Android clears a service's temporary crashed state only when it leaves that list
 * (`AccessibilityUserState.removeDisabledServicesFromTemporaryStatesLocked`). Writing a list that
 * already contains the service changes nothing, so a crashed service is removed, given time for
 * Android's settings observer to run, and added back.
 */
internal class AccessibilityServiceSettings(
    private val run: suspend (String) -> ShizukuShell.Result?,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun turnOn(component: String): Boolean {
        val enabled = run("settings get secure $ENABLED")?.takeIf { it.ok }?.text?.trim() ?: return false
        val current = enabled.split(':').filter { it.isNotBlank() && it != "null" }
        val target = canonical(component) ?: component
        val isTarget: (String) -> Boolean = { entry ->
            val canonicalEntry = canonical(entry)
            canonicalEntry != null && canonicalEntry.equals(target, ignoreCase = true)
        }
        val others = current.filterNot(isTarget)
        val complete = (others + component).joinToString(":")
        if (current.any(isTarget)) {
            if (!write(others.joinToString(":"))) return false
            try {
                pause(CRASHED_REMOVE_SETTLE_MILLIS)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { write(complete, enable = true) }
                throw cancelled
            }
        }
        return write(complete, enable = true)
    }

    private suspend fun write(list: String, enable: Boolean = false): Boolean {
        val quoted = list.replace("'", "'\\''")
        val enabled = if (enable) " && settings put secure $ACCESSIBILITY_ENABLED 1" else ""
        return run("settings put secure $ENABLED '$quoted'$enabled")?.ok == true
    }

    /** Expands Android's short component form (`pkg/.Service`) for comparison with its full form. */
    private fun canonical(component: String): String? {
        val slash = component.indexOf('/')
        if (slash <= 0 || slash == component.lastIndex) return null
        val pkg = component.substring(0, slash)
        val cls = component.substring(slash + 1)
        val fullClass = if (cls.startsWith('.')) pkg + cls else cls
        return "$pkg/$fullClass"
    }

    private companion object {
        const val ENABLED = "enabled_accessibility_services"
        const val ACCESSIBILITY_ENABLED = "accessibility_enabled"

        /** Android handles the removal on its main thread before it can handle the add. */
        const val CRASHED_REMOVE_SETTLE_MILLIS = 2_000L
    }
}
