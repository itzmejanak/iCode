package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.MainActivity
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneRefusals
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live on-device verification for phone control issues #59 (operating iCode's own app windows),
 * #58 (IME typing without doubled text or dropped characters), and #60 (suppressing the soft keyboard
 * during hands-off automation while preserving IME text delivery and restoring SHOW_MODE_AUTO).
 */
@RunWith(AndroidJUnit4::class)
class PhoneOwnAppAndInputDeviceTest {
    private var server: ServerSocket? = null

    @After
    fun tearDown() {
        runCatching { server?.close() }
        server = null
    }

    @Test
    fun canReadAndOperateOwnAppWindowWhileExcludingOverlays(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)

        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        var screen = control.screen(settle = true)
        repeat(6) {
            if (screen.app == context.packageName && screen.elements.any { it.abilities.isNotEmpty() }) return@repeat
            control.waitFor(1)
            screen = control.screen(settle = true)
        }
        Log.i(TAG, "iCode foreground screen:\n${PhoneReading.text(screen)}")

        assertEquals("Foreground app must be iCode itself", context.packageName, screen.app)
        assertTrue(
            "iCode's own foreground UI must expose readable elements (#59), got: ${PhoneReading.text(screen)}",
            screen.elements.isNotEmpty(),
        )
        assertFalse(
            "Screen text must not say nothing can be read as text",
            PhoneReading.text(screen).contains("Nothing on it can be read as text"),
        )
        val peeked = control.peekScreen()
        assertNotNull("peekScreen must also return iCode's foreground screen (#59)", peeked)
        assertEquals(context.packageName, peeked?.app)

