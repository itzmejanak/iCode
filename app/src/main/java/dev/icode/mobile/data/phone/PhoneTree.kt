package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneNode
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneWeb
import dev.icode.mobile.domain.phone.PhoneWindow

/**
 * The screen read from the service's windows (docs/voice-and-phone-control.md), and the node each element
 * came from, to act on it. A tree is read with prefetching from Android 13, in fewer round trips to the
 * app; keyboards and accessibility overlays (including iCode's own) are noted, never read.
 */
internal object PhoneTree {
    /** A screen as read [at] a moment, its elements' nodes by their paths, the window in [front], -1 when unknown, and the [dialog] a page shows in its own. */
    class Read(val screen: PhoneScreen, val nodes: Map<List<Int>, AccessibilityNodeInfo>, val at: Long, val front: Int, val dialog: Dialog?)

    class Dialog(val path: List<Int>, val node: AccessibilityNodeInfo)

    /** No screen yet: enough for an act that opens an app. */
    val UNREAD = Read(PhoneScreen(id = 0, app = "", title = null, elements = emptyList(), keyboard = false), emptyMap(), at = 0L, front = -1, dialog = null)

    fun read(service: AccessibilityService, id: Int, ownPackage: String = service.packageName): Read {
        val phoneSvc = service as? PhoneService
        var attempt = 0
        while (true) {
            val vBefore = phoneSvc?.snapshotVersion ?: 0L
            val wBefore = phoneSvc?.windowVersion ?: 0L
            val parsed = readOnce(service, id, ownPackage, vBefore)
            if (phoneSvc == null || !shouldRetryRead(wBefore, phoneSvc.windowVersion, vBefore, phoneSvc.snapshotVersion, attempt)) return phoneSvc?.let { numbered(parsed, it) } ?: parsed
            attempt++
        }
    }

    private fun numbered(read: Read, service: PhoneService) = Read(service.numbers.lasting(read.screen) { read.nodes[it.path] }, read.nodes, read.at, read.front, read.dialog)

    internal fun shouldRetryRead(wBefore: Long, wAfter: Long, vBefore: Long, vAfter: Long, attempt: Int): Boolean =
        attempt < MAX_READ_RETRIES && (wAfter != wBefore || vAfter != vBefore)

    /** What shows that a page loads: how far it is, null for a wheel that only turns. */
    class LoadingBar(val progress: Float?)

    /** The one in the active window, found without reading every window whole (#90); null when there is none. */
    fun loadingBar(service: AccessibilityService): LoadingBar? {
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        return scanLoading(root, depth = 0, remaining = intArrayOf(MAX_LOADING_SCAN_NODES))
    }

    private fun readOnce(
        service: AccessibilityService,
        id: Int,
        ownPackage: String,
        snapshotVersion: Long,
    ): Read {
        val at = SystemClock.uptimeMillis()
        var front = -1
        val nodes = HashMap<List<Int>, AccessibilityNodeInfo>()
        val metrics = service.resources.displayMetrics
        val display = PhoneBounds(0, 0, metrics.widthPixels, metrics.heightPixels).takeUnless { it.empty }
        val sorted = service.windows.sortedByDescending { it.layer }
        val parsedWindowIds = HashSet<Int>()
        val skippedOverlayIds = HashSet<Int>()
        val windows = ArrayList<PhoneWindow>(sorted.size + 1)
        sorted.forEach { win ->
            if (isPassiveSystemChrome(win, metrics.widthPixels, metrics.heightPixels, metrics.density)) return@forEach
            val index = windows.size
            val parsed = window(index, win, ownPackage, nodes)
            if (parsed.root != null) {
                parsedWindowIds += win.id
            } else if (win.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY ||
                (parsed.kind == PhoneWindow.Kind.Overlay && parsed.app == ownPackage)
            ) {
                skippedOverlayIds += win.id
            }
            windows += parsed
        }
        // Fallback for transient popups/dialogs (ListPopupWindow, AlertDialog, pickers) whose active
        // window is reachable via rootInActiveWindow even if service.windows returned null root or lagged.
        service.rootInActiveWindow?.let { activeRoot ->
            val activePkg = activeRoot.packageName?.toString().orEmpty()
            val activeWinId = activeRoot.windowId
            val activeType = activeRoot.window?.type
            val isOwnOverlay = activeType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || activeWinId in skippedOverlayIds
            if (!isOwnOverlay) front = activeWinId
            if (activePkg.isNotEmpty() && !isOwnOverlay && activeWinId !in parsedWindowIds) {
                val index = windows.size
                val parsedRoot = node(activeRoot, listOf(index), 0, nodes, childIndex = -1)
                val bounds = activeRoot.window?.let { win ->
                    Rect().also(win::getBoundsInScreen).let { PhoneBounds(it.left, it.top, it.right, it.bottom) }.takeUnless { it.empty }
                }
                windows += PhoneWindow(
                    kind = PhoneWindow.Kind.App,
                    app = activePkg,
                    title = activeRoot.window?.title?.toString(),
                    active = true,
                    root = parsedRoot,
                    bounds = bounds,
                )
            }
        }
        val screen = PhoneReading.screen(
            id, windows, display = display, ownPackage = ownPackage,
            snapshotVersion = snapshotVersion,
        )
        val dialog = windows.withIndex().firstNotNullOfOrNull { (index, window) -> window.root?.let { PhoneWeb.dialog(it, listOf(index)) } }?.let { path -> nodes[path]?.let { Dialog(path, it) } }
        return Read(screen, (screen.elements + screen.beyond).mapNotNull { element -> nodes[element.path]?.let { element.path to it } }.toMap(), at, front, dialog)
    }

