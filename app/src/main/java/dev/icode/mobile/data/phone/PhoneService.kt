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
import dev.icode.mobile.domain.phone.SnapshotEventImpact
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
    internal var lastEvent: Long = 0L
        private set
    internal var lastWindowChange: Long = 0L
        private set
    internal val tracker = PhoneSnapshotTracker()
    internal val foregroundPackage: String get() = tracker.foregroundPackage
    internal val foregroundActivity: String? get() = tracker.foregroundActivity
    internal val snapshotVersion: Long get() = tracker.snapshotVersion
    internal val windowVersion: Long get() = tracker.windowVersion
    @Volatile private var overlayWindowIds: Set<Int> = emptySet()
    @Volatile private var imeWindowIds: Set<Int> = emptySet()
    @Volatile private var topAppPackage: String = ""
    @Volatile private var activeSystemWindow: Boolean = false
    @Volatile private var lastAppWindowSignature: String = ""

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
        tracker.reset()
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

    /** Hears every event as it comes, before it is sorted; null while nobody asks. */
    @Volatile internal var onHeard: ((AccessibilityEvent) -> Unit)? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.let { onHeard?.invoke(it) }
        val pkg = event?.packageName?.toString().orEmpty()
        val type = event?.eventType ?: 0
        var sigChanged = true
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val all = runCatching { windows.orEmpty() }.getOrDefault(emptyList())
            overlayWindowIds = all.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.mapTo(HashSet()) { it.id }
            imeWindowIds = all.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.mapTo(HashSet()) { it.id }
            activeSystemWindow = all.any { it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused) }
            topAppPackage = all.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused) }?.root?.packageName?.toString().orEmpty()
            val sig = all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || (it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused)) }
                .joinToString("|") { "${it.id}:${it.type}:${it.root?.packageName?.toString().orEmpty()}:${it.isActive || it.isFocused}" }
            sigChanged = sig != lastAppWindowSignature
            if (sigChanged) lastAppWindowSignature = sig
        }
        val winId = event?.windowId ?: -1
        val isOwnOverlay = winId in overlayWindowIds || (pkg == packageName && topAppPackage.isNotEmpty() && topAppPackage != packageName)
        val isOverlayOrIme = isOwnOverlay || (winId != -1 && winId in imeWindowIds) || (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && winId == -1 && pkg.isEmpty())
        val impact = tracker.onEvent(
            eventType = type, contentChangeTypes = event?.contentChangeTypes ?: 0, packageName = pkg,
            className = event?.className?.toString(), windowId = winId, windowTitle = event?.text?.firstOrNull()?.toString(),
            ownPackage = packageName, isOwnOverlay = isOwnOverlay, isOverlayOrImeEvent = isOverlayOrIme,
            appWindowSignatureChanged = sigChanged, activeSystemWindow = activeSystemWindow,
        )
        if (impact == SnapshotEventImpact.Ignore) return
        val now = SystemClock.uptimeMillis()
        lastEvent = now
        if (impact == SnapshotEventImpact.WindowStructural) lastWindowChange = now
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

    /** Tears down overlay windows immediately on user TurnOff before async `onUnbind()` arrives (#89). */
    internal fun detachOverlaysNow() = runOnMain { overlays?.detach(); overlays = null }

    private fun gone() {
        turnSuppressingKeyboard = false
        actionKeyboardSuppressors = 0
        runOnMain { syncKeyboardShowMode() }
        imeActive = false
        imeInputType = InputType.TYPE_NULL
        tracker.reset()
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
