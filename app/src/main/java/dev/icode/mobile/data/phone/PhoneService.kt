package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhonePoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * iCode's accessibility service (docs/voice-and-phone-control.md): what reads and operates the screen for
 * the assistant, and hosts its glow and bubble. It holds no chat and no model: the assistant reaches it
 * through [PhoneControl]. Android runs it while the user has it on in Settings › Accessibility, or
 * Shizuku turned it on for them.
 */
class PhoneService : AccessibilityService() {
    /** When a window of another app last changed: the screen has settled once this is quiet. */
    @Volatile
    internal var lastEvent: Long = 0L
        private set

    /** When another app's top-level window structure last changed (navigation, dialog, tab switch). */
    @Volatile
    internal var lastWindowChange: Long = 0L
        private set

    /** Last non-iCode package reported by a window-state change, used to filter status-bar ticks. */
    @Volatile
    internal var foregroundPackage: String = ""
        private set

    private val eventClock = MutableStateFlow(0L)

    /** Monotonic uptime tick emitted on every meaningful foreground accessibility event. */
    internal val eventTicks: StateFlow<Long> get() = eventClock

    /** The glow and the bubble, while the service runs ([overlayFactory]'s). */
    internal var overlays: PhoneOverlayHost? = null
        private set

    override fun onServiceConnected() {
        val now = SystemClock.uptimeMillis()
        lastEvent = now
        lastWindowChange = now
        eventClock.value = now
        // Enable AccessibilityService.InputMethod on Android 13+ (API 33+) for Unicode/IME typing
        // into web inputs and contenteditable fields without Shizuku or clipboard mutation.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            serviceInfo?.let { info ->
                if (info.flags and AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR == 0) {
                    info.flags = info.flags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
                    serviceInfo = info
                }
            }
        }
        connected.value = this
        // Connected again without an unbind between: the earlier overlays are put away, not left drawing.
        overlays?.detach()
        overlays = overlayFactory?.invoke(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        // iCode's own windows — the bubble, the glow — never count as the screen changing.
        if (pkg == packageName) return
        val type = event?.eventType ?: 0
        val isWindowEvent = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        // Ignore background status-bar ticks (clock, live network K/S meter, battery) while another app is active.
        if (pkg == SYSTEM_UI && !isWindowEvent && foregroundPackage.isNotEmpty() && foregroundPackage != SYSTEM_UI &&
            type != AccessibilityEvent.TYPE_VIEW_CLICKED && type != AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            return
        }
        val now = SystemClock.uptimeMillis()
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg.isNotEmpty()) {
            foregroundPackage = pkg
        }
        lastEvent = now
        if (isWindowEvent) {
            lastWindowChange = now
        }
        eventClock.value = now
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        gone()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    private fun gone() {
        overlays?.detach()
        overlays = null
        connected.compareAndSet(this, null)
    }

    companion object {
        private const val SYSTEM_UI = "com.android.systemui"
        private val connected = MutableStateFlow<PhoneService?>(null)

        /** What draws the overlays: the UI's, registered by the app at its start; data never imports screens. */
        @Volatile
        var overlayFactory: ((PhoneService) -> PhoneOverlayHost)? = null

        /** The service while it is connected; null while phone control is off. */
        internal val current: StateFlow<PhoneService?> get() = connected
    }
}

/** The overlays a [PhoneService] hosts (docs/voice-and-phone-control.md): the glow and the bubble. */
interface PhoneOverlayHost {
    /** Real-time visual cursor and navigation-icon feedback for hands-off phone actions. */
    val stage: PhoneStage get() = PhoneStage.None

    /** The service goes: every overlay with it. */
    fun detach()

    /** Hidden for a screenshot so iCode's own overlays never appear in the captured image; back after. */
    suspend fun hideForCapture()

    suspend fun showAfterCapture()

    /**
     * Temporarily makes touchable iCode overlays pass touches straight through to the app underneath
     * while an injected gesture or touch executes, then restores them unconditionally.
     * When [hit] is non-null and clear of iCode's bubble, overlays skip WindowManager relayouts.
     */
    suspend fun <T> withTouchPassthrough(hit: PhoneBounds? = null, block: suspend () -> T): T = block()

    /**
     * The turn is about to act on the phone: the floating panel gives way to it — or, opened by the user
     * while the turn worked, the act waits until they close it.
     */
    suspend fun clearScreen()

    /** What the user sees once the turn's work on the phone is done, as the assistant chose. */
    fun finish(what: PhoneFinish)
}

/**
 * Narrow visual-feedback seam owned by the UI overlay host and driven by [AndroidPhoneControl]
 * through [PhoneActionStage]: data emits domain [PhoneCue] values and never imports views.
 */
interface PhoneStage {
    /** Glides the cursor to [target] and suspends until arrival (or skips immediately when reduced/hidden). */
    suspend fun approach(target: PhonePoint, bounds: PhoneBounds? = null)

    /** Emits a non-blocking visual cue (tap ripple, hold ring, swipe ribbon, type focus, system key, rest). */
    fun cue(cue: PhoneCue)

    /** Hides the cursor unconditionally before a screenshot on all Android versions (API 30–36 & Shizuku). */
    suspend fun hideForCapture()

    /** Restores cursor visibility after a screenshot completes or cancels. */
    suspend fun showAfterCapture()

    companion object {
        val None: PhoneStage = object : PhoneStage {
            override suspend fun approach(target: PhonePoint, bounds: PhoneBounds?) = Unit
            override fun cue(cue: PhoneCue) = Unit
            override suspend fun hideForCapture() = Unit
            override suspend fun showAfterCapture() = Unit
        }
    }
}
