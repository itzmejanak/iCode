package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
    private val onElement = PhoneElementActs(targets, gestures, nodeActions, input, stage)
    private val onScreen = PhoneScreenActs(own, targets, gestures, nodeActions, input, stage, launcher::isHomePackage)
    private val batch = PhoneActionBatch(targets, onElement, onScreen, ::look, ::launch, ::sweep, batchCapacity, audit)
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
    override val appInFront: String? get() = PhoneService.current.value?.appInFront?.ifEmpty { null }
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
    override suspend fun untilOn() {
        PhoneService.current.first { it != null }
    }

    private fun service(): PhoneService = PhoneService.current.value ?: throw PhoneException(OFF)

    /** Before every act: what the last one showed is not this one's. */
    private fun acting(): PhoneService = service().also { proof = null; seen = null }

    @Volatile override var proof: PhoneProof? = null
        private set

    private suspend fun look(): PhoneTree.Read = withContext(Dispatchers.Default) { PhoneTree.read(service(), ++reads, own) }

    /** The screen the last act was proven on, as long as nothing has happened since. */
    private fun fresh(service: PhoneService): PhoneTree.Read? = seen?.takeIf { service.lastEvent < it.at && SystemClock.uptimeMillis() - it.at <= FRESH_SETTLE_MILLIS }

    /** Does [act] on the screen that was read last, waits for it, and keeps what it showed. */
    private suspend fun proven(act: suspend (PhoneService, PhoneTree.Read?) -> PhoneDone): String = lock.withLock {
        act(acting(), lastRead).prove(between = false, ::look).let { lastSettledAt = it.at; seen = it.seen; proof = it.proof; it.said }
    }

    private suspend fun batched(first: PhoneStep? = null, run: suspend (PhoneService, PhoneTree.Read) -> Pair<PhoneBatchReport, Long>): PhoneBatchReport = lock.withLock {
        val service = acting(); val read = lastRead ?: PhoneTree.UNREAD.takeIf { first is PhoneStep.Open } ?: throw PhoneException(UNREAD)
        service.withKeyboardSuppressed { run(service, read) }.let { (report, settledAt) -> lastSettledAt = settledAt; report }
    }

    override suspend fun screen(settle: Boolean): PhoneScreen = lock.withLock { screenLocked(settle) }

    private suspend fun screenLocked(settle: Boolean): PhoneScreen {
        val svc = service()
        if (!settle) fresh(svc)?.let { read -> lastRead = read; recordApp(read.screen.app); return read.screen }
        val now = SystemClock.uptimeMillis()
        val recentlySettled = lastSettledAt > 0L && now - lastSettledAt <= FRESH_SETTLE_MILLIS && svc.lastEvent <= lastSettledAt
        if (settle && !recentlySettled) PhoneSettler.settle(since = 0L, profile = PhoneSettler.Profile.Quick)
        val read = PhoneSettler.waitWhileLoading(
            readScreen = ::look,
            bar = { PhoneTree.loadingBar(service()) },
        )
        lastRead = read; recordApp(read.screen.app); return read.screen
    }

    override suspend fun peekScreen(): PhoneScreen? = lock.withLock {
        if (!on) return@withLock null
        val read = runCatching { look() }.getOrNull() ?: return@withLock null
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

    override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?): PhoneBatchReport = batched { service, read -> batch.fillFields(service, read, fields, tapAfter) }

    override suspend fun runSteps(steps: List<PhoneStep>, carry: PhoneCarry, refusal: (app: String) -> String?): PhoneBatchReport = batched(steps.firstOrNull()) { service, read -> batch.runSequence(service, read, steps, carry, refusal) }

    override suspend fun act(number: Int, act: PhoneAct): String = proven { service, read -> onElement.act(service, read ?: throw PhoneException(UNREAD), number, act, again = false) }

    override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean): String = proven { service, read -> onScreen.tap(service, read, x, y, hold, doubleTap) }

    override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean): String = proven { service, read -> onScreen.type(service, read, PhoneAct.Type(text, replace, submit)) }

    override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String = proven { service, read -> onScreen.scroll(service, read, direction, distance, count) }

    override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long): String =
        proven { service, read -> onScreen.drag(service, read, x1, y1, x2, y2, durationMillis, holdStartMillis) }

    override suspend fun pinch(x: Int, y: Int, scale: Float): String = proven { service, read -> onScreen.pinch(service, read, x, y, scale) }

    override suspend fun key(key: PhoneKey): String = proven { service, read -> onScreen.key(service, read, key) }

    override suspend fun scrollWithCapture(element: Int?, direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String = lock.withLock {
        val service = acting()
        val read = lastRead ?: if (element == null) targets.look(service, null) else throw PhoneException(UNREAD)
        sweep(read, PhoneStep.Scroll(direction, element, distance, count, capture = true)).also { lastRead = it.screen; lastSettledAt = it.at }.said
    }

    /** Scrolls from the screen that was [read], if it still is the one in front, and tells what went by. */
    private suspend fun sweep(read: PhoneTree.Read, step: PhoneStep.Scroll): PhoneActionBatch.Sweep {
        val service = service(); val element = step.element
        val from = if (element == null) targets.inFront(service, read) else read
        PhoneRefusals.refusalForScreen(from.screen, own)?.let { throw PhoneException(it) }
        var last = from; var at = SystemClock.uptimeMillis()
        val record = { next: PhoneTree.Read -> last = next; recordApp(next.screen.app) }
        val said = if (element != null) {
            PhoneScrollCapture.scrollElementAndCapture(service, own, from, element, nodeActions, stage, step.direction, step.distance, step.count, { ++reads }, record, { at = it })
        } else {
            PhoneScrollCapture.swipeAndCapture(service, own, gestures, nodeActions, stage, step.direction, step.distance, step.count, from, { ++reads }, record, { at = it }, PhoneElementActs.REFUSED)
        }
        return PhoneActionBatch.Sweep(said, last, at)
    }

    override suspend fun textOf(number: Int): String? = lock.withLock { saidBy(targets.find(service(), lastRead ?: throw PhoneException(UNREAD), number, touch = false, again = true).node) }

    override suspend fun openApp(name: String): String = opened { intentLauncher?.openApp(name)?.also { recordApp(it.launchedPackage) }?.summary ?: launcher.openAppWithPackage(name).also { recordApp(it.second) }.first }
    override suspend fun arrive(request: LaunchRequest): LaunchResult = lock.withLock {
        acting(); stage.onScreenChange(); val started = SystemClock.uptimeMillis()
        withContext(Dispatchers.Default) { launch(request) }.also { lastSettledAt = PhoneSettler.settle(started, PhoneSettler.Profile.Navigation) }
    }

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
        private const val UNREAD = "Read the screen first"
        private const val SYSTEM_UI = "com.android.systemui"
        private const val SETTINGS_PKG = "com.android.settings"
        private const val OFF = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control"
    }
}
