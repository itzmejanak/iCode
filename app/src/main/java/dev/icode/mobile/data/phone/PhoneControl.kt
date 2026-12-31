package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.ClipboardRequest
import dev.icode.mobile.domain.phone.ClipboardResult
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PhoneCarry
import dev.icode.mobile.domain.phone.ForegroundSnapshot
import dev.icode.mobile.domain.phone.LaunchRequest
import dev.icode.mobile.domain.phone.LaunchResult
import dev.icode.mobile.domain.phone.PackageCatalogQuery
import dev.icode.mobile.domain.phone.PackageCatalogResult
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBatchReport
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneProof
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneStep
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.awaitCancellation

/**
 * The phone as the assistant's tools reach it (docs/voice-and-phone-control.md): read, act, go somewhere,
 * look. Every act refuses what is the user's alone ([dev.icode.mobile.domain.phone.PhoneRefusals]) and
 * says what stopped it as a [dev.icode.mobile.domain.phone.PhoneException].
 */
internal interface PhoneControl {
    /** Phone control is on: iCode's accessibility service is connected. */
    val on: Boolean

    /** Returns once phone control is on, wherever the user turned it on. */
    suspend fun untilOn(): Unit = awaitCancellation()

    /** True when Shizuku is installed, running, and allowed by the user. */
    val shizukuReady: Boolean get() = false

    /** Android application ID owning this PhoneControl instance (disambiguates debug vs release installs). */
    val ownPackage: String get() = ""

    /** True when iCode currently holds foreground focus (live routing precondition). */
    val isICodeForeground: Boolean get() = true

    /** True when the device keyguard/lock screen is currently active. */
    val isScreenLocked: Boolean get() = false

    /** Bounded, redacted execution audit log owned by [PhoneCoordinator]; null in unit fakes. */
    val audit: PhoneAuditLog? get() = null

    /** P1/P2 Android system services (Settings, Notifications, Media/Files, Package Ops). */
    val devices: PhoneDeviceServices? get() = null

    /** The latest screen read; null before the first. */
    val latest: PhoneScreen?

    /** The package of the app in front now, for an act asked for before any screen was read. */
    val appInFront: String? get() = null

    /** What showed that the last act on an element arrived; null when that act has no such proof. */
    val proof: PhoneProof? get() = null

    /** Package name of the last external app operated during the current/latest turn (#75). */
    val lastApp: String? get() = null

    /** Clears [lastApp] when a new assistant turn begins so unrelated prior turns do not bleed across. */
    fun resetTurnApp() = Unit

    /** Brings [packageName] back to the foreground so recovery actions can show the app (#75). */
    fun openPackage(packageName: String): Boolean = false

    /** An app's name as the user sees it, by its package. */
    fun label(packageName: String): String

    /** The app called [name], its name and package; null when none or several are. */
    fun appNamed(name: String): Pair<String, String>?

    /** The screen once it has settled. */
    suspend fun screen(settle: Boolean = true): PhoneScreen

    /** Fast, zero-settle snapshot of the foreground app beneath iCode (null if off or iCode itself). */
    suspend fun peekScreen(): PhoneScreen? = null

    /** Instant foreground package, activity and lock state (#83). */
    suspend fun foreground(): ForegroundSnapshot = throw PhoneControlException(
        PhoneStepOutcome.Error(PhoneErrorCode.UNAVAILABLE, "Foreground observer unavailable", ControlLayer.Internal),
    )

    /** General Android package catalog query with honest visibility reporting (#84). */
    suspend fun packages(query: PackageCatalogQuery): PackageCatalogResult = throw PhoneControlException(
        PhoneStepOutcome.Error(PhoneErrorCode.UNAVAILABLE, "Package catalog unavailable", ControlLayer.Internal),
    )

    /** Single authoritative launcher & intent resolver (#85). */
    suspend fun launch(request: LaunchRequest): LaunchResult = throw PhoneControlException(
        PhoneStepOutcome.Error(PhoneErrorCode.UNAVAILABLE, "Intent launcher unavailable", ControlLayer.Internal),
    )

    /** [launch], back once the screen it leads to has settled. */
    suspend fun arrive(request: LaunchRequest): LaunchResult = launch(request)

