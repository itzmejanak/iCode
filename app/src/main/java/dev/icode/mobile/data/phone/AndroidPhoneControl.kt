package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePlaces
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneRefusals
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The phone through iCode's accessibility service (docs/voice-and-phone-control.md):
 * coordinates screen reading, safety refusals, visual cursor staging, native-vs-browser node
 * execution ([PhoneNodeActions]), physical gestures ([PhoneGestures]), IME/text input
 * ([PhoneInput]), adaptive settling ([PhoneSettler]), and Set-of-Mark capture ([PhoneMarks]).
 */
internal class AndroidPhoneControl(
    private val launcher: PhoneLauncher,
    private val shizuku: ShizukuShell,
    /** iCode's own package: its windows are never acted on. */
    private val own: String,
    private val stage: PhoneActionStage = PhoneActionStage(),
) : PhoneControl {
    private val gestures = PhoneGestures(shizuku)
    private val nodeActions = PhoneNodeActions(gestures)
    private val input = PhoneInput(gestures, shizuku)
    private val lock = Mutex()

    /** The latest screen as read, with its elements' nodes. */
    @Volatile private var lastRead: PhoneTree.Read? = null
    private var reads = 0

    override val on: Boolean get() = PhoneService.current.value != null

    override val latest: PhoneScreen? get() = lastRead?.screen

    override fun label(packageName: String): String = launcher.label(packageName)

    override fun appNamed(name: String): Pair<String, String>? =
        (PhonePlaces.app(name, launcher.apps()) as? PhonePlaces.Found.One)?.value?.let { it.label to it.packageName }

    private fun service(): PhoneService = PhoneService.current.value ?: throw PhoneException(OFF)

    override suspend fun screen(): PhoneScreen = lock.withLock {
        PhoneSettler.settle(since = 0L)
        val read = PhoneSettler.waitWhileLoading {
            withContext(Dispatchers.Default) { PhoneTree.read(service(), ++reads, own) }
        }
        lastRead = read
        read.screen
    }

    override suspend fun act(number: Int, act: PhoneAct): String {
        val service = service()
        val read = lastRead ?: throw PhoneException("Read the screen first, with phone_screen")
        val element = read.screen.elements.firstOrNull { it.number == number }
            ?: throw PhoneException("Screen ${read.screen.id} has no element $number: read the screen again")
        PhoneRefusals.refusal(read.screen, element, own)?.let { throw PhoneException(it) }
        val node = read.nodes[element.path]?.takeIf { it.refresh() }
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
            is PhoneAct.Type -> {
                stage.beforeType(live, act.submit)
                SystemClock.uptimeMillis() to input.typeIntoNode(
                    service, node, live.centerX, live.centerY, act,
                    inWeb = webContext, isTerminal = element.terminal, targetPackage = element.app,
                )
            }
            is PhoneAct.Scroll -> {
                stage.beforeScroll(live, act.direction)
                SystemClock.uptimeMillis() to nodeActions.scroll(service, node, live, act.direction)
            }
            is PhoneAct.Progress -> {
                val (tx, ty) = PhoneSwipes.sliderPoint(live, act.fraction)
                stage.beforeTap(PhonePoint(tx.toFloat(), ty.toFloat()), live.takeUnless { it.empty }, 0L)
                SystemClock.uptimeMillis() to nodeActions.progress(service, node, live, act.fraction, refused = REFUSED)
            }
        }
        val expectNav = webContext && (act is PhoneAct.Tap || (act is PhoneAct.Type && act.submit))
        PhoneSettler.settle(started, webNavigation = expectNav)
        return done
    }

    override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean): String {
        val service = service()
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        stage.beforeTap(PhonePoint(x.toFloat(), y.toFloat()), bounds = null, holdMillis = if (hold) PhoneGestures.HOLD_MILLIS else 0L)
        val started = SystemClock.uptimeMillis()
        if (!gestures.tap(service, x, y, hold = hold, doubleTap = doubleTap)) throw PhoneException(REFUSED)
        PhoneSettler.settle(started, webNavigation = lastRead?.screen?.web == true)
        return when {
            doubleTap -> "Double-tapped ($x, $y)"
            hold -> "Held ($x, $y)"
            else -> "Tapped ($x, $y)"
        }
    }

    override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean): String {
        val service = service()
        val read = lastRead
        PhoneRefusals.refusalForScreen(read?.screen, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        // If no focusable view currently owns input focus, fall back to a visible terminal on screen.
        val terminalElement = if (read != null && service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == null) {
            read.screen.elements.firstOrNull { it.terminal }
        } else {
            null
        }
        val terminalNode = if (read != null && terminalElement != null) read.nodes[terminalElement.path]?.takeIf { it.refresh() } else null
        val done = if (read != null && terminalElement != null && terminalNode != null) {
            val live = nodeActions.liveBounds(terminalNode, terminalElement.bounds, read.screen)
            input.typeIntoNode(
                service, terminalNode, live.centerX, live.centerY,
                PhoneAct.Type(text, replace = replace, submit = submit),
                inWeb = false, isTerminal = true, targetPackage = terminalElement.app,
            )
        } else {
            input.typeFocused(service, text, replace, submit, targetPackage = read?.screen?.app)
        }
        PhoneSettler.settle(started, webNavigation = submit && read?.screen?.web == true)
        return done
    }

    override suspend fun swipe(direction: PhoneDirection): String {
        val service = service()
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        val metrics = service.resources.displayMetrics
        val (x1, y1, x2, y2) = PhoneSwipes.across(metrics.widthPixels, metrics.heightPixels, direction)
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), PhoneGestures.SWIPE_MILLIS)
        val started = SystemClock.uptimeMillis()
        if (!gestures.drag(service, x1, y1, x2, y2, PhoneGestures.SWIPE_MILLIS)) throw PhoneException(REFUSED)
        PhoneSettler.settle(started)
        return "Scrolled the screen ${direction.name.lowercase()}"
    }

    override suspend fun drag(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMillis: Long,
        holdStartMillis: Long,
    ): String {
        val service = service()
        PhoneRefusals.refusalAt(lastRead?.screen, x1, y1, own)?.let { throw PhoneException(it) }
        PhoneRefusals.refusalAt(lastRead?.screen, x2, y2, own)?.let { throw PhoneException(it) }
        stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), durationMillis)
        val started = SystemClock.uptimeMillis()
        if (!gestures.drag(service, x1, y1, x2, y2, durationMillis, holdStartMillis)) throw PhoneException(REFUSED)
        PhoneSettler.settle(started)
        return "Dragged ($x1, $y1) to ($x2, $y2)"
    }

    override suspend fun pinch(x: Int, y: Int, scale: Float): String {
        val service = service()
        PhoneRefusals.refusalAt(lastRead?.screen, x, y, own)?.let { throw PhoneException(it) }
        val started = SystemClock.uptimeMillis()
        if (!gestures.pinch(service, x, y, scale)) throw PhoneException(REFUSED)
        PhoneSettler.settle(started)
        return if (scale >= 1f) "Zoomed in at ($x, $y)" else "Zoomed out at ($x, $y)"
    }

    override suspend fun waitFor(seconds: Int): String {
        service()
        val clamped = seconds.coerceIn(1, MAX_WAIT_SECONDS)
        delay(clamped * 1_000L)
        return "Waited ${clamped}s"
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
            PhoneSettler.settle(started, webNavigation = key == PhoneKey.Back && lastRead?.screen?.web == true)
            return "Pressed ${key.word}"
        }
        PhoneRefusals.refusalForScreen(lastRead?.screen, own)?.let { throw PhoneException(it) }
        val done = input.pressKey(service, key, expectedPackage = lastRead?.screen?.app)
        val nav = lastRead?.screen?.web == true && (key == PhoneKey.Enter || key == PhoneKey.Refresh)
        PhoneSettler.settle(started, webNavigation = nav)
        return done
    }

    override suspend fun openApp(name: String): String = opened(webNavigation = false) { launcher.openApp(name) }

    override suspend fun openLink(link: String): String = opened(webNavigation = true) { launcher.openLink(link) }

    override suspend fun openSettings(name: String, app: String?): String = opened(webNavigation = false) { launcher.openSettings(name, app) }

    override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = stage.forCapture {
        val service = service()
        val screen = lastRead?.screen
        val annotate = if (marked && screen != null) { bitmap: android.graphics.Bitmap, scale: Float ->
            PhoneMarks.draw(bitmap, screen, scale)
        } else {
            null
        }
        PhoneCapture.shot(service, annotate, highDetail = highDetail) ?: shizuku.screenshot()?.let { raw ->
            if (marked && screen != null) PhoneMarks.annotateShot(raw, screen) else raw
        }
    }

    override suspend fun clear() {
        service().overlays?.clearScreen()
    }

    override fun finish(what: PhoneFinish) {
        PhoneService.current.value?.overlays?.finish(what)
    }

    private suspend fun opened(webNavigation: Boolean, open: () -> String): String {
        service()
        stage.onScreenChange()
        val started = SystemClock.uptimeMillis()
        return withContext(Dispatchers.Default) { open() }.also { PhoneSettler.settle(started, webNavigation = webNavigation) }
    }

    companion object {
        private const val MAX_WAIT_SECONDS = 10
        private const val OFF = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control"
        private const val REFUSED = "Android refused that action: hand this step to the user with phone_hand_over"
    }
}
