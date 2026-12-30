package dev.icode.mobile.domain.phone

import dev.icode.mobile.data.phone.PhoneTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The screen as the model reads it (docs/voice-and-phone-control.md), from trees as accessibility reports them. */
class PhoneReadingTest {
    private val box = PhoneBounds(0, 0, 100, 100)

    private fun node(className: String = "android.view.View", text: String? = null, children: List<PhoneNode> = emptyList(), clickable: Boolean = false, block: PhoneNode.() -> PhoneNode = { this }) =
        PhoneNode(className = className, text = text, bounds = box, clickable = clickable, children = children).block()

    private fun app(root: PhoneNode, title: String = "Settings", app: String = "com.android.settings") =
        PhoneWindow(PhoneWindow.Kind.App, app, title, active = true, root = root)

    @Test fun `each element that shows text or acts is numbered in reading order, as the model reads it`() {
        val root = node(children = listOf(
            node("android.widget.ImageButton") { copy(description = "Navigate up", clickable = true) },
            node("android.widget.TextView", "Network & internet"),
            node("android.widget.LinearLayout", clickable = true, children = listOf(
                node("android.widget.TextView", "Wi‑Fi"),
                node("android.widget.TextView", "Connected to Home"),
                node("android.widget.Switch") { copy(checkable = true, checked = true, clickable = true) },
            )),
            node("androidx.recyclerview.widget.RecyclerView") { copy(scrollable = true) },
        ))
        val screen = PhoneReading.screen(7, listOf(app(root)))
        assertEquals(
            """
            Screen 7 · Settings (com.android.settings)
            [1] button "Navigate up" · tap
            [2] text "Network & internet"
            [3] item "Wi‑Fi · Connected to Home" · tap
            [4] switch · on · tap
            [5] list · scroll
            """.trimIndent(),
            PhoneReading.text(screen),
        )
        assertEquals(listOf(0, 2, 2), screen.elements[3].path)
        assertEquals("com.android.settings", screen.elements[3].app)
    }

    @Test fun `a field says its prompt and what it holds, a password never, and the keyboard is noted, not read`() {
        val root = node(children = listOf(
            node("android.widget.EditText", "pizza") { copy(editable = true, hint = "Search", clickable = true, focused = true) },
            node("android.widget.EditText", "hunter2") { copy(editable = true, hint = "Password", password = true) },
            node("android.widget.EditText", "Message") { copy(editable = true, hint = "Message") },
        ))
        val keyboard = PhoneWindow(PhoneWindow.Kind.Keyboard, "com.google.android.inputmethod.latin", null, active = false, root = node(text = "q", clickable = true))
        val screen = PhoneReading.screen(1, listOf(keyboard, app(root, "Messages", "com.google.android.apps.messaging")))
        val text = PhoneReading.text(screen)
        assertTrue(text.contains("The keyboard is open."))
        assertTrue(text.contains("""[1] field "Search" · "pizza" · focused · tap/type"""))
        assertTrue(text.contains("""[2] field "Password" · password · type"""))
        assertFalse(text.contains("hunter2"))
        assertTrue(text.contains("""[3] field "Message" · empty · type"""))
        assertEquals(3, screen.elements.size)
        assertEquals("com.google.android.apps.messaging", screen.app)
    }

    @Test fun `hidden and off-screen views, overlays and what is past the depth guard are left out`() {
        var deep = node(text = "too deep")
        repeat(PhoneReading.MAX_DEPTH + 2) { deep = node(children = listOf(deep)) }
        val root = node(children = listOf(
            node(text = "hidden") { copy(visible = false) },
            node(text = "nowhere") { copy(bounds = PhoneBounds(0, 0, 0, 0)) },
            node(text = "shown"),
            deep,
        ))
        val bubble = PhoneWindow(PhoneWindow.Kind.Overlay, "dev.icode.mobile", "iCode bubble", active = false, root = node(text = "iCode", clickable = true))
        val screen = PhoneReading.screen(2, listOf(bubble, app(root)))
        assertEquals(listOf("shown"), screen.elements.map { it.label })
    }

    @Test fun `a disabled element says so and offers nothing, a button with no words its id, and a screen with none says so`() {
        val root = node(children = listOf(
            node("android.widget.Button", "Send") { copy(clickable = true, enabled = false) },
            node("android.widget.ImageButton") { copy(clickable = true, viewId = "com.whatsapp:id/voice_note_btn") },
        ))
        val screen = PhoneReading.screen(3, listOf(app(root, "WhatsApp", "com.whatsapp")))
        assertEquals("""[1] button "Send" · disabled""", PhoneReading.line(screen.elements[0]))
        assertEquals("""[2] button "voice note btn" · tap""", PhoneReading.line(screen.elements[1]))
        val empty = PhoneReading.screen(4, listOf(app(node())))
        assertTrue(PhoneReading.text(empty).contains("Nothing on it can be read as text."))
    }

