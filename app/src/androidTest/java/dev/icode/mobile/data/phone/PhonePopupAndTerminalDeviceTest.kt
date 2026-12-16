package dev.icode.mobile.data.phone

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import dev.icode.mobile.R
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.ui.terminal.installTerminalAccessibility
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live on-device verification for Issue #55 (canvas terminal output reading) and Issue #56
 * (zero-height web portal dropdowns like GitHub Primer, native `<select>`, and native `<input type="date">` pickers).
 */
@RunWith(AndroidJUnit4::class)
class PhonePopupAndTerminalDeviceTest {
    private var server: ServerSocket? = null

    @Before
    fun startServer() {
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = socket
        Thread {
            val body = POPUP_PROBE_HTML.toByteArray(StandardCharsets.UTF_8)
            val response = (
                "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                ).toByteArray(StandardCharsets.UTF_8) + body
            while (!socket.isClosed) {
                runCatching {
                    socket.accept().use { client ->
                        client.soTimeout = 1000
                        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        client.getOutputStream().write(response)
                        client.getOutputStream().flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    @After
    fun stopServer() {
        runCatching { server?.close() }
        server = null
    }

    @Test
    fun zeroHeightPortalDropdownNativeSelectAndDatePickerWorkInChrome(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Chrome must be installed", runCatching { context.packageManager.getPackageInfo(CHROME, 0) }.isSuccess)

        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)
        val url = "http://127.0.0.1:${checkNotNull(server).localPort}/popups"

        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(CHROME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            control.waitFor(3)

            // 1. Exact GitHub Primer pattern: 0-height portal root wrapping fixed menu items.
            var screen = control.screen()
            val portalBtn = screen.elements.firstOrNull { it.label.contains("Choose Area") }
            assertNotNull("Portal trigger missing:\n${PhoneReading.text(screen)}", portalBtn)
            control.act(portalBtn!!.number, PhoneAct.Tap())
            screen = control.screen()
            Log.i(TAG, "PORTAL OPEN:\n${PhoneReading.text(screen)}")
            val aiOption = screen.elements.firstOrNull { it.label == "AI assistant" }
            assertNotNull("Zero-height portal option 'AI assistant' missing:\n${PhoneReading.text(screen)}", aiOption)
            control.act(aiOption!!.number, PhoneAct.Tap())
            screen = control.screen()
            assertTrue("Portal selection did not fire:\n${PhoneReading.text(screen)}", screen.elements.any { it.label.contains("portal:ai-assistant") })

            // 2. Native <select> popup window.
            val selectEl = screen.elements.firstOrNull { it.label == "Option Alpha" }
            assertNotNull("Native <select> missing", selectEl)
            control.act(selectEl!!.number, PhoneAct.Tap())
            screen = control.screen()
            Log.i(TAG, "NATIVE SELECT OPEN:\n${PhoneReading.text(screen)}")
            val betaOption = screen.elements.firstOrNull { it.label == "Option Beta" }
            assertNotNull("Native <select> Option Beta missing:\n${PhoneReading.text(screen)}", betaOption)
            control.act(betaOption!!.number, PhoneAct.Tap())
            screen = control.screen()
            assertTrue("Native select did not fire", screen.elements.any { it.label.contains("select:beta") })

            // 3. Native <input type="date"> system picker dialog.
            val dateInput = screen.elements.firstOrNull { it.label.contains("Release date") || it.label.contains("2026") }
            assertNotNull("Date input missing:\n${PhoneReading.text(screen)}", dateInput)
            control.act(dateInput!!.number, PhoneAct.Tap())
            screen = control.screen()
            Log.i(TAG, "DATE PICKER OPEN:\n${PhoneReading.text(screen)}")
            val cancelBtn = screen.elements.firstOrNull { it.label.equals("Cancel", ignoreCase = true) }
            assertNotNull("Native date picker dialog Cancel button missing:\n${PhoneReading.text(screen)}", cancelBtn)
            control.act(cancelBtn!!.number, PhoneAct.Tap())
        } finally {
            runCatching { control.key(PhoneKey.Home) }
        }
    }

    @Test
    fun termuxOutputsReadableMultiLineTranscriptOnPhoneScreen(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Termux must be installed", runCatching { context.packageManager.getPackageInfo(TERMUX, 0) }.isSuccess)

        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)
        try {
            val launch = context.packageManager.getLaunchIntentForPackage(TERMUX)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            assumeTrue("Termux launch intent missing", launch != null)
            context.startActivity(launch!!)
            control.waitFor(2)

            var screen = control.screen()
            val terminal = screen.elements.firstOrNull { it.terminal }
            assertNotNull("Termux terminal element missing:\n${PhoneReading.text(screen)}", terminal)
            assertFalse("Termux should expose readable output", screen.hasOpaqueTerminal)

            val marker = "ISSUE55_LIVE_OK"
            control.act(terminal!!.number, PhoneAct.Type("echo $marker", replace = true, submit = true))
            control.waitFor(1)
            screen = control.screen()
            val rendered = PhoneReading.text(screen)
            Log.i(TAG, "TERMUX SCREEN:\n$rendered")
            assertTrue("Expected live command output '$marker' in phone_screen:\n$rendered", rendered.contains(marker))
        } finally {
            runCatching { control.key(PhoneKey.Home) }
        }
    }

    @Test
    fun icodeTerminalViewExposesIdClassNameAndLiveBufferToAccessibility() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        lateinit var info: AccessibilityNodeInfo
        instrumentation.runOnMainSync {
            val view = TerminalView(context, null)
            installTerminalAccessibility(view)
            assertEquals(R.id.terminal_view, view.id)
            val client = object : TerminalSessionClient {
                override fun onTextChanged(changedSession: TerminalSession) = Unit
                override fun onTitleChanged(changedSession: TerminalSession) = Unit
                override fun onSessionFinished(finishedSession: TerminalSession) = Unit
                override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
                override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
                override fun onBell(session: TerminalSession) = Unit
                override fun onColorsChanged(session: TerminalSession) = Unit
                override fun onTerminalCursorStateChange(state: Boolean) = Unit
                override fun getTerminalCursorStyle(): Int = 0
                override fun logError(tag: String?, message: String?) = Unit
                override fun logWarn(tag: String?, message: String?) = Unit
                override fun logInfo(tag: String?, message: String?) = Unit
                override fun logDebug(tag: String?, message: String?) = Unit
                override fun logVerbose(tag: String?, message: String?) = Unit
                override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = Unit
                override fun logStackTrace(tag: String?, e: Exception?) = Unit
            }
            val sample = "opencode v1.0\r\nAsk anything... \"Fix a TODO\"\r\n".toByteArray()
            val session = TerminalSession.replay(sample, 200, client)
            session.initializeEmulator(80, 24, 10, 20)
            view.attachSession(session)
            view.mEmulator = session.emulator
            info = view.createAccessibilityNodeInfo()
        }
        assertEquals(TerminalView::class.java.name, info.className?.toString())
        val desc = info.contentDescription?.toString().orEmpty()
        assertTrue("Expected live terminal buffer in contentDescription, got: $desc", desc.contains("opencode v1.0"))
        assertTrue("Expected second line in contentDescription, got: $desc", desc.contains("Fix a TODO"))
    }

    private companion object {
        const val TAG = "PhonePopupTerminalTest"
        const val CHROME = "com.android.chrome"
        const val TERMUX = "com.termux"

        val POPUP_PROBE_HTML = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>iCode Popup Probe</title>
              <style>
                body { font-family: sans-serif; margin: 16px; }
                #log { font-family: monospace; background: #111; color: #0f0; padding: 8px; margin-bottom: 12px; }
                .row { margin: 14px 0; }
                #__primerPortalRoot__ { position: absolute; top: 0; left: 0; width: 100%; height: 0; overflow: visible; }
                #portal-menu { position: fixed; top: 180px; left: 24px; right: 24px; background: #222; color: #fff; border: 1px solid #555; border-radius: 8px; padding: 8px; display: none; }
                #portal-menu.open { display: block; }
                .mi { padding: 12px; border-bottom: 1px solid #444; }
              </style>
            </head>
            <body>
              <div id="log">status: ready</div>
              <div class="row">
                <button id="portal-btn" aria-haspopup="menu" aria-expanded="false" onclick="togglePortal()">Choose Area</button>
              </div>
              <div class="row">
                <select id="native-select" onchange="hit('select:' + this.value)">
                  <option value="alpha">Option Alpha</option>
                  <option value="beta">Option Beta</option>
                  <option value="gamma">Option Gamma</option>
                </select>
              </div>
              <div class="row">
                <label for="date-in">Release date</label>
                <input id="date-in" type="date" aria-label="Release date" value="2026-12-16" />
              </div>
              <div id="__primerPortalRoot__">
                <div id="portal-menu" role="menu">
                  <div class="mi" role="menuitem" tabindex="0" onclick="pickPortal('setup')">Setup / runtime install</div>
                  <div class="mi" role="menuitem" tabindex="0" onclick="pickPortal('ai-assistant')">AI assistant</div>
                  <div class="mi" role="menuitem" tabindex="0" onclick="pickPortal('other')">Other</div>
                </div>
              </div>
              <script>
                function hit(msg) { document.getElementById('log').textContent = 'last-event: ' + msg; }
                function togglePortal() {
                  const m = document.getElementById('portal-menu');
                  const b = document.getElementById('portal-btn');
                  const open = m.classList.toggle('open');
                  b.setAttribute('aria-expanded', String(open));
                }
                function pickPortal(v) {
                  document.getElementById('portal-menu').classList.remove('open');
                  document.getElementById('portal-btn').setAttribute('aria-expanded', 'false');
                  hit('portal:' + v);
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
