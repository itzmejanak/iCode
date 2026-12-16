package dev.icode.mobile.data.phone

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

/**
 * Local HTTP fixture serving a realistic multi-section web application for on-device phone-agent
 * benchmarking: 6-field form (text, email, native select, zero-height portal dropdown,
 * contenteditable, checkbox, submit), unexpected modal trigger, dead no-op decoy, and scrollable feed.
 */
internal class PhoneBenchmarkServer : AutoCloseable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val url: String = "http://127.0.0.1:${socket.localPort}/bench"

    init {
        Thread {
            val body = BENCH_HTML.toByteArray(StandardCharsets.UTF_8)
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

    override fun close() {
        runCatching { socket.close() }
    }

    private companion object {
        val BENCH_HTML = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>iCode Agent Benchmark</title>
              <style>
                body { font-family: sans-serif; margin: 14px; font-size: 14px; }
                #status { font-family: monospace; background: #111; color: #0f0; padding: 8px; margin-bottom: 10px; }
                .field { margin: 8px 0; display: flex; flex-direction: column; gap: 3px; }
                input[type=text], input[type=email], select, .ce { padding: 7px; border: 1px solid #666; border-radius: 4px; font-size: 14px; }
                .ce { min-height: 36px; }
                .row { display: flex; gap: 8px; flex-wrap: wrap; margin: 10px 0; align-items: center; }
                button { padding: 8px 12px; }
                #__portal__ { position: absolute; top: 0; left: 0; width: 100%; height: 0; overflow: visible; }
                #pmenu { position: fixed; top: 180px; left: 20px; right: 20px; background: #222; color: #fff; border: 1px solid #555; padding: 6px; display: none; z-index: 20; }
                #pmenu.open { display: block; }
                .mi { padding: 10px; border-bottom: 1px solid #444; }
                #modal { position: fixed; inset: 0; background: rgba(0,0,0,0.65); display: none; align-items: center; justify-content: center; z-index: 30; }
                #modal.open { display: flex; }
                .card { background: #fff; color: #111; padding: 18px; border-radius: 10px; width: 82%; }
                .spacer { height: 700px; background: linear-gradient(#f5f5f5, #e0e0e0); margin-top: 16px; padding: 12px; }
              </style>
            </head>
            <body>
              <div id="status">state: ready</div>
              <div class="row">
                <button id="ping-btn" onclick="setStatus('ping:' + (++pings))">Quick Ping</button>
                <button id="noop-btn">Dead Decoy</button>
                <button id="modal-btn" onclick="openModal()">Trigger Popup</button>
              </div>
              <div class="field">
                <label for="f-name">Full Name</label>
                <input id="f-name" type="text" placeholder="Full Name" />
              </div>
              <div class="field">
                <label for="f-email">Work Email</label>
                <input id="f-email" type="email" placeholder="Work Email" />
              </div>
              <div class="field">
                <label for="f-city">City</label>
                <input id="f-city" type="text" placeholder="City" />
              </div>
              <div class="field">
                <label for="f-role">Role</label>
                <select id="f-role">
                  <option value="dev">Developer</option>
                  <option value="lead">Tech Lead</option>
                  <option value="pm">Product Manager</option>
                </select>
              </div>
              <div class="row">
                <button id="prio-btn" aria-haspopup="menu" aria-expanded="false" onclick="togglePortal()">Priority: Normal</button>
                <label><input id="f-agree" type="checkbox" /> Accept Terms</label>
              </div>
              <div class="field">
                <label>Notes</label>
                <div id="f-notes" class="ce" contenteditable="true">Initial note</div>
              </div>
              <div class="row">
                <button id="submit-btn" onclick="submitForm()">Submit Form</button>
              </div>
              <div class="spacer"><p id="bottom-marker">Bottom Feed Section</p></div>
              <div id="__portal__">
                <div id="pmenu" role="menu">
                  <div class="mi" role="menuitem" tabindex="0" onclick="pickPrio('Low')">Low Priority</div>
                  <div class="mi" role="menuitem" tabindex="0" onclick="pickPrio('High')">High Priority</div>
                </div>
              </div>
              <div id="modal" role="dialog" aria-modal="true">
                <div class="card">
                  <h3>Unexpected Security Notice</h3>
                  <p>Confirm to continue your session.</p>
                  <button id="modal-ok" onclick="closeModal()">Dismiss Notice</button>
                </div>
              </div>
              <script>
                let pings = 0; let prio = 'Normal';
                function setStatus(s) { document.getElementById('status').textContent = 'state: ' + s; }
                function togglePortal() {
                  const m = document.getElementById('pmenu'); const b = document.getElementById('prio-btn');
                  const o = m.classList.toggle('open'); b.setAttribute('aria-expanded', String(o));
                }
                function pickPrio(v) {
                  prio = v; document.getElementById('prio-btn').textContent = 'Priority: ' + v;
                  togglePortal(); setStatus('prio:' + v);
                }
                function openModal() { document.getElementById('modal').classList.add('open'); setStatus('modal:open'); }
                function closeModal() { document.getElementById('modal').classList.remove('open'); setStatus('modal:closed'); }
                function submitForm() {
                  const n = document.getElementById('f-name').value;
                  const e = document.getElementById('f-email').value;
                  const c = document.getElementById('f-city').value;
                  const r = document.getElementById('f-role').value;
                  const a = document.getElementById('f-agree').checked;
                  const t = document.getElementById('f-notes').textContent.trim();
                  setStatus('submitted:' + n + '|' + e + '|' + c + '|' + r + '|' + prio + '|' + a + '|' + t);
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
