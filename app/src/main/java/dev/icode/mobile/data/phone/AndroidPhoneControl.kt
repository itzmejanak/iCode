package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The phone through iCode's accessibility service (docs/voice-and-phone-control.md). */
internal class AndroidPhoneControl(
    private val launcher: PhoneLauncher,
    private val shizuku: ShizukuShell,
    private val own: String,
    private val stage: PhoneActionStage = PhoneActionStage(),
    batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
    override val audit: PhoneAuditLog? = null,
    private val observer: PhoneSnapshotObserver? = null,
    private val catalog: PhonePackageCatalog? = null,
    private val intentLauncher: PhoneIntentLauncher? = null,
    private val clipboard: PhoneClipboard? = null,
    override val devices: PhoneDeviceServices? = null,
    private val foregroundCheck: () -> Boolean = { true },
    private val lockedCheck: () -> Boolean = { false },
    private val onLastAppChanged: (String?) -> Unit = {},
) : PhoneControl {
    private val gestures = PhoneGestures(shizuku, own)
    private val nodeActions = PhoneNodeActions(gestures)
    private val input = PhoneInput(gestures, shizuku)
    private val targets = PhoneTargets(own)
    private val acts = PhoneElementActs(targets, gestures, nodeActions, input, stage)
    private val batch = PhoneActionBatch(own, targets, acts, input, ::look, batchCapacity, audit)
    private val lock = Mutex()
    @Volatile private var lastRead: PhoneTree.Read? = null
    @Volatile private var seen: PhoneTree.Read? = null
    @Volatile private var turnApp: String? = null
    @Volatile private var lastSettledAt: Long = 0L
    private var reads = 0

    override val on: Boolean get() = PhoneService.current.value != null
    override val shizukuReady: Boolean get() = shizuku.state() == dev.icode.mobile.domain.phone.ShizukuState.Ready
    override val ownPackage: String get() = own
    override val isICodeForeground: Boolean get() = foregroundCheck()
    override val isScreenLocked: Boolean get() = lockedCheck()
    override val latest: PhoneScreen? get() = lastRead?.screen
    override val lastApp: String? get() = turnApp
    override fun resetTurnApp() { if (turnApp != null) { turnApp = null; onLastAppChanged(null) } }
    override fun openPackage(packageName: String): Boolean = launcher.openPackage(packageName)
    private fun recordApp(pkg: String?) {
        val clean = pkg?.takeIf { it.isNotBlank() && it != own && it != SYSTEM_UI && !launcher.isHomePackage(it) } ?: return
        if (turnApp != clean) { turnApp = clean; onLastAppChanged(clean) }
    }
    override fun label(packageName: String): String = launcher.label(packageName)
    override fun appNamed(name: String): Pair<String, String>? =
        (PhonePlaces.app(name, launcher.apps()) as? PhonePlaces.Found.One)?.value?.let { it.label to it.packageName }
    private fun service(): PhoneService = PhoneService.current.value ?: throw PhoneException(OFF)

    /** Before every act: what the last one showed is not this one's. */
    private fun acting(): PhoneService = service().also { proof = null; seen = null }

    @Volatile override var proof: PhoneProof? = null
        private set

    private suspend fun look(): PhoneTree.Read = withContext(Dispatchers.Default) { PhoneTree.read(service(), ++reads, own) }

    /** The screen the last act was proven on, as long as nothing has happened since. */
    private fun fresh(service: PhoneService): PhoneTree.Read? = seen?.takeIf { service.lastEvent < it.at && SystemClock.uptimeMillis() - it.at <= FRESH_SETTLE_MILLIS }

    /** Waits for [done], and keeps what it showed. */
    private suspend fun proven(done: PhoneElementActs.Done): String =
        acts.prove(done, between = false, ::look).let { lastSettledAt = it.at; seen = it.seen; proof = it.proof; it.said }

    override suspend fun screen(settle: Boolean): PhoneScreen = lock.withLock { screenLocked(settle) }

    private suspend fun screenLocked(settle: Boolean): PhoneScreen {
        val svc = service()
        if (!settle) fresh(svc)?.let { read -> lastRead = read; recordApp(read.screen.app); return read.screen }
        val now = SystemClock.uptimeMillis()
        val recentlySettled = lastSettledAt > 0L && now - lastSettledAt <= FRESH_SETTLE_MILLIS && svc.lastEvent <= lastSettledAt
        if (settle && !recentlySettled) PhoneSettler.settle(since = 0L, profile = PhoneSettler.Profile.Quick)
        val read = PhoneSettler.waitWhileLoading(
            readScreen = ::look,
            isStillLoading = { PhoneTree.hasVisibleLoadingIndicator(service()) },
        )
        lastRead = read; recordApp(read.screen.app); return read.screen
    }

    override suspend fun peekScreen(): PhoneScreen? = lock.withLock {
        val svc = PhoneService.current.value ?: return@withLock null
        val read = runCatching { withContext(Dispatchers.Default) { PhoneTree.read(svc, ++reads, own) } }.getOrNull() ?: return@withLock null
        if (read.screen.app.isEmpty() || read.screen.elements.isEmpty()) return@withLock null
        lastRead = read
        recordApp(read.screen.app)
        read.screen
    }

    override suspend fun foreground(): ForegroundSnapshot = observer?.foreground() ?: super.foreground()
    override suspend fun packages(query: PackageCatalogQuery): PackageCatalogResult = catalog?.query(query) ?: super.packages(query)
    override suspend fun launch(request: LaunchRequest): LaunchResult = (intentLauncher?.launch(request) ?: super.launch(request)).also { recordApp(it.launchedPackage) }
    override suspend fun clipboard(request: ClipboardRequest): ClipboardResult = clipboard?.execute(request) ?: super.clipboard(request)
    override suspend fun recheckScreen(): PhoneScreen = lock.withLock { service().let { if (fresh(it) == null) PhoneSettler.waitForLateAnimation(it) }; screenLocked(settle = false) }
    override suspend fun waitFor(seconds: Int): String { service(); val c = seconds.coerceIn(1, MAX_WAIT_SECONDS); delay(c * 1_000L); return "Waited ${c}s" }

    override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?, expectedVersion: Long?): PhoneBatchReport = lock.withLock {
        val (svc, read) = readFor(expectedVersion, onElement = true)
        val (report, settledAt) = svc.withKeyboardSuppressed { batch.fillFields(svc, read, fields, tapAfter) }
        lastSettledAt = settledAt; report
    }

    override suspend fun runSteps(steps: List<PhoneStep>, expectedVersion: Long?): PhoneBatchReport = lock.withLock {
        val first = steps.firstOrNull()
        val (svc, read) = readFor(expectedVersion, onElement = first is PhoneStep.Tap || first is PhoneStep.Type || (first is PhoneStep.Scroll && first.element != null))
        val (report, settledAt) = svc.withKeyboardSuppressed { batch.runSequence(svc, read, steps, onGlobalKey = { keyLocked(it, null) }) }
        lastSettledAt = settledAt; report
    }

    override suspend fun act(number: Int, act: PhoneAct, expectedVersion: Long?): String = lock.withLock {
        val (svc, read) = readFor(expectedVersion, onElement = true)
        proven(acts.act(svc, read, number, act, again = false))
    }

    private fun readFor(expectedVersion: Long?, onElement: Boolean): Pair<PhoneService, PhoneTree.Read> {
        val svc = acting()
        val read = lastRead ?: throw PhoneException("Read the screen first, with phone_screen")
        observer?.verifyFreshness(svc, read, expectedVersion, onElement)
        return svc to read
    }

    override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean, expectedVersion: Long?): String = lock.withLock {
        val service = acting(); observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), bounds = null, holdMillis = if (hold) PhoneGestures.HOLD_MILLIS else 0L)
        val started = SystemClock.uptimeMillis()
        if (!gestures.tap(service, x, y, hold = hold, doubleTap = doubleTap)) throw PhoneException(PhoneElementActs.REFUSED)
        lastSettledAt = PhoneSettler.settle(started, if (lastRead?.screen?.web == true) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action)
        when { doubleTap -> "Double-tapped ($x, $y)"; hold -> "Held ($x, $y)"; else -> "Tapped ($x, $y)" }
    }

    override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean, expectedVersion: Long?): String = lock.withLock {
        service().withKeyboardSuppressed {
            val service = acting(); val read = lastRead; observer?.verifyFreshness(service, read, expectedVersion)
            PhoneRefusals.refusalForScreen(read?.screen, own)?.let { throw PhoneException(it) }
            val started = SystemClock.uptimeMillis()
            val terminalElement = if (read != null && service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == null) read.screen.elements.firstOrNull { it.terminal } else null
            val terminalNode = if (read != null && terminalElement != null) read.nodes[terminalElement.path]?.takeIf { it.refresh() } else null
            val act = PhoneAct.Type(text, replace, submit)
            val done = if (terminalElement != null && terminalNode != null) input.typeInto(service, terminalNode, act, inWeb = false, at = null, isTerminal = true, targetPackage = terminalElement.app).said
            else input.typeFocused(service, act, targetPackage = read?.screen?.app)
            lastSettledAt = PhoneSettler.settle(started, when { submit && read?.screen?.web == true -> PhoneSettler.Profile.Navigation; !submit -> PhoneSettler.Profile.Quick; else -> PhoneSettler.Profile.Action })
            done
        }
    }

    override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int, expectedVersion: Long?): String = lock.withLock {
        val service = acting(); observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        proven(acts.scrollScreen(service, lastRead, direction, distance, count))
    }

    override suspend fun scrollWithCapture(element: Int?, direction: PhoneDirection, distance: PhoneScrollDistance, count: Int, expectedVersion: Long?): String = lock.withLock {
        val svc = acting(); val read = lastRead; observer?.verifyFreshness(svc, read, expectedVersion)
        PhoneRefusals.refusalForScreen(read?.screen, own)?.let { throw PhoneException(it) }
        if (element != null && read != null) PhoneScrollCapture.scrollElementAndCapture(svc, own, read, element, nodeActions, stage, direction, distance, count, { ++reads }, { lastRead = it; recordApp(it.screen.app) }, { lastSettledAt = it })
        else PhoneScrollCapture.swipeAndCapture(svc, own, gestures, nodeActions, stage, direction, distance, count, read, { ++reads }, { lastRead = it; recordApp(it.screen.app) }, { lastSettledAt = it }, PhoneElementActs.REFUSED)
    }

    override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long, expectedVersion: Long?): String = lock.withLock {
        val service = acting(); observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalAt(lastRead?.screen, x1, y1, own)?.let { throw PhoneException(it) }
        PhoneRefusals.refusalAt(lastRead?.screen, x2, y2, own)?.let { throw PhoneException(it) }
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), durationMillis)
        val started = SystemClock.uptimeMillis()
        if (!gestures.drag(service, x1, y1, x2, y2, durationMillis, holdStartMillis)) throw PhoneException(PhoneElementActs.REFUSED)
        lastSettledAt = PhoneSettler.settle(started, PhoneSettler.Profile.Action)
        "Dragged ($x1, $y1) to ($x2, $y2)"
    }

    override suspend fun pinch(x: Int, y: Int, scale: Float, expectedVersion: Long?): String = lock.withLock {
        val service = acting(); observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        if (!gestures.pinch(service, x, y, scale)) throw PhoneException(PhoneElementActs.REFUSED)
        lastSettledAt = PhoneSettler.settle(started, PhoneSettler.Profile.Action)
        if (scale >= 1f) "Zoomed in at ($x, $y)" else "Zoomed out at ($x, $y)"
    }

    override suspend fun key(key: PhoneKey, expectedVersion: Long?): String = lock.withLock { keyLocked(key, expectedVersion) }

    private suspend fun keyLocked(key: PhoneKey, expectedVersion: Long?): String {
        val service = acting(); observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        if (key.global) {
            val action = when (key) {
                PhoneKey.Back -> AccessibilityService.GLOBAL_ACTION_BACK
                PhoneKey.Home -> AccessibilityService.GLOBAL_ACTION_HOME
                PhoneKey.Recents -> AccessibilityService.GLOBAL_ACTION_RECENTS
                PhoneKey.Notifications -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                PhoneKey.QuickSettings -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                else -> error("Non-global key")
            }
            stage.onSystemKey(key)
            if (!service.performGlobalAction(action)) throw PhoneException("Android refused ${key.word}")
            lastSettledAt = PhoneSettler.settle(started, if (key == PhoneKey.Back && lastRead?.screen?.web == true) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action)
            return "Pressed ${key.word}"
        }
        val done = input.pressKey(service, key, expectedPackage = lastRead?.screen?.app)
        val nav = lastRead?.screen?.web == true && (key == PhoneKey.Enter || key == PhoneKey.Refresh)
        lastSettledAt = PhoneSettler.settle(started, if (nav) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick)
        return done
    }

    override suspend fun openApp(name: String): String = opened { intentLauncher?.openApp(name)?.also { recordApp(it.launchedPackage) }?.summary ?: launcher.openAppWithPackage(name).also { recordApp(it.second) }.first }
    override suspend fun openLink(link: String): String = opened { intentLauncher?.openLink(link)?.summary ?: launcher.openLink(link) }.also { recordApp(PhoneService.current.value?.rootInActiveWindow?.packageName?.toString()) }
    override suspend fun openSettings(name: String, app: String?): String = opened { recordApp(SETTINGS_PKG); intentLauncher?.openSettings(name, app)?.summary ?: launcher.openSettings(name, app) }
    override suspend fun clear() { service().overlays?.clearScreen() }
    override fun finish(what: PhoneFinish) { PhoneService.current.value?.overlays?.finish(what) }

    override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? =
        (capture(marked, highDetail) as? PhoneCaptureResult.Success)?.shot

    override suspend fun capture(marked: Boolean, highDetail: Boolean): PhoneCaptureResult = lock.withLock {
        stage.forCapture {
            val service = service()
            if (marked && (lastRead == null || service.snapshotVersion != lastRead!!.screen.snapshotVersion)) screenLocked(settle = false)
            val screen = lastRead?.screen
            val annotate = if (marked && screen != null) { bitmap: android.graphics.Bitmap, scale: Float -> PhoneMarks.draw(bitmap, screen, scale) } else null
            when (val res = PhoneCapture.shotResult(service, annotate, highDetail = highDetail)) {
                is PhoneCaptureResult.Success -> res
                is PhoneCaptureResult.Failed -> shizuku.screenshot()?.let { raw ->
                    PhoneCaptureResult.Success(if (marked && screen != null) PhoneMarks.annotateShot(raw, screen) else raw)
                } ?: res
            }
        }
    }

    private suspend fun opened(open: suspend () -> String): String = lock.withLock {
        acting(); stage.onScreenChange(); val started = SystemClock.uptimeMillis()
        withContext(Dispatchers.Default) { open() }.also { lastSettledAt = PhoneSettler.settle(started, PhoneSettler.Profile.Navigation) }
    }

    companion object {
        private const val MAX_WAIT_SECONDS = 10
        private const val FRESH_SETTLE_MILLIS = 300L
        private const val SYSTEM_UI = "com.android.systemui"
        private const val SETTINGS_PKG = "com.android.settings"
        private const val OFF = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control"
    }
}
