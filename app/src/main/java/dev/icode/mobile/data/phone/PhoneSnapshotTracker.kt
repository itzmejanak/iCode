package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.PhoneSnapshotEventRules
import dev.icode.mobile.domain.phone.SnapshotEventImpact
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure JVM monotonic tracker for foreground window identity and structural snapshot versions (#83).
 * Cosmetic updates (caret blink, text-only redraws, status-bar ticks, own overlays) never bump versions.
 */
internal class PhoneSnapshotTracker {
    private val snapshotCounter = AtomicLong(1L)
    private val windowCounter = AtomicLong(1L)

    val snapshotVersion: Long get() = snapshotCounter.get()
    val windowVersion: Long get() = windowCounter.get()

    @Volatile
    var foregroundPackage: String = ""
        private set

    @Volatile
    var foregroundActivity: String? = null
        private set

    @Volatile
    var foregroundWindowId: Int = -1
        private set

    @Volatile
    var foregroundWindowTitle: String? = null
        private set

    fun onEvent(
        eventType: Int,
        contentChangeTypes: Int,
        packageName: String,
        className: String?,
        windowId: Int,
        windowTitle: String?,
        ownPackage: String,
        isOwnOverlay: Boolean,
        isOverlayOrImeEvent: Boolean = isOwnOverlay,
        appWindowSignatureChanged: Boolean = true,
        activeSystemWindow: Boolean = true,
    ): SnapshotEventImpact {
        val impact = PhoneSnapshotEventRules.classify(
            eventType = eventType,
            contentChangeTypes = contentChangeTypes,
            packageName = packageName,
            ownPackage = ownPackage,
            isOwnOverlay = isOwnOverlay,
            currentForegroundPkg = foregroundPackage,
            isOverlayOrImeEvent = isOverlayOrImeEvent,
            appWindowSignatureChanged = appWindowSignatureChanged,
            activeSystemWindow = activeSystemWindow,
        )
        when (impact) {
            SnapshotEventImpact.WindowStructural -> {
                windowCounter.incrementAndGet()
                snapshotCounter.incrementAndGet()
                val isPassiveSysUi = packageName == SYSTEM_UI && !activeSystemWindow
                if (eventType == PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED && packageName.isNotEmpty() && !isPassiveSysUi) {
                    val pkgChanged = packageName != foregroundPackage
                    foregroundPackage = packageName
                    val extracted = PhoneSnapshotEventRules.extractActivityClass(className, packageName)
                    if (extracted != null) foregroundActivity = extracted
                    else if (pkgChanged) foregroundActivity = null
                    foregroundWindowId = windowId
                    if (!windowTitle.isNullOrBlank()) foregroundWindowTitle = windowTitle
                    else if (pkgChanged) foregroundWindowTitle = null
                }
            }
            SnapshotEventImpact.ContentStructural -> snapshotCounter.incrementAndGet()
            SnapshotEventImpact.Cosmetic, SnapshotEventImpact.Ignore -> Unit
        }
        return impact
    }

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
    }

    fun reset() {
        foregroundPackage = ""
        foregroundActivity = null
        foregroundWindowId = -1
        foregroundWindowTitle = null
        windowCounter.incrementAndGet()
        snapshotCounter.incrementAndGet()
    }
}
