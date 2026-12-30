package dev.icode.mobile.domain.phone

/**
 * Shizuku as iCode finds it (docs/voice-and-phone-control.md), read live: each state names the one
 * step it needs, for its page in Settings.
 */
enum class ShizukuState(val label: String, val step: String) {
    NotInstalled("Not installed", "Install it from Google Play or GitHub"),
    NotRunning("Not running", "Start it with Wireless debugging, after each restart"),
    TooOld("Too old", "iCode needs Shizuku 11 or later"),
    NotAllowed("Not allowed", "Allow iCode when Shizuku asks"),
    Ready("Ready", "iCode can use it"),
}

/** What iCode may do on the phone right now: read from the system each time it may have changed, never stored. */
data class PhoneAccess(
    /** iCode's accessibility service is on and connected: phone control is on. */
    val service: Boolean = false,
    val shizuku: ShizukuState = ShizukuState.NotInstalled,
    /** The user wants the floating assistant, and has not put it away: iCode's switch, null until it is read. */
    val bubble: Boolean? = null,
    /**
     * Android's own accessibility button still names iCode — an earlier build asked for it — and shows
     * a second icon whose tap turns phone control off. iCode's bubble replaces it; the user removes it.
     */
    val systemButton: Boolean = false,
    /** Human-readable name of the last third-party app operated in the active/latest turn (#75). */
    val lastAppLabel: String? = null,
    /** Bounded, redacted trail of recent phone-control executions (#82, #86). */
    val recentAudit: List<PhoneAuditEntry> = emptyList(),
    /** True when Android's Notification Access grant is enabled for this package (`phone_notifications`). */
    val notificationAccess: Boolean = false,
) {
    val shizukuReady: Boolean get() = shizuku == ShizukuState.Ready

    /** The user put the bubble away. Not said before that is read. */
    val bubbleAway: Boolean get() = bubble == false

    /** The bubble is out over other apps too: only phone control lets it leave iCode. */
    val overApps: Boolean get() = service && bubble == true
}

/**
 * What the agent is never let do on the phone (docs/voice-and-phone-control.md): act on iCode's own
 * windows — its approvals are the user's alone — on Android's permission dialogs, the installer,
 * or the accessibility settings that say which services read the screen. It hands those over.
 */
object PhoneRefusals {
    private val PERMISSIONS = setOf("com.google.android.permissioncontroller", "com.android.permissioncontroller")
    private val INSTALLERS = setOf("com.google.android.packageinstaller", "com.android.packageinstaller")
    private const val SETTINGS = "com.android.settings"
    private const val ACCESSIBILITY = "accessibility"

    private val OWN_APPROVAL_LABELS = setOf("allow", "allow once", "deny")
    private const val ALLOW_IN_PREFIX = "allow in "
    private const val NEEDS_OK = "needs your ok"

    /** Why acting on [element] of [screen] is refused; null when it is not. [own] is iCode's package. */
    fun refusal(screen: PhoneScreen, element: PhoneElement?, own: String): String? {
        val app = element?.app ?: screen.app
        return when {
            app == own && inOwnApproval(screen, element) ->
                "That is iCode's approval prompt: what it asks is the user's alone to answer."
            app in PERMISSIONS -> "That is Android's permission dialog: only the user answers it. Hand it over with phone_hand_over."
            app in INSTALLERS -> "Installing and removing apps is the user's to do. Hand it over with phone_hand_over."
            app == SETTINGS && inAccessibility(screen, element) ->
                "Accessibility settings are the user's alone: they say which apps read the screen."
            else -> null
        }
    }

    /** Same safety boundary enforced for coordinate actions (tapAt, drag, pinch) on [screen]. */
    fun refusalAt(screen: PhoneScreen?, x: Int, y: Int, own: String): String? {
        if (screen == null) return null
        return refusal(screen, screen.elementAt(x, y), own) ?: refusal(screen, null, own)
    }

    /** Safety boundary for actions targeting the active screen (swipe, typeFocused, editor keys). */
    fun refusalForScreen(screen: PhoneScreen?, own: String): String? =
        screen?.let { refusal(it, null, own) }

    /** Quick package/title check used before non-accessibility fallbacks (e.g. Shizuku `input`). */
    fun isSensitivePackage(pkg: String, windowTitle: String?, own: String): Boolean =
        pkg in PERMISSIONS || pkg in INSTALLERS || (pkg == SETTINGS && windowTitle?.contains(ACCESSIBILITY, ignoreCase = true) == true) ||
            (pkg == own && windowTitle?.contains(NEEDS_OK, ignoreCase = true) == true)

    /**
     * iCode's own approval or hand-over prompt: targeting an Allow/Deny button, or acting on an iCode
     * screen currently displaying an approval/hand-over card. Normal workspace, terminal, editor, and
     * settings UI inside iCode are allowed (#59).
     */
    private fun inOwnApproval(screen: PhoneScreen, element: PhoneElement?): Boolean {
        val label = element?.label?.trim()?.lowercase()
        if (label != null && (label in OWN_APPROVAL_LABELS || label.startsWith(ALLOW_IN_PREFIX))) return true
        val labels = screen.elements.mapTo(HashSet(screen.elements.size)) { it.label.trim().lowercase() }
        if (NEEDS_OK in labels) return true
        val hasDeny = "deny" in labels
        val hasAllow = "allow" in labels || "allow once" in labels || labels.any { it.startsWith(ALLOW_IN_PREFIX) }
        if (hasDeny && hasAllow) return true
        val hasStop = "stop" in labels
        return hasStop && (("your turn" in labels && "done" in labels) || ("keep going?" in labels && "continue" in labels))
    }

    /**
     * Settings' Accessibility page, or its row: the element itself, or the page's title — a heading that
     * does nothing, among its first lines (the main page's row of that name is one that taps).
     */
    private fun inAccessibility(screen: PhoneScreen, element: PhoneElement?): Boolean =
        element?.label?.contains(ACCESSIBILITY, ignoreCase = true) == true ||
            screen.title?.contains(ACCESSIBILITY, ignoreCase = true) == true ||
            screen.elements.take(TITLE_LINES).any { it.abilities.isEmpty() && it.label.equals(ACCESSIBILITY, ignoreCase = true) }

    /** A page's title is among its first lines, after Back. */
    private const val TITLE_LINES = 4
}
