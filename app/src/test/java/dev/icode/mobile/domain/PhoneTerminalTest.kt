package dev.icode.mobile.domain

import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneNode
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneTerminal
import dev.icode.mobile.domain.phone.PhoneWeb
import dev.icode.mobile.domain.phone.PhoneWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTerminalTest {
    private val canvasBounds = PhoneBounds(0, 108, 1080, 1238)

    @Test fun `Termux terminal view is classified as a typable terminal with tail transcript`() {
        val banner = "Welcome to Termux\n\nDocs: https://doc.termux.com\n" +
            "Working with packages: pkg install <pkg>\n".repeat(8) +
            "~ $ echo hello\nhello\n~ $\n\n\n"
        val node = PhoneNode(
            className = "android.view.View",
            viewId = "com.termux:id/terminal_view",
            description = banner,
            bounds = canvasBounds,
            longClickable = true,
            focusable = true,
            focused = true,
        )
        val screen = PhoneReading.screen(
            id = 1,
            windows = listOf(PhoneWindow(PhoneWindow.Kind.App, "com.termux", "Termux", active = true, root = node)),
        )
        val element = screen.elements.single()
        assertEquals("terminal", element.role)
        assertTrue(element.terminal)
        assertTrue(PhoneAbility.Type in element.abilities)
        assertTrue(PhoneAbility.Hold in element.abilities)
        assertTrue(element.label.endsWith("echo hello | hello | ~ $"))
        assertTrue(element.label.startsWith("…"))

        // Updating the bottom command output mutates the screen fingerprint so change detection fires.
        val after = PhoneReading.screen(
            id = 2,
            windows = listOf(
                PhoneWindow(
                    PhoneWindow.Kind.App,
                    "com.termux",
                    "Termux",
                    active = true,
                    root = node.copy(description = banner + "ls\nfile.txt\n~ $"),
                ),
            ),
        )
        assertTrue(PhoneWeb.changed(screen, after))
    }

    @Test fun `obfuscated MT Manager terminal view is detected via title or prompt tail`() {
        val mtNode = PhoneNode(
            className = "android.view.View",
            viewId = "bin.mt.plus.canary:id/MT_Protector",
            description = ":/storage/emulated/0 $\n\n\n",
            bounds = canvasBounds,
            focusable = true,
            focused = false,
        )
        assertTrue(PhoneTerminal.isTerminalNode(mtNode, "bin.mt.plus.canary", "Terminal Simulator"))
        assertTrue(PhoneTerminal.isTerminalNode(mtNode, "bin.mt.plus.canary", windowTitle = null))

        val screen = PhoneReading.screen(
            id = 1,
            windows = listOf(PhoneWindow(PhoneWindow.Kind.App, "bin.mt.plus.canary", "Terminal Simulator", active = true, root = mtNode)),
        )
        val el = screen.elements.single()
        assertEquals("terminal", el.role)
        assertTrue(el.terminal)
        assertTrue(PhoneAbility.Type in el.abilities)
        assertEquals(":/storage/emulated/0 $", el.label)
    }

    @Test fun `standard EditText, WebView, and non-focusable views are never classified as terminals`() {
        val editText = PhoneNode(className = "android.widget.EditText", editable = true, focusable = true, bounds = canvasBounds)
        val webView = PhoneNode(className = "android.webkit.WebView", focusable = true, bounds = canvasBounds)
        val nonFocusable = PhoneNode(className = "android.view.View", description = "Price: 5$\nline 2", focusable = false, bounds = canvasBounds)
        assertFalse(PhoneTerminal.isTerminalNode(editText, "com.termux", "Termux"))
        assertFalse(PhoneTerminal.isTerminalNode(webView, "com.android.chrome", "Terminal"))
        assertFalse(PhoneTerminal.isTerminalNode(nonFocusable, "com.example.shop", "Cart"))
    }

    @Test fun `secret prompts and multiline splitting are handled cleanly`() {
        assertTrue(PhoneTerminal.looksLikeSecretPrompt("~ $ sudo apt update\n[sudo] password for user: "))
        assertTrue(PhoneTerminal.looksLikeSecretPrompt("Enter passphrase: "))
        assertFalse(PhoneTerminal.looksLikeSecretPrompt("~ $ echo hello\nhello\n~ $"))
        assertEquals(listOf("cd /tmp", "ls -la"), PhoneTerminal.splitLines("cd /tmp\r\nls -la"))
    }

    @Test fun `TUI terminal screen without shell prompt is detected and preserves multi-line output`() {
        val opencodeOutput = buildString {
            repeat(6) { appendLine() }
            appendLine("opencode")
            appendLine("""Ask anything... "Fix a TODO in the codebase"""")
            appendLine("Build · Big Pickle OpenCode")
            appendLine("~   shift+tab agents  ctrl+p commands")
            repeat(12) { appendLine("installing step $it: downloading artifact $it from registry...") }
        }
        val root = PhoneNode(
            className = "android.widget.FrameLayout",
            bounds = PhoneBounds(0, 0, 1080, 2436),
            children = listOf(
                PhoneNode(className = "android.widget.TextView", text = "Terminal", bounds = PhoneBounds(156, 165, 319, 220)),
                PhoneNode(
                    className = "android.view.View",
                    description = opencodeOutput,
                    bounds = PhoneBounds(36, 399, 1044, 2292),
                    focusable = true,
                    focused = true,
                    longClickable = true,
                ),
            ),
        )
        val screen = PhoneReading.screen(
            id = 1,
            windows = listOf(PhoneWindow(PhoneWindow.Kind.App, "dev.icode.mobile.debug", "iCode", active = true, root = root)),
        )
        val terminal = screen.elements.firstOrNull { it.terminal }
        assertTrue("Expected terminal element to be detected via Terminal header cue", terminal != null)
        assertFalse(screen.hasOpaqueTerminal)
        assertTrue(terminal!!.terminalOutput.contains("Build · Big Pickle OpenCode"))
        assertTrue(terminal.terminalOutput.contains("installing step 11"))
        val rendered = PhoneReading.text(screen)
        assertTrue("Expected indented multi-line terminal block:\n$rendered", rendered.contains("  | opencode"))
        assertTrue(rendered.contains("  | installing step 11: downloading artifact 11 from registry..."))
    }

    @Test fun `canvas terminal with empty accessibility text is flagged as opaque`() {
        val emptyTerminal = PhoneNode(
            className = "com.termux.view.TerminalView",
            description = "",
            bounds = canvasBounds,
            focusable = true,
            focused = true,
        )
        val screen = PhoneReading.screen(
            id = 1,
            windows = listOf(PhoneWindow(PhoneWindow.Kind.App, "com.sonelli.juicessh", "JuiceSSH", active = true, root = emptyTerminal)),
        )
        assertTrue(screen.hasTerminal)
        assertTrue(screen.hasOpaqueTerminal)
    }

    @Test fun `SurfaceView and TYPE_NULL canvas terminal detection plus safe ASCII check`() {
        val surface = PhoneNode(
            className = "android.view.SurfaceView",
            bounds = canvasBounds,
            focusable = true,
            clickable = false,
        )
        assertFalse(PhoneTerminal.isTerminalNode(surface, "com.example.ssh"))
        assertTrue(PhoneTerminal.isTerminalNode(surface, "com.example.ssh", imeNullInputType = true))
        assertTrue(dev.icode.mobile.data.phone.PhoneTerminalTyping.isAsciiLines("echo\thi\nls"))
        assertFalse(dev.icode.mobile.data.phone.PhoneTerminalTyping.isAsciiLines("printf %s hi"))
    }
}