    @Test fun `past the most elements the rest are counted, and long labels shortened`() {
        val root = node(children = List(PhoneReading.MAX_ELEMENTS + 5) { node(text = "x".repeat(PhoneReading.MAX_LABEL + 20)) })
        val screen = PhoneReading.screen(5, listOf(app(root)))
        assertEquals(PhoneReading.MAX_ELEMENTS, screen.elements.size)
        assertEquals(5, screen.more)
        assertEquals(PhoneReading.MAX_LABEL, screen.elements.first().label.length)
        assertTrue(PhoneReading.text(screen).endsWith("(5 more elements not listed: scroll, or look at the screen)"))
    }

    @Test fun `scrollable WebView preserves webpage text, non-clickable JS controls, SVG icons, and canvas`() {
        val article = "This is a long readable paragraph of plain webpage text that exceeds one hundred characters so we verify PhoneReading keeps article content readable inside a scrollable WebView."
        val webView = node("android.webkit.WebView", bounds = PhoneBounds(0, 276, 1080, 2436), children = listOf(
            node("android.widget.TextView", "iCode Browser Control Probe") { copy(roleDescription = "heading", bounds = PhoneBounds(48, 339, 1032, 420)) },
            node("android.widget.TextView", article) { copy(bounds = PhoneBounds(48, 440, 1032, 620)) },
            node("android.widget.Button", "Standard Button", clickable = true) { copy(bounds = PhoneBounds(48, 650, 387, 720)) },
            node("android.view.View", clickable = true, children = listOf(
                node("android.widget.TextView", "Standard Link") { copy(bounds = PhoneBounds(408, 650, 702, 720)) },
            )) { copy(description = "Standard Link", roleDescription = "link", bounds = PhoneBounds(408, 650, 702, 720)) },
            node("android.widget.TextView", "Div Onclick Only") { copy(viewId = "div-onclick", bounds = PhoneBounds(48, 760, 468, 840)) },
            node("android.widget.TextView", "Div Pointerdown Only") { copy(viewId = "div-pointer", bounds = PhoneBounds(48, 860, 582, 940)) },
            node("android.view.View", children = listOf(
                node("android.widget.Image") { copy(bounds = PhoneBounds(636, 870, 699, 933)) },
            )) { copy(viewId = "svg-icon", bounds = PhoneBounds(603, 860, 732, 940)) },
            node("android.widget.Image") { copy(viewId = "canvas-btn", bounds = PhoneBounds(48, 980, 474, 1120)) },
            node("android.widget.SeekBar") { copy(clickable = true, supportsProgress = true, progress = 0.5f, bounds = PhoneBounds(147, 1150, 534, 1200)) },
        )) { copy(scrollable = true) }

        val screen = PhoneReading.screen(
            id = 10,
            windows = listOf(app(webView, "Chrome: Probe", "com.android.chrome")),
            display = PhoneBounds(0, 0, 1080, 2436),
            ownPackage = "dev.icode.mobile",
        )
        val out = PhoneReading.text(screen)
        assertTrue(screen.web)
        assertTrue(out.contains("""heading "iCode Browser Control Probe""""))
        assertTrue(out.contains(article))
        assertTrue(out.contains("""link "Standard Link" · tap"""))
        assertTrue(out.contains("""text "Div Onclick Only""""))
        assertTrue(out.contains("""text "Div Pointerdown Only""""))
        assertTrue(out.contains(""""svg icon""""))
        assertTrue(out.contains("""image "canvas btn""""))
        assertTrue(out.contains("""slider · 50% · tap/slide"""))
        // Unlabelled child Image under svg-icon must not produce a duplicate empty image row.
        assertEquals(1, screen.elements.count { it.label == "svg icon" })
        assertEquals(0, screen.elements.count { it.role == "image" && it.label.isEmpty() })
        assertTrue(screen.elements.all { it.inWeb })
    }

    @Test fun `iCode's own page is never waited for, whatever bar it shows`() {
        val page = node("android.view.View", children = listOf(node("android.widget.ProgressBar") { copy(loading = true, bounds = PhoneBounds(700, 2300, 748, 2348)) })) { copy(bounds = PhoneBounds(0, 0, 1080, 2436)) }
        fun loads(app: String) = PhoneReading.screen(1, listOf(app(page, "Page", app)), PhoneBounds(0, 0, 1080, 2436), ownPackage = "dev.icode.mobile").loading
        assertFalse("the ring of the context used", loads("dev.icode.mobile"))
        assertTrue(loads("com.android.chrome"))
    }

    @Test fun `nested scrollable containers clip overflowing children, and loading state plus app popups surface`() {
        val innerScroll = node("android.view.View", children = listOf(
            node("android.widget.TextView", "Visible Line") { copy(bounds = PhoneBounds(75, 1850, 1005, 1920)) },
            node("android.widget.TextView", "Clipped Overflow Line") { copy(bounds = PhoneBounds(75, 2202, 1005, 2271)) },
        )) { copy(scrollable = true, bounds = PhoneBounds(48, 1779, 1032, 2166)) }
        val chromeRoot = node("android.widget.FrameLayout", children = listOf(
            node("android.widget.ProgressBar") { copy(loading = true, bounds = PhoneBounds(0, 276, 540, 282)) },
            node("android.webkit.WebView", children = listOf(innerScroll)) { copy(scrollable = true, bounds = PhoneBounds(0, 276, 1080, 2436)) },
        )) { copy(bounds = PhoneBounds(0, 0, 1080, 2436)) }
        val appPopup = PhoneWindow(
            kind = PhoneWindow.Kind.Overlay,
            app = "com.android.chrome",
            title = null,
            active = false,
            root = node("android.widget.TextView", "Popup Menu Item", clickable = true) { copy(bounds = PhoneBounds(600, 300, 1000, 400)) },
        )
        val ownOverlay = PhoneWindow(
            kind = PhoneWindow.Kind.Overlay,
            app = "dev.icode.mobile",
            title = "iCode bubble",
            active = false,
            root = node("android.widget.Button", "iCode", clickable = true) { copy(bounds = PhoneBounds(461, 2250, 617, 2406)) },
        )

        val screen = PhoneReading.screen(
            id = 11,
            windows = listOf(ownOverlay, appPopup, app(chromeRoot, "Chrome", "com.android.chrome")),
            display = PhoneBounds(0, 0, 1080, 2436),
            ownPackage = "dev.icode.mobile",
        )
        val labels = screen.elements.map { it.label }
        assertTrue(screen.loading)
        assertTrue(PhoneReading.text(screen).contains("The page is still loading."))
        assertTrue("Visible Line" in labels)
        assertFalse("Clipped Overflow Line" in labels)
        assertTrue("Popup Menu Item" in labels)
        assertFalse("iCode" in labels)
        assertEquals("Popup Menu Item", screen.elementAt(700, 350)?.label)
        assertTrue(PhoneWeb.changed(screen, screen.copy(loading = false)))
        assertFalse(PhoneWeb.changed(screen, screen.copy(id = 12)))
    }

    @Test fun `zero-height web portal roots like GitHub Primer expose visible popup menu items`() {
        val menuItem1 = node("android.view.MenuItem", clickable = true, bounds = PhoneBounds(70, 1150, 962, 1244), children = listOf(
            node("android.widget.TextView", "Setup / runtime install", bounds = PhoneBounds(164, 1168, 939, 1226)),
        )) { copy(viewId = "_r_83_") }
        val menuItem2 = node("android.view.MenuItem", clickable = true, bounds = PhoneBounds(70, 1620, 962, 1714), children = listOf(
            node("android.widget.TextView", "AI assistant", bounds = PhoneBounds(164, 1637, 939, 1696)),
        )) { copy(viewId = "_r_88_") }
        // Exact GitHub bug_report.yml structure: zero-height portal root (and even visible=false) wrapping visible popup menu.
        val portalRoot = node("android.view.View", bounds = PhoneBounds(0, 276, 1056, 276), children = listOf(
            node("android.view.View", bounds = PhoneBounds(46, 1127, 986, 1925), children = listOf(menuItem1, menuItem2)),
        )) { copy(viewId = "__primerPortalRoot__", visible = false) }
        val webView = node("android.webkit.WebView", bounds = PhoneBounds(0, 276, 1080, 2436), children = listOf(portalRoot)) { copy(scrollable = true) }

        val screen = PhoneReading.screen(
            id = 20,
            windows = listOf(app(webView, "New Issue", "com.android.chrome")),
            display = PhoneBounds(0, 0, 1080, 2436),
        )
        val labels = screen.elements.map { it.label }
        assertTrue("Expected Setup / runtime install in $labels", "Setup / runtime install" in labels)
        assertTrue("Expected AI assistant in $labels", "AI assistant" in labels)
        val aiItem = screen.elements.first { it.label == "AI assistant" }
        assertEquals("menu item", aiItem.role)
        assertTrue(PhoneAbility.Tap in aiItem.abilities)
    }

    @Test fun `active popup window is read before huge background page and preserves original window index in path`() {
        val hugePage = node("android.widget.FrameLayout", bounds = PhoneBounds(0, 0, 1080, 2436), children =
            List(PhoneReading.MAX_ELEMENTS + 10) { i -> node("android.widget.TextView", "Background $i", bounds = PhoneBounds(0, 100, 500, 140)) },
        )
        val popupDialog = node("android.widget.ListView", bounds = PhoneBounds(80, 600, 1000, 1400), children = listOf(
            node("android.widget.CheckedTextView", "Option Beta", clickable = true, bounds = PhoneBounds(100, 700, 980, 820)) { copy(checkable = true) },
        ))
        val windows = listOf(
            PhoneWindow(PhoneWindow.Kind.App, "com.android.chrome", "Chrome", active = false, root = hugePage),
            PhoneWindow(PhoneWindow.Kind.App, "com.android.chrome", "Choose option", active = true, root = popupDialog),
        )

        val screen = PhoneReading.screen(id = 21, windows = windows, display = PhoneBounds(0, 0, 1080, 2436))
        val optionBeta = screen.elements.firstOrNull { it.label == "Option Beta" }
        assertTrue("Active popup option must not be truncated behind background page", optionBeta != null)
        // Must keep window index 1 (original position in windows list) so PhoneTree.nodes lookup resolves it!
        assertEquals(1, optionBeta!!.path.first())
    }

    @Test fun `childIndex preserves original path when earlier siblings were null`() {
        val target = node("android.widget.Button", "Submit", clickable = true, bounds = box) { copy(childIndex = 3) }
        val root = node(children = listOf(target))
        val screen = PhoneReading.screen(id = 30, windows = listOf(app(root)))
        assertEquals(listOf(0, 3), screen.elements.single().path)
    }

    @Test fun `active System window becomes front and higher-layer window occludes covered elements`() {
        val appBehind = PhoneWindow(
            kind = PhoneWindow.Kind.App,
            app = "com.example.app",
            title = "App",
            active = false,
            root = node("android.widget.FrameLayout", bounds = PhoneBounds(0, 0, 1080, 2400), children = listOf(
                node("android.widget.Button", "Covered", clickable = true, bounds = PhoneBounds(200, 300, 600, 420)),
                node("android.widget.Button", "Uncovered", clickable = true, bounds = PhoneBounds(200, 1900, 600, 2020)),
            )),
            bounds = PhoneBounds(0, 0, 1080, 2400),
        )
        val shade = PhoneWindow(
            kind = PhoneWindow.Kind.System,
            app = "com.android.systemui",
            title = "Notification shade",
            active = true,
            root = node("android.widget.TextView", "Shade Header", bounds = PhoneBounds(0, 0, 1080, 1200)),
            bounds = PhoneBounds(0, 0, 1080, 1200),
        )
        val screen = PhoneReading.screen(id = 31, windows = listOf(shade, appBehind))
        assertEquals("com.android.systemui", screen.app)
        val labels = screen.elements.map { it.label }
        assertTrue("Shade Header" in labels)
        assertTrue("Uncovered" in labels)
        assertFalse("Covered" in labels)
    }

    @Test fun `invisible zero-bounds scrollable portal wrapper still exposes visible children`() {
        val portal = node("android.view.View", bounds = PhoneBounds(0, 0, 0, 0), children = listOf(
            node("android.widget.Button", "Portal Action", clickable = true, bounds = PhoneBounds(40, 200, 400, 320)),
        )) { copy(scrollable = true, visible = false) }
        val screen = PhoneReading.screen(id = 32, windows = listOf(app(portal)), display = PhoneBounds(0, 0, 1080, 2400))
        assertEquals(listOf("Portal Action"), screen.elements.map { it.label })
    }

    @Test fun `PhoneTree shouldRetryRead triggers on window or snapshot change up to one retry`() {
        assertFalse(PhoneTree.shouldRetryRead(wBefore = 1L, wAfter = 1L, vBefore = 10L, vAfter = 10L, attempt = 0))
        assertTrue(PhoneTree.shouldRetryRead(wBefore = 1L, wAfter = 2L, vBefore = 10L, vAfter = 10L, attempt = 0))
        assertTrue(PhoneTree.shouldRetryRead(wBefore = 1L, wAfter = 1L, vBefore = 10L, vAfter = 11L, attempt = 0))
        assertFalse(PhoneTree.shouldRetryRead(wBefore = 1L, wAfter = 2L, vBefore = 10L, vAfter = 11L, attempt = 1))
    }

    private fun node(
        className: String = "android.view.View",
        text: String? = null,
        bounds: PhoneBounds,
        children: List<PhoneNode> = emptyList(),
        clickable: Boolean = false,
        block: PhoneNode.() -> PhoneNode = { this },
    ) = PhoneNode(className = className, text = text, bounds = bounds, clickable = clickable, children = children).block()
}
