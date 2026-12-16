package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhonePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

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

    /** Last non-overlay package reported by a window-state change, used to filter status-bar ticks. */
    @Volatile
    internal var foregroundPackage: String = ""
        private set

    /** Cached window IDs of TYPE_ACCESSIBILITY_OVERLAY windows (iCode bubble/panel/glow/cursor). */
    @Volatile
    private var overlayWindowIds: Set<Int> = emptySet()

    /** Monotonic session counter incremented on every AccessibilityService.InputMethod.onStartInput (#58). */
    @Volatile
    internal var imeSessionId: Long = 0L
        private set

    /** True between onStartInput and onFinishInput on the active AccessibilityService.InputMethod (#58). */
    @Volatile
    internal var imeActive: Boolean = false
        private set

    /** Uptime of the most recent onStartInput so rapid focus bounces settle before committing text (#58). */
    @Volatile
    internal var imeLastStartUptime: Long = 0L
        private set

    /** EditorInfo.inputType of the active AccessibilityService.InputMethod session (#58). */
    @Volatile
    internal var imeInputType: Int = InputType.TYPE_NULL
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var turnSuppressingKeyboard = false
    private var actionKeyboardSuppressors = 0
    private var appliedKeyboardHidden = false

    private val eventClock = MutableStateFlow(0L)

    /** Monotonic uptime tick emitted on every meaningful foreground accessibility event. */
    internal val eventTicks: StateFlow<Long> get() = eventClock

    /** The glow and the bubble, while the service runs ([overlayFactory]'s). */
    internal var overlays: PhoneOverlayHost? = null
        private set

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            imeSessionId += 1L
            imeActive = true
            imeLastStartUptime = SystemClock.uptimeMillis()
            imeInputType = attribute.inputType
        }

        override fun onFinishInput() {
            imeActive = false
            imeInputType = InputType.TYPE_NULL
            super.onFinishInput()
        }
    }

    /** Suppresses or restores the system soft keyboard for the duration of a hands-off phone turn (#60). */
    internal fun setTurnKeyboardSuppressed(suppressed: Boolean) {
        runOnMain {
            if (turnSuppressingKeyboard == suppressed) return@runOnMain
            turnSuppressingKeyboard = suppressed
            syncKeyboardShowMode()
        }
    }

    /** Suppresses the system soft keyboard while [block] focuses or types, restoring unconditionally (#60). */
    internal suspend fun <T> withKeyboardSuppressed(block: suspend () -> T): T {
        withContext(Dispatchers.Main.immediate) {
            actionKeyboardSuppressors += 1
            syncKeyboardShowMode()
        }
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main + NonCancellable) {
                actionKeyboardSuppressors = (actionKeyboardSuppressors - 1).coerceAtLeast(0)
                syncKeyboardShowMode()
            }
        }
    }

    private fun syncKeyboardShowMode() {
        val shouldHide = turnSuppressingKeyboard || actionKeyboardSuppressors > 0
        runCatching {
            val controller = softKeyboardController
            if (shouldHide) {
                if (controller.showMode != SHOW_MODE_HIDDEN) {
                    if (controller.setShowMode(SHOW_MODE_HIDDEN)) appliedKeyboardHidden = true
                } else {
                    appliedKeyboardHidden = true
                }
            } else if (appliedKeyboardHidden) {
                appliedKeyboardHidden = false
                if (controller.showMode == SHOW_MODE_HIDDEN) {
                    controller.setShowMode(SHOW_MODE_AUTO)
                }
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    override fun onServiceConnected() {
        val now = SystemClock.uptimeMillis()
        lastEvent = now
        lastWindowChange = now
        eventClock.value = now
        // Fallback for dynamic config reload if xml-v33 flagInputMethodEditor is absent.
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
        val type = event?.eventType ?: 0
        val isWindowEvent = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        if (isWindowEvent) {
            overlayWindowIds = runCatching {
                windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.mapTo(HashSet()) { it.id }
            }.getOrDefault(overlayWindowIds)
        }
        // Ignore iCode's floating accessibility overlays (bubble/panel/glow/cursor), while keeping
        // iCode's own foreground activity windows reactive (#59).
        val winId = event?.windowId ?: -1
        if (pkg == packageName && (winId == -1 || winId in overlayWindowIds)) return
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
        turnSuppressingKeyboard = false
        actionKeyboardSuppressors = 0
        runOnMain { syncKeyboardShowMode() }
        imeActive = false
        imeInputType = InputType.TYPE_NULL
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