    /** Typed Android clipboard operations with redaction and background honesty (#86). */
    suspend fun clipboard(request: ClipboardRequest): ClipboardResult = throw PhoneControlException(
        PhoneStepOutcome.Error(PhoneErrorCode.UNAVAILABLE, "Clipboard control unavailable", ControlLayer.Internal),
    )

    /**
     * Bounded re-read called ONLY when a change-expecting action initially reports no visible delta
     * (catches slow OEM spring/wheel animations or late DOM flushes with zero cost on normal actions).
     */
    suspend fun recheckScreen(): PhoneScreen = screen(settle = false)

    /** Fills multiple visible fields locally with safety & surprise guards, then settles once. */
    suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int? = null): PhoneBatchReport =
        throw UnsupportedOperationException("Batch fill not implemented")

    /** Executes an adaptive guarded micro-sequence locally, aborting immediately on unexpected UI, and in an app [refusal] has words for. [carry] has the texts copied before. */
    suspend fun runSteps(steps: List<PhoneStep>, carry: PhoneCarry = PhoneCarry(), refusal: (app: String) -> String? = { null }): PhoneBatchReport =
        throw UnsupportedOperationException("Batch steps not implemented")

    /** Element [number] of the latest screen read, acted on; then the screen settles. What happened, in words. */
    suspend fun act(number: Int, act: PhoneAct): String

    /** All that element [number] of the latest screen says, in full; null for a password, which is not read. */
    suspend fun textOf(number: Int): String? = throw UnsupportedOperationException("Reading one element is not implemented")

    /** A point of the screen, in its pixels: tapped, held, or double-tapped. */
    suspend fun tapAt(x: Int, y: Int, hold: Boolean = false, doubleTap: Boolean = false): String

    /** Types into whichever input field currently has focus, without needing an element number. */
    suspend fun typeFocused(text: String, replace: Boolean = true, submit: Boolean = false): String

    /** The screen itself scrolled, by a swipe across its middle (with optional reach & repeat count). */
    suspend fun swipe(
        direction: PhoneDirection,
        distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        count: Int = 1,
    ): String

    /** Scrolls an element or screen while capturing deduplicated intermediate read-only items (#81). */
    suspend fun scrollWithCapture(
        element: Int?,
        direction: PhoneDirection,
        distance: PhoneScrollDistance = PhoneScrollDistance.Medium,
        count: Int = 1,
    ): String = if (element != null) act(element, PhoneAct.Scroll(direction, distance, count)) else swipe(direction, distance, count)

    /** A custom drag or swipe between two screen points; [holdStartMillis] > 0 long-presses before dragging. */
    suspend fun drag(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMillis: Long = PhoneGestures.SWIPE_MILLIS,
        holdStartMillis: Long = 0L,
    ): String

    /** Two-finger pinch around ([x], [y]): [scale] > 1 zooms in, [scale] < 1 zooms out. */
    suspend fun pinch(x: Int, y: Int, scale: Float): String

    /** Waits up to [seconds] (bounded 1..10) for async webpage rendering or animations. */
    suspend fun waitFor(seconds: Int): String

    suspend fun key(key: PhoneKey): String

    /** An app by its name, by its launch intent. */
    suspend fun openApp(name: String): String

    /** A link, in the app that opens it. */
    suspend fun openLink(link: String): String

    /** A Settings page by its name; [app]'s own App info page when it is named. */
    suspend fun openSettings(name: String, app: String?): String

    /** A picture of the screen for the model; with Set-of-Mark overlays when [marked], higher clarity when [highDetail]. Null when unavailable. */
    suspend fun picture(marked: Boolean = false, highDetail: Boolean = false): PhoneShot?

    /** Captures a screen image while preserving Android's concrete failure reason when unavailable. */
    suspend fun capture(marked: Boolean = false, highDetail: Boolean = false): PhoneCaptureResult =
        picture(marked, highDetail)?.let(PhoneCaptureResult::Success) ?: PhoneCaptureResult.Failed(-1, "the window is secure")

    /** The screen made the turn's before an act: iCode's floating panel out of its way, or waited for while the user looks at it. */
    suspend fun clear()

    /** What the user sees once the work is done ([PhoneFinish]). */
    fun finish(what: PhoneFinish)
}
