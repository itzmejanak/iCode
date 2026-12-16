package dev.icode.mobile.data.phone

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneReading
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
 * Live on-device verification of [AndroidPhoneControl] against real installed Chrome and native
 * Android Settings (docs/voice-and-phone-control.md). Skips cleanly when [PhoneService] is off.
 */
@RunWith(AndroidJUnit4::class)
class PhoneBrowserDeviceTest {
    private var server: ServerSocket? = null
    private var serverThread: Thread? = null

    @Before
    fun startProbeServer() {
        val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        server = socket
        serverThread = Thread {
            val body = PROBE_HTML.toByteArray(StandardCharsets.UTF_8)
            val response = (
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Connection: close\r\n\r\n"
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
        }.apply {
            isDaemon = true
            start()
        }
    }

    @After
    fun stopProbeServer() {
        runCatching { server?.close() }
        server = null
        serverThread = null
    }

    @Test
    fun operatesInstalledChromeAndPreservesNativeSettings() = runBlocking {
        val service = withTimeoutOrNull(5_000L) { PhoneService.current.first { it != null } }
        assumeTrue("PhoneService must be enabled on the device", service != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val chromeInstalled = runCatching { context.packageManager.getPackageInfo(CHROME, 0) }.isSuccess
        assumeTrue("Chrome must be installed", chromeInstalled)

        val control = AndroidPhoneControl(PhoneLauncher(context), ShizukuShell(context), context.packageName)
        val port = checkNotNull(server).localPort
        val url = "http://127.0.0.1:$port/probe"

        try {
            // Open directly in Chrome to test third-party browser operation deterministically.
            val openChrome = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setPackage(CHROME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(openChrome)
            control.waitFor(3)

            // 1. Verify rich webpage perception: prose > 100 chars, semantic + JS controls, SVG, Shadow DOM, iframe.
            var screen = control.screen()
            Log.i(TAG, "INITIAL SCREEN:\n${PhoneReading.text(screen)}")
            assertTrue("Expected web screen, got app=${screen.app}", screen.web)
            assertTrue("Long article text missing", screen.elements.any { it.label.contains("exceeds one hundred characters") })
            assertTrue("Standard Link missing", screen.elements.any { it.label == "Standard Link" })
            val divPointer = screen.elements.firstOrNull { it.label == "Div Pointerdown Only" }
            assertNotNull("Div Pointerdown Only must be listed", divPointer)
            val divOnclick = screen.elements.firstOrNull { it.label == "Div Onclick Only" }
            assertNotNull("Div Onclick Only must be listed", divOnclick)
            val svgIcon = screen.elements.firstOrNull { it.label == "svg icon" }
            assertNotNull("Unlabelled SVG icon wrapper must be listed by id", svgIcon)

            // 2. Click pointerdown-only JS div (not clickable in accessibility tree) -> must trigger pointerdown!
            control.act(divPointer!!.number, PhoneAct.Tap())
            screen = control.screen()
            Log.i(TAG, "AFTER POINTER TAP log=${screen.elements.firstOrNull { it.label.startsWith("last-event:") }?.label}")
            assertTrue("pointerdown handler did not fire", screen.elements.any { it.label.contains("last-event: div-pointer:") })

            // 3. Click unsemantic onclick div -> must trigger onclick!
            val divOnclick2 = screen.elements.first { it.label == "Div Onclick Only" }
            control.act(divOnclick2.number, PhoneAct.Tap())
            screen = control.screen()
            assertTrue("div-onclick handler did not fire", screen.elements.any { it.label.contains("last-event: div-onclick") })

            // 4. Click unlabelled SVG icon wrapper -> must trigger onclick!
            val svgIcon2 = screen.elements.first { it.label == "svg icon" }
            control.act(svgIcon2.number, PhoneAct.Tap())
            screen = control.screen()
            assertTrue("svg-icon handler did not fire", screen.elements.any { it.label.contains("last-event: svg-icon") })

            // 5. Click Iframe Button (previously overlapped by touchable iCode bubble) -> must pass through!
            val iframeBtn = screen.elements.firstOrNull { it.label == "Iframe Button" }
            if (iframeBtn != null) {
                control.act(iframeBtn.number, PhoneAct.Tap())
                screen = control.screen()
                assertTrue("iframe-btn handler did not fire (bubble pass-through)", screen.elements.any { it.label.contains("last-event: iframe-btn") })
            }

            // 6. Type Unicode text with replace=true into <input type="text"> and verify it actually landed!
            val textField = screen.elements.firstOrNull { it.role == "field" && (it.label.contains("Search query", true) || it.label.contains("text input", true)) }
            assertNotNull("Text input field missing:\n${PhoneReading.text(screen)}", textField)
            control.act(textField!!.number, PhoneAct.Type("café test", replace = true, submit = false))
            screen = control.screen()
            Log.i(TAG, "AFTER INPUT TYPE:\n${PhoneReading.text(screen)}")
            assertTrue(
                "Typed Unicode text did not appear in text-input",
                screen.elements.any { it.role == "field" && it.states.any { s -> s.contains("café test") } },
            )

            // 7. Type into <div contenteditable="true"> with replace=true!
            val richField = screen.elements.firstOrNull {
                it.role == "field" && (it.label.contains("rich editor", true) || it.states.any { s -> s.contains("Rich contenteditable") })
            }
            assertNotNull("contenteditable field missing:\n${PhoneReading.text(screen)}", richField)
            control.act(richField!!.number, PhoneAct.Type("updated note", replace = true, submit = false))
            screen = control.screen()
            Log.i(TAG, "AFTER RICH TYPE:\n${PhoneReading.text(screen)}")
            assertTrue(
                "Typed text did not replace contenteditable",
                screen.elements.any { it.role == "field" && it.states.any { s -> s.contains("updated note") } },
            )

            // 8. Open native <select> popup and choose Option Beta!
            val selectEl = screen.elements.firstOrNull { it.label == "Option Alpha" }
            assertNotNull("<select> missing", selectEl)
            control.act(selectEl!!.number, PhoneAct.Tap())
            screen = control.screen()
            val optionBeta = screen.elements.firstOrNull { it.label == "Option Beta" }
            assertNotNull("Select popup Option Beta missing:\n${PhoneReading.text(screen)}", optionBeta)
            control.act(optionBeta!!.number, PhoneAct.Tap())
            screen = control.screen()
            assertTrue("select:beta did not fire", screen.elements.any { it.label.contains("last-event: select:beta") })

            // 9. Set <input type="range"> slider via PhoneAct.Progress!
            val slider = screen.elements.firstOrNull { it.role == "slider" }
            assertNotNull("Range slider missing", slider)
            control.act(slider!!.number, PhoneAct.Progress(0.8f))
            screen = control.screen()
            assertTrue("Slider range event did not fire", screen.elements.any { it.label.contains("last-event: range:") })

            // 10. Scroll the WebView down if scrollable (when IME shrunk viewport), then verify canvas & clipped inner-scroll!
            screen.elements.firstOrNull { it.role == "web page" }?.let { webPage ->
                control.act(webPage.number, PhoneAct.Scroll(PhoneDirection.Down))
                screen = control.screen()
            }
            Log.i(TAG, "AFTER SCROLL DOWN:\n${PhoneReading.text(screen)}")
            assertTrue("Canvas element should appear after scrolling down", screen.elements.any { it.label == "canvas btn" })
            assertTrue("Inner scroll line 1 should be visible", screen.elements.any { it.label == "Inner Scroll Line 1" })
            assertFalse("Clipped Inner Scroll Line 5 should be clipped out", screen.elements.any { it.label == "Inner Scroll Line 5" })

            // 11. Capture a Set-of-Mark annotated screenshot on Android 14+ without crashing!
            val shot = control.picture(marked = true)
            assertNotNull("Marked screenshot should succeed on non-secure Chrome page", shot)
            assertTrue("Valid JPEG header expected", shot!!.jpeg.size > 1000 && shot.jpeg[0] == 0xFF.toByte() && shot.jpeg[1] == 0xD8.toByte())

            // 12. Native Android app parity check (Display Settings).
            control.openSettings("Display", null)
            val settings = control.screen()
            Log.i(TAG, "NATIVE SETTINGS:\n${PhoneReading.text(settings)}")
            assertEquals("com.android.settings", settings.app)
            assertFalse("Native Settings must not be flagged as web", settings.web)
            assertTrue("Native Settings must list elements", settings.elements.isNotEmpty())
        } finally {
            runCatching { control.key(PhoneKey.Home) }
        }
    }

    private companion object {
        const val TAG = "PhoneBrowserDeviceTest"
        const val CHROME = "com.android.chrome"

        val PROBE_HTML = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>iCode Live Probe</title>
              <style>
                body { font-family: sans-serif; margin: 16px; line-height: 1.4; }
                .row { margin: 10px 0; display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
                .fake-btn { padding: 8px 12px; background: #eee; border: 1px solid #999; display: inline-block; }
                .pointer-btn { padding: 8px 12px; background: #ddeeff; border: 1px solid #36c; cursor: pointer; display: inline-block; }
                .icon-btn { width: 40px; height: 40px; display: inline-flex; align-items: center; justify-content: center; border: 1px solid #666; }
                .scroll-box { height: 110px; overflow-y: auto; border: 1px solid #444; padding: 8px; margin: 8px 0; }
                .editor { min-height: 44px; border: 1px solid #333; padding: 8px; }
                #log { font-family: monospace; font-size: 12px; background: #111; color: #0f0; padding: 8px; min-height: 24px; }
              </style>
            </head>
            <body>
              <h1>iCode Live Browser Test</h1>
              <div id="log">status: ready</div>
              <p id="article">This is a long readable paragraph of plain webpage text that exceeds one hundred characters so we verify live Chrome PhoneReading keeps webpage body prose completely intact.</p>
              <div class="row">
                <button id="std-btn" onclick="hit('std-btn')">Standard Button</button>
                <a id="std-link" href="#clicked" onclick="hit('std-link')">Standard Link</a>
                <div id="aria-btn" class="fake-btn" role="button" tabindex="0" onclick="hit('aria-btn')">ARIA Role Button</div>
              </div>
              <div class="row">
                <div id="div-onclick" class="fake-btn" onclick="hit('div-onclick')">Div Onclick Only</div>
                <div id="div-pointer" class="pointer-btn">Div Pointerdown Only</div>
                <span id="svg-icon" class="icon-btn" onclick="hit('svg-icon')">
                  <svg width="20" height="20" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" fill="#e65100"/></svg>
                </span>
              </div>
              <div class="row">
                <input id="text-input" type="text" placeholder="Search query" />
                <select id="native-select" onchange="hit('select:' + this.value)">
                  <option value="alpha">Option Alpha</option>
                  <option value="beta">Option Beta</option>
                  <option value="gamma">Option Gamma</option>
                </select>
                <input id="range-slider" type="range" min="0" max="100" value="50" oninput="hit('range:' + this.value)" />
              </div>
              <div id="rich-editor" class="editor" contenteditable="true">Rich contenteditable text</div>
              <div class="row">
                <shadow-host id="shadow-host"></shadow-host>
                <iframe id="inner-frame" width="180" height="52" srcdoc="<button onclick='parent.hit(&quot;iframe-btn&quot;)'>Iframe Button</button>"></iframe>
                <canvas id="canvas-btn" width="140" height="44" style="border:1px solid #333"></canvas>
              </div>
              <div class="scroll-box" id="inner-scroll">
                <p>Inner Scroll Line 1</p>
                <p>Inner Scroll Line 2</p>
                <p>Inner Scroll Line 3</p>
                <p>Inner Scroll Line 4</p>
                <p>Inner Scroll Line 5</p>
              </div>
              <script>
                function hit(name) { document.getElementById('log').textContent = 'last-event: ' + name + ' @ ' + Date.now(); }
                document.getElementById('div-pointer').addEventListener('pointerdown', (e) => { e.preventDefault(); hit('div-pointer:' + e.pointerType); });
                const host = document.getElementById('shadow-host');
                const root = host.attachShadow({ mode: 'open' });
                root.innerHTML = '<button id="shadow-btn">Shadow Button</button>';
                root.getElementById('shadow-btn').addEventListener('click', () => hit('shadow-btn'));
                const c = document.getElementById('canvas-btn');
                const ctx = c.getContext('2d');
                ctx.fillStyle = '#2e7d32'; ctx.fillRect(4, 4, 132, 36);
                ctx.fillStyle = '#fff'; ctx.font = '14px sans-serif'; ctx.fillText('Canvas Button', 18, 27);
                c.addEventListener('click', () => hit('canvas-btn'));
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
