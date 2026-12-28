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
    private val onLastAppChanged: (String?) -> Unit = {},
) : PhoneControl {
    private val gestures = PhoneGestures(shizuku)
    private val nodeActions = PhoneNodeActions(gestures)
    private val input = PhoneInput(gestures, shizuku)
    private val batch = PhoneActionBatch(own, gestures, nodeActions, input, stage, batchCapacity, audit)
    private val lock = Mutex()
    @Volatile private var lastRead: PhoneTree.Read? = null
    @Volatile private var turnApp: String? = null
    @Volatile private var lastSettledAt: Long = 0L
    private var reads = 0

    override val on: Boolean get() = PhoneService.current.value != null
    override val shizukuReady: Boolean get() = shizuku.state() == dev.icode.mobile.domain.phone.ShizukuState.Ready
    override val ownPackage: String get() = own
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

    override suspend fun screen(settle: Boolean): PhoneScreen = lock.withLock {
        val svc = service()
        val now = SystemClock.uptimeMillis()
        val recentlySettled = lastSettledAt > 0L && now - lastSettledAt <= FRESH_SETTLE_MILLIS && svc.lastEvent <= lastSettledAt
        if (settle && !recentlySettled) {
            PhoneSettler.settle(since = 0L, profile = PhoneSettler.Profile.Quick)
        }
        val read = PhoneSettler.waitWhileLoading {
            withContext(Dispatchers.Default) { PhoneTree.read(service(), ++reads, own) }
        }
        lastRead = read
        recordApp(read.screen.app)
        read.screen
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
    override suspend fun recheckScreen(): PhoneScreen { PhoneSettler.waitForLateAnimation(service()); return screen(settle = false) }
    override suspend fun waitFor(seconds: Int): String { service(); val c = seconds.coerceIn(1, MAX_WAIT_SECONDS); delay(c * 1_000L); return "Waited ${c}s" }

    override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?, expectedVersion: Long?): PhoneBatchReport {
        val read = lastRead ?: throw PhoneException("Read the screen first, with phone_screen")
        val svc = service()
        observer?.verifyFreshness(svc, read, expectedVersion)
        val (report, settledAt) = svc.withKeyboardSuppressed { batch.fillFields(svc, read, fields, tapAfter) }
        lastSettledAt = settledAt
        return report
    }

    override suspend fun runSteps(steps: List<PhoneStep>, expectedVersion: Long?): PhoneBatchReport {
        val read = lastRead ?: throw PhoneException("Read the screen first, with phone_screen")
        val svc = service()
        observer?.verifyFreshness(svc, read, expectedVersion)
        val (report, settledAt) = svc.withKeyboardSuppressed { batch.runSequence(svc, read, steps, onGlobalKey = ::key) }
        lastSettledAt = settledAt
        return report
    }

    override suspend fun act(number: Int, act: PhoneAct, expectedVersion: Long?): String {
        val service = service()
        val read = lastRead ?: throw PhoneException("Read the screen first, with phone_screen")
        val element = read.screen.elements.firstOrNull { it.number == number }
            ?: throw PhoneException("Screen ${read.screen.id} has no element $number: read the screen again")
        PhoneRefusals.refusal(read.screen, element, own)?.let { throw PhoneException(it) }
        val rawNode = read.nodes[element.path]
        observer?.verifyFreshness(service, read, expectedVersion, element, rawNode)
        val node = rawNode?.takeIf { it.refresh() }
            ?: throw PhoneException("Element $number is no longer on the screen: read it again")
        val live = nodeActions.liveBounds(node, element.bounds, read.screen)
        val webContext = element.inWeb || read.screen.web

        val (started, done) = when (act) {
            is PhoneAct.Tap -> {
                stage.beforeTap(
                    PhonePoint(live.centerX.toFloat(), live.centerY.toFloat()),
                    live.takeUnless { it.empty },
                    if (act.hold) PhoneGestures.HOLD_MILLIS else 0L,
                )
                SystemClock.uptimeMillis() to nodeActions.tap(service, node, live, act, inWeb = element.inWeb, refused = REFUSED)
            }
            is PhoneAct.Type -> return service.withKeyboardSuppressed {
                stage.beforeType(live, act.submit)
                val began = SystemClock.uptimeMillis()
                val res = input.typeIntoNode(service, node, live.centerX, live.centerY, act, inWeb = webContext, isTerminal = element.terminal, targetPackage = element.app)
                val profile = if (!act.submit) PhoneSettler.Profile.Quick else if (webContext) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action
                lastSettledAt = PhoneSettler.settle(began, profile = profile)
                res
            }
            is PhoneAct.Scroll -> {
                stage.beforeScroll(live, act.direction)
                SystemClock.uptimeMillis() to nodeActions.scroll(service, node, live, act.direction, act.distance, act.count)
            }
            is PhoneAct.Progress -> {
                val (tx, ty) = PhoneSwipes.sliderPoint(live, act.fraction)
                stage.beforeTap(PhonePoint(tx.toFloat(), ty.toFloat()), live.takeUnless { it.empty }, 0L)
                SystemClock.uptimeMillis() to nodeActions.progress(service, node, live, act.fraction, refused = REFUSED)
            }
        }
        val profile = when {
            act is PhoneAct.Type && !act.submit -> PhoneSettler.Profile.Quick
            webContext && (act is PhoneAct.Tap || (act is PhoneAct.Type && act.submit)) -> PhoneSettler.Profile.Navigation
            else -> PhoneSettler.Profile.Action
        }
        lastSettledAt = PhoneSettler.settle(started, profile = profile)
        return done
    }

    override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean, expectedVersion: Long?): String {
        val service = service()
        observer?.verifyFreshness(service, lastRead, expectedVersion)
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), bounds = null, holdMillis = if (hold) PhoneGestures.HOLD_MILLIS else 0L)
        val started = SystemClock.uptimeMillis()
        if (!gestures.tap(service, x, y, hold = hold, doubleTap = doubleTap)) throw PhoneException(REFUSED)
        lastSettledAt = PhoneSettler.settle(started, if (lastRead?.screen?.web == true) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action)
        return when { doubleTap -> "Double-tapped ($x, $y)"; hold -> "Held ($x, $y)"; else -> "Tapped ($x, $y)" }
    }

    override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean, expectedVersion: Long?): String = service().withKeyboardSuppressed {
        val service = service(); val read = lastRead
        observer?.verifyFreshness(service, read, expectedVersion)
        PhoneRefusals.refusalForScreen(read?.screen, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        val terminalElement = if (read != null && service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == null) read.screen.elements.firstOrNull { it.terminal } else null
        val terminalNode = if (read != null && terminalElement != null) read.nodes[terminalElement.path]?.takeIf { it.refresh() } else null
        val done = if (read != null && terminalElement != null && terminalNode != null) {
            val live = nodeActions.liveBounds(terminalNode, terminalElement.bounds, read.screen)
            input.typeIntoNode(service, terminalNode, live.centerX, live.centerY, PhoneAct.Type(text, replace = replace, submit = submit), inWeb = false, isTerminal = true, targetPackage = terminalElement.app)
        } else input.typeFocused(service, text, replace, submit, targetPackage = read?.screen?.app)
        lastSettledAt = PhoneSettler.settle(started, profile = when { submit && read?.screen?.web == true -> PhoneSettler.Profile.Navigation; !submit -> PhoneSettler.Profile.Quick; else -> PhoneSettler.Profile.Action })
        done
    }

    override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String {
        val service = service()
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        val m = service.resources.displayMetrics
        val (x1, y1, x2, y2) = PhoneSwipes.across(m.widthPixels, m.heightPixels, direction, distance)
        val dur = PhoneSwipes.scrollDurationMillis(distance)
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), dur)
        val started = SystemClock.uptimeMillis()
        var done = 0
        for (i in 0 until count.coerceIn(1, 5)) {
            if (i > 0) delay(90L)
            if (!gestures.drag(service, x1, y1, x2, y2, dur)) break
            done++
        }
        if (done == 0) throw PhoneException(REFUSED)
        lastSettledAt = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Action)
        return "Scrolled the screen ${direction.name.lowercase()}" + (if (distance != PhoneScrollDistance.Medium) " (${distance.word})" else "") + (if (done > 1) " ×$done" else "")
    }
    override suspend fun scrollWithCapture(element: Int?, direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String {
        val svc = service()
        val read = lastRead
        observer?.verifyFreshness(svc, read, expectedVersion = null)
        PhoneRefusals.refusalForScreen(read?.screen, own)?.let { throw PhoneException(it) }
        return if (element != null && read != null) PhoneScrollCapture.scrollElementAndCapture(svc, own, read, element, nodeActions, stage, direction, distance, count, { ++reads }, { lastRead = it; recordApp(it.screen.app) }, { lastSettledAt = it })
        else PhoneScrollCapture.swipeAndCapture(svc, own, gestures, stage, direction, distance, count, read?.screen, { ++reads }, { lastRead = it; recordApp(it.screen.app) }, { lastSettledAt = it }, REFUSED)
    }

    override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long): String {
        val service = service()
        PhoneRefusals.refusalAt(lastRead?.screen, x1, y1, own)?.let { throw PhoneException(it) }
        PhoneRefusals.refusalAt(lastRead?.screen, x2, y2, own)?.let { throw PhoneException(it) }
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), durationMillis)
        val started = SystemClock.uptimeMillis()
        if (!gestures.drag(service, x1, y1, x2, y2, durationMillis, holdStartMillis)) throw PhoneException(REFUSED)
        lastSettledAt = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Action)
        return "Dragged ($x1, $y1) to ($x2, $y2)"
    }

    override suspend fun pinch(x: Int, y: Int, scale: Float): String {
        val service = service()
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        if (!gestures.pinch(service, x, y, scale)) throw PhoneException(REFUSED)
        lastSettledAt = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Action)
        return if (scale >= 1f) "Zoomed in at ($x, $y)" else "Zoomed out at ($x, $y)"
    }

    override suspend fun key(key: PhoneKey): String {
        val service = service()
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
            lastSettledAt = PhoneSettler.settle(
                started,
                profile = if (key == PhoneKey.Back && lastRead?.screen?.web == true) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Action,
            )
            return "Pressed ${key.word}"
        }
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        val done = input.pressKey(service, key, expectedPackage = lastRead?.screen?.app)
        val nav = lastRead?.screen?.web == true && (key == PhoneKey.Enter || key == PhoneKey.Refresh)
        lastSettledAt = PhoneSettler.settle(started, profile = if (nav) PhoneSettler.Profile.Navigation else PhoneSettler.Profile.Quick)
        return done
    }

    override suspend fun openApp(name: String): String = opened { intentLauncher?.openApp(name)?.also { recordApp(it.launchedPackage) }?.summary ?: launcher.openAppWithPackage(name).also { recordApp(it.second) }.first }
    override suspend fun openLink(link: String): String = opened { intentLauncher?.openLink(link)?.summary ?: launcher.openLink(link) }.also { recordApp(PhoneService.current.value?.rootInActiveWindow?.packageName?.toString()) }
    override suspend fun openSettings(name: String, app: String?): String = opened { recordApp(SETTINGS_PKG); intentLauncher?.openSettings(name, app)?.summary ?: launcher.openSettings(name, app) }
    override suspend fun clear() { service().overlays?.clearScreen() }
    override fun finish(what: PhoneFinish) { PhoneService.current.value?.overlays?.finish(what) }

    override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = stage.forCapture {
        val service = service()
        val screen = lastRead?.screen
        val annotate = if (marked && screen != null) { bitmap: android.graphics.Bitmap, scale: Float -> PhoneMarks.draw(bitmap, screen, scale) } else null
        PhoneCapture.shot(service, annotate, highDetail = highDetail) ?: shizuku.screenshot()?.let { raw ->
            if (marked && screen != null) PhoneMarks.annotateShot(raw, screen) else raw
        }
    }

    private suspend fun opened(open: suspend () -> String): String {
        service()
        stage.onScreenChange()
        val started = SystemClock.uptimeMillis()
        return withContext(Dispatchers.Default) { open() }.also { lastSettledAt = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Navigation) }
    }

    companion object {
        private const val MAX_WAIT_SECONDS = 10
        private const val FRESH_SETTLE_MILLIS = 300L
        private const val SYSTEM_UI = "com.android.systemui"
        private const val SETTINGS_PKG = "com.android.settings"
        private const val OFF = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control"
        private const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
    }
}
