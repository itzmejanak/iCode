package dev.icode.mobile.domain.phone

/** Typed foreground app, window, lock, and monotonic snapshot state (#83). */
data class ForegroundSnapshot(
    val packageName: String,
    val appLabel: String,
    val activity: String? = null,
    val windowTitle: String? = null,
    val windowId: Int = -1,
    val focused: Boolean = false,
    val snapshotVersion: Long = 0L,
    val windowVersion: Long = 0L,
    val screenLocked: Boolean = false,
    val source: String = "accessibility",
) {
    fun format(): String = buildString {
        appendLine("package: ${packageName.ifEmpty { "unknown" }}")
        appendLine("label: ${appLabel.ifEmpty { packageName.ifEmpty { "unknown" } }}")
        activity?.let { appendLine("activity: $it") }
        windowTitle?.takeIf { it.isNotBlank() }?.let { appendLine("window_title: $it") }
        appendLine("focused: $focused")
        appendLine("snapshot_version: $snapshotVersion")
        appendLine("window_version: $windowVersion")
        appendLine("screen_locked: $screenLocked")
        append("source: $source")
    }
}

/** Structural impact of one accessibility event on the monotonic snapshot version (#83). */
enum class SnapshotEventImpact {
    Ignore,
    Cosmetic,
    ContentStructural,
    WindowStructural,
}

/**
 * Pure JVM classification and activity-parsing rules for [dev.icode.mobile.data.phone.PhoneSnapshotTracker]
 * and [dev.icode.mobile.data.phone.PhoneSnapshotObserver] (#83).
 */
object PhoneSnapshotEventRules {
    const val TYPE_VIEW_CLICKED = 0x1
    const val TYPE_VIEW_FOCUSED = 0x8
    const val TYPE_WINDOW_STATE_CHANGED = 0x20
    const val TYPE_WINDOW_CONTENT_CHANGED = 0x800
    const val TYPE_VIEW_SCROLLED = 0x1000
    const val TYPE_VIEW_TEXT_SELECTION_CHANGED = 0x2000
    const val TYPE_ANNOUNCEMENT = 0x4000
    const val TYPE_WINDOWS_CHANGED = 0x400000

    const val CONTENT_CHANGE_TYPE_UNDEFINED = 0x0
    const val CONTENT_CHANGE_TYPE_SUBTREE = 0x1
    const val CONTENT_CHANGE_TYPE_TEXT = 0x2
    const val CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION = 0x4
    const val CONTENT_CHANGE_TYPE_PANE_TITLE = 0x8
    const val CONTENT_CHANGE_TYPE_PANE_APPEARED = 0x10
    const val CONTENT_CHANGE_TYPE_PANE_DISAPPEARED = 0x20
    const val CONTENT_CHANGE_TYPE_STATE_DESCRIPTION = 0x40

    private const val STRUCTURAL_CONTENT_MASK =
        CONTENT_CHANGE_TYPE_SUBTREE or CONTENT_CHANGE_TYPE_PANE_APPEARED or CONTENT_CHANGE_TYPE_PANE_DISAPPEARED or
            CONTENT_CHANGE_TYPE_STATE_DESCRIPTION or CONTENT_CHANGE_TYPE_PANE_TITLE

    private const val SYSTEM_UI = "com.android.systemui"
    private val GENERIC_VIEW_PREFIXES = listOf(
        "android.widget.",
        "android.view.",
        "android.webkit.",
        "androidx.compose.",
        "androidx.recyclerview.",
        "android.inputmethodservice.",
    )
    private val RESUMED_ACTIVITY_REGEX = Regex(
        """(?:mResumedActivity|topResumedActivity)[^\n]*?\s([A-Za-z0-9._]+)/([A-Za-z0-9._$]+)""",
    )

    fun classify(
        eventType: Int,
        contentChangeTypes: Int,
        packageName: String,
        ownPackage: String,
        isOwnOverlay: Boolean,
        currentForegroundPkg: String,
        isOverlayOrImeEvent: Boolean = isOwnOverlay,
        appWindowSignatureChanged: Boolean = true,
        activeSystemWindow: Boolean = true,
    ): SnapshotEventImpact {
        if (isOverlayOrImeEvent) return SnapshotEventImpact.Ignore
        if (packageName == ownPackage && isOwnOverlay) return SnapshotEventImpact.Ignore
        val isWindowEvent = eventType == TYPE_WINDOW_STATE_CHANGED || eventType == TYPE_WINDOWS_CHANGED
        if (eventType == TYPE_WINDOWS_CHANGED && !appWindowSignatureChanged) return SnapshotEventImpact.Ignore
        if (packageName == SYSTEM_UI && !activeSystemWindow && currentForegroundPkg.isNotEmpty() && currentForegroundPkg != SYSTEM_UI &&
            eventType != TYPE_VIEW_CLICKED && eventType != TYPE_VIEW_SCROLLED
        ) {
            return SnapshotEventImpact.Ignore
        }
        if (packageName == SYSTEM_UI && !isWindowEvent && currentForegroundPkg.isNotEmpty() && currentForegroundPkg != SYSTEM_UI &&
            eventType != TYPE_VIEW_CLICKED && eventType != TYPE_VIEW_SCROLLED
        ) {
            return SnapshotEventImpact.Ignore
        }
        return when (eventType) {
            TYPE_WINDOW_STATE_CHANGED, TYPE_WINDOWS_CHANGED -> SnapshotEventImpact.WindowStructural
            TYPE_VIEW_SCROLLED -> SnapshotEventImpact.ContentStructural
            TYPE_WINDOW_CONTENT_CHANGED ->
                if (contentChangeTypes == CONTENT_CHANGE_TYPE_UNDEFINED || (contentChangeTypes and STRUCTURAL_CONTENT_MASK) != 0) {
                    SnapshotEventImpact.ContentStructural
                } else {
                    SnapshotEventImpact.Cosmetic
                }
            TYPE_VIEW_TEXT_SELECTION_CHANGED, TYPE_VIEW_FOCUSED, TYPE_ANNOUNCEMENT -> SnapshotEventImpact.Cosmetic
            else -> SnapshotEventImpact.Cosmetic
        }
    }

    /** Extracts a real Activity component class name from a window-state event, ignoring generic views. */
    fun extractActivityClass(className: String?, packageName: String): String? {
        val raw = className?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (GENERIC_VIEW_PREFIXES.any { raw.startsWith(it) }) return null
        val expanded = if (raw.startsWith('.') && packageName.isNotBlank()) packageName + raw else raw
        return expanded.takeIf { '.' in it }
    }

    /** Parses `<package>/<activity>` from `dumpsys activity activities` output. */
    fun parseResumedActivity(dumpsysOutput: String): Pair<String, String>? {
        val match = RESUMED_ACTIVITY_REGEX.find(dumpsysOutput) ?: return null
        val pkg = match.groupValues[1]
        val rawActivity = match.groupValues[2]
        val activity = if (rawActivity.startsWith('.')) pkg + rawActivity else rawActivity
        return pkg to activity
    }
}