    private fun window(
        index: Int,
        window: AccessibilityWindowInfo,
        ownPackage: String,
        nodes: MutableMap<List<Int>, AccessibilityNodeInfo>,
    ): PhoneWindow {
        val kind = when (window.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> PhoneWindow.Kind.App
            AccessibilityWindowInfo.TYPE_SYSTEM -> PhoneWindow.Kind.System
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> PhoneWindow.Kind.Keyboard
            else -> PhoneWindow.Kind.Overlay
        }
        val read = kind == PhoneWindow.Kind.App ||
            kind == PhoneWindow.Kind.System ||
            (kind == PhoneWindow.Kind.Overlay && window.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)
        val root = if (!read) null else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID) ?: window.root
        } else {
            window.root
        }
        val pkg = root?.packageName?.toString().orEmpty()
        // Exclude iCode's own overlays (bubble/panel/glow/cursor) while keeping iCode's app windows readable (#59).
        val parsedRoot = if (kind == PhoneWindow.Kind.Overlay && pkg == ownPackage) null else root?.let { node(it, listOf(index), 0, nodes, childIndex = -1) }
        val winBounds = Rect().also(window::getBoundsInScreen).let { PhoneBounds(it.left, it.top, it.right, it.bottom) }.takeUnless { it.empty }
        return PhoneWindow(
            kind = kind,
            app = pkg,
            title = window.title?.toString(),
            active = window.isActive || window.isFocused,
            root = parsedRoot,
            bounds = winBounds,
        )
    }

    private fun node(
        info: AccessibilityNodeInfo,
        path: List<Int>,
        depth: Int,
        nodes: MutableMap<List<Int>, AccessibilityNodeInfo>,
        childIndex: Int,
    ): PhoneNode {
        nodes[path] = info
        val bounds = Rect().also(info::getBoundsInScreen)
        val children = if (depth >= PhoneReading.MAX_DEPTH) emptyList() else (0 until info.childCount).mapNotNull { index ->
            info.getChild(index)?.let { node(it, path + index, depth + 1, nodes, childIndex = index) }
        }
        val actions = info.actionList.orEmpty()
        val actionIds = actions.mapTo(HashSet(actions.size)) { it.id }
        val range = info.rangeInfo
        val progress = range?.takeIf { it.max > it.min }?.let { ((it.current - it.min) / (it.max - it.min)).coerceIn(0f, 1f) }
        val expanded = when {
            AccessibilityNodeInfo.ACTION_COLLAPSE in actionIds -> true
            AccessibilityNodeInfo.ACTION_EXPAND in actionIds -> false
            else -> null
        }
        val className = info.className?.toString().orEmpty()
        val viewId = info.viewIdResourceName
        val extras = info.extras
        val chromeRole = extras?.getCharSequence(EXTRA_CHROME_ROLE)?.toString()?.takeIf { it.isNotBlank() }
        val roleDescription = extras?.getCharSequence(EXTRA_ROLE_DESCRIPTION)?.toString()?.takeIf { it.isNotBlank() }
            ?: chromeRole
        val loading = shown(info, bounds) && PhoneWeb.loads(className, viewId, roleDescription, progress, info.childCount, children.any { it.loading })
        @Suppress("DEPRECATION") // getChecked() is Android 16's; isChecked() is on every version iCode runs on.
        val checked = info.isChecked
        return PhoneNode(
            className = className,
            text = info.text?.toString(),
            description = info.contentDescription?.toString(),
            supplement = AccessibilityNodeInfoCompat.wrap(info).supplementalDescription?.toString(),
            hint = info.hintText?.toString(),
            viewId = viewId,
            roleDescription = roleDescription,
            bounds = PhoneBounds(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = info.isClickable,
            longClickable = info.isLongClickable,
            editable = info.isEditable,
            scrollable = info.isScrollable,
            checkable = info.isCheckable,
            checked = checked,
            selected = info.isSelected,
            enabled = info.isEnabled,
            focusable = info.isFocusable,
            focused = info.isFocused,
            supportsClick = AccessibilityNodeInfo.ACTION_CLICK in actionIds,
            supportsSetText = AccessibilityNodeInfo.ACTION_SET_TEXT in actionIds,
            supportsProgress = AccessibilityAction.ACTION_SET_PROGRESS.id in actionIds,
            progress = progress,
            expanded = expanded,
            loading = loading,
            dialog = PhoneWeb.isDialog(className, chromeRole ?: roleDescription),
            password = info.isPassword,
            visible = info.isVisibleToUser,
            children = children,
            childIndex = childIndex,
        )
    }

    private fun shown(node: AccessibilityNodeInfo, bounds: Rect) = node.isVisibleToUser && bounds.width() > 0 && bounds.height() > 0

    private fun scanLoading(node: AccessibilityNodeInfo?, depth: Int, remaining: IntArray): LoadingBar? {
        if (node == null || depth > MAX_LOADING_SCAN_DEPTH || remaining[0] <= 0) return null
        remaining[0]--
        val bounds = Rect().also(node::getBoundsInScreen)
        val cls = node.className?.toString().orEmpty()
        val vid = node.viewIdResourceName
        val role = node.extras?.getCharSequence(EXTRA_ROLE_DESCRIPTION)?.toString()
            ?: node.extras?.getCharSequence(EXTRA_CHROME_ROLE)?.toString()
        val range = node.rangeInfo
        val progress = range?.takeIf { it.max > it.min }?.let { ((it.current - it.min) / (it.max - it.min)).coerceIn(0f, 1f) }
        if (shown(node, bounds) && PhoneWeb.loads(cls, vid, role, progress, node.childCount, childLoads = false)) return LoadingBar(progress)
        for (i in 0 until node.childCount) {
            if (remaining[0] <= 0) return null
            scanLoading(node.getChild(i), depth + 1, remaining)?.let { return it }
        }
        return null
    }

    /**
     * Skips passive, unfocused system-chrome bars (collapsed StatusBar, NavigationBar, and OEM
     * side-edge strips) before issuing Binder IPC for their root trees. Active/focused system UI
     * (Notification Shade, Quick Settings, Recents, Volume Panel, system dialogs) is always read.
     */
    private fun isPassiveSystemChrome(
        window: AccessibilityWindowInfo,
        displayWidth: Int,
        displayHeight: Int,
        density: Float,
    ): Boolean {
        if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) return false
        if (window.isActive || window.isFocused) return false
        if (displayWidth <= 0 || displayHeight <= 0) return false
        val rect = Rect().also(window::getBoundsInScreen)
        if (rect.isEmpty) return true
        val d = density.coerceAtLeast(1f)
        val isStatusBar = rect.top <= 2 && rect.height() <= (STATUS_BAR_MAX_DP * d)
        val isNavBar = rect.bottom >= displayHeight - 2 && rect.height() <= (NAV_BAR_MAX_DP * d)
        val isEdgeStrip = rect.width() <= (EDGE_STRIP_MAX_DP * d) &&
            (rect.left <= 2 || rect.right >= displayWidth - 2)
        return isStatusBar || isNavBar || isEdgeStrip
    }

    private const val MAX_READ_RETRIES = 1
    private const val MAX_LOADING_SCAN_DEPTH = 20
    private const val MAX_LOADING_SCAN_NODES = 150
    private const val STATUS_BAR_MAX_DP = 56f
    private const val NAV_BAR_MAX_DP = 64f
    private const val EDGE_STRIP_MAX_DP = 24f
    private const val EXTRA_ROLE_DESCRIPTION = "AccessibilityNodeInfo.roleDescription"
    private const val EXTRA_CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"
}