        val tappable = screen.elements.firstOrNull {
            it.abilities.isNotEmpty() && PhoneRefusals.refusal(screen, it, context.packageName) == null
        }
        assertNotNull("Expected at least one operable element inside iCode UI", tappable)
        assertNull(PhoneRefusals.refusal(screen, tappable, context.packageName))
        val done = control.act(checkNotNull(tappable).number, PhoneAct.Tap())
        Log.i(TAG, "Tapped own iCode element [${tappable.number}] \"${tappable.label}\": $done")
        assertTrue(done.startsWith("Tapped"))
    }

    @Test
    fun canReadAndTypeIntoIcodeOwnTerminalTabWithoutKeyboardPopup(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)

        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        var screen = control.screen(settle = true)
        repeat(6) {
            if (screen.app == context.packageName && (screen.elements.any { it.terminal } || screen.elements.any { it.label.contains("Workspaces") })) {
                return@repeat
            }
            control.waitFor(1)
            screen = control.screen(settle = true)
        }
        if (screen.elements.none { it.terminal }) {
            val terminalBtn = screen.elements.firstOrNull { it.label.equals("Terminal", ignoreCase = true) && it.abilities.isNotEmpty() }
                ?: screen.elements.filter { it.abilities.isNotEmpty() && it.bounds.top > (screen.displayHeight * 0.85f).toInt() }
                    .sortedBy { it.bounds.left }
                    .getOrNull(1)
            assertNotNull("Expected Terminal bottom-bar button on Home screen:\n${PhoneReading.text(screen)}", terminalBtn)
            control.act(checkNotNull(terminalBtn).number, PhoneAct.Tap())
            control.waitFor(2)
            screen = control.screen(settle = true)
        }
        Log.i(TAG, "iCode live Terminal tab screen:\n${PhoneReading.text(screen)}")

        val termEl = screen.elements.firstOrNull { it.terminal }
        assertNotNull("iCode's own Terminal tab must expose a readable terminal element (#55/#57/#59):\n${PhoneReading.text(screen)}", termEl)

        checkNotNull(service).setTurnKeyboardSuppressed(true)
        try {
            control.act(checkNotNull(termEl).number, PhoneAct.Type(text = "echo ICODE_OK", replace = false, submit = true))
            control.waitFor(1)
            val after = control.screen(settle = true)
            Log.i(TAG, "After typing into iCode own Terminal:\n${PhoneReading.text(after)}")
            assertFalse("Keyboard must stay suppressed while typing into iCode's own Terminal (#60)", after.keyboard)
            assertTrue(
                "Terminal output must show ICODE_OK after typing into iCode's own Terminal (#58/#59)",
                PhoneReading.text(after).contains("ICODE_OK"),
            )
        } finally {
            service.setTurnKeyboardSuppressed(false)
        }
    }

    @Test
    fun imeTypingDeliversExactTextWithoutDoublingOrKeyboardPopup(): Unit = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Chrome must be installed", runCatching { context.packageManager.getPackageInfo(CHROME, 0) }.isSuccess)

        val url = startProbeServer()
        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)

        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(CHROME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var screen = control.screen(settle = true)
        repeat(8) {
            if (screen.elements.any { it.label.contains("OUT_PLAIN=", ignoreCase = true) } &&
                screen.elements.any { it.role == "field" && it.label.contains("plain", ignoreCase = true) }
            ) return@repeat
            control.waitFor(1)
            screen = control.screen(settle = true)
        }
        Log.i(TAG, "Chrome input probe screen:\n${PhoneReading.text(screen)}")

        // Suppress keyboard across the simulated hands-off turn (#60) and verify IME still delivers exact text (#58).
        checkNotNull(service).setTurnKeyboardSuppressed(true)
        try {
            // 1. Standard <input> replace + append (tests no doubled text, no dropped first char).
            val plainField = screen.elements.firstOrNull { it.role == "field" && (it.label.contains("plain", ignoreCase = true) || it.label.contains("Plain", ignoreCase = true)) }
            assertNotNull("Plain input field must be visible:\n${PhoneReading.text(screen)}", plainField)
            control.act(checkNotNull(plainField).number, PhoneAct.Type(text = "Alpha123", replace = true, submit = false))
            screen = control.screen(settle = true)
            assertFalse("Soft keyboard must stay hidden during automated typing (#60)", screen.keyboard)

            // 2. Multiline <textarea> forces the AccessibilityService.InputMethod commitLines path (#58).
            val areaField = screen.elements.firstOrNull { it.role == "field" && (it.label.contains("area", ignoreCase = true) || it.label.contains("Multi", ignoreCase = true)) }
            assertNotNull("Multi line field must be visible:\n${PhoneReading.text(screen)}", areaField)
            control.act(checkNotNull(areaField).number, PhoneAct.Type(text = "FirstLine\nSecondLine", replace = true, submit = false))
            screen = control.screen(settle = true)
            assertFalse("Soft keyboard must stay hidden after IME multiline typing (#60)", screen.keyboard)

            // 3. contenteditable div (pure IME path, replace existing "OldVal" -> "CleanText", then append "!").
            val richField = screen.elements.firstOrNull { it.role == "field" && (it.label.contains("rich", ignoreCase = true) || it.label.contains("Rich", ignoreCase = true)) }
            assertNotNull("Rich editor must be visible:\n${PhoneReading.text(screen)}", richField)
            control.act(checkNotNull(richField).number, PhoneAct.Type(text = "CleanText", replace = true, submit = false))
            screen = control.screen(settle = true)
            assertFalse("Soft keyboard must stay hidden after contenteditable IME typing (#60)", screen.keyboard)
            val richAgain = screen.elements.firstOrNull { it.role == "field" && (it.label.contains("rich", ignoreCase = true) || it.label.contains("CleanText", ignoreCase = true)) }
            assertNotNull("Rich editor must remain visible for append check", richAgain)
            control.act(checkNotNull(richAgain).number, PhoneAct.Type(text = "+End", replace = false, submit = false))
            screen = control.screen(settle = true)
            assertFalse("Soft keyboard must stay hidden after append typing (#60)", screen.keyboard)

            val summary = PhoneReading.text(screen)
            Log.i(TAG, "After IME typing screen:\n$summary")
            assertTrue("Expected exact Plain=Alpha123 (no drop/double), got:\n$summary", summary.contains("OUT_PLAIN=Alpha123|"))
            assertTrue(
                "Expected exact Multi=FirstLine/SecondLine (no drop/double), got:\n$summary",
                summary.contains("OUT_AREA=FirstLine/SecondLine|"),
            )
            assertTrue("Expected exact Rich=CleanText+End (no drop/double), got:\n$summary", summary.contains("OUT_RICH=CleanText+End|"))
            assertFalse("Plain text must NOT be doubled", summary.contains("Alpha123Alpha123"))
            assertFalse("Rich text must NOT be doubled", summary.contains("CleanTextCleanText"))
        } finally {
            service.setTurnKeyboardSuppressed(false)
        }

        // Verify keyboard show mode is unconditionally restored to AUTO after hands-off turn ends (#60).
        val restoredMode = withContext(Dispatchers.Main) { service.softKeyboardController.showMode }
        Log.i(TAG, "Restored softKeyboardController.showMode=$restoredMode (expected=${AccessibilityService.SHOW_MODE_AUTO})")
        assertEquals(AccessibilityService.SHOW_MODE_AUTO, restoredMode)
    }

    private fun startProbeServer(): String {
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = socket
        Thread {
            val body = INPUT_PROBE_HTML.toByteArray(StandardCharsets.UTF_8)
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
        return "http://127.0.0.1:${socket.localPort}/input-probe"
    }

    private companion object {
        const val TAG = "PhoneOwnAppInputTest"
        const val CHROME = "com.android.chrome"

        val INPUT_PROBE_HTML = """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <style>
                body { font-family: sans-serif; padding: 16px; font-size: 16px; }
                input, textarea, [contenteditable] {
                  display: block; width: 92%; min-height: 44px; padding: 8px;
                  margin: 10px 0 18px 0; border: 2px solid #444; font-size: 16px;
                }
              </style>
            </head>
            <body>
              <div id="status">OUT_PLAIN=| OUT_AREA=| OUT_RICH=|</div>
              <input id="plain" aria-label="Plain input" placeholder="Plain input" />
              <textarea id="area" aria-label="Multi line" placeholder="Multi line"></textarea>
              <div id="rich" role="textbox" aria-label="Rich editor" contenteditable="true">OldVal</div>
              <script>
                function sync() {
                  var p = document.getElementById('plain').value;
                  var a = document.getElementById('area').value.replace(/\r?\n/g, '/');
                  var r = document.getElementById('rich').innerText.trim();
                  document.getElementById('status').textContent =
                    'OUT_PLAIN=' + p + '| OUT_AREA=' + a + '| OUT_RICH=' + r + '|';
                }
                document.getElementById('plain').addEventListener('input', sync);
                document.getElementById('area').addEventListener('input', sync);
                document.getElementById('rich').addEventListener('input', sync);
                sync();
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
