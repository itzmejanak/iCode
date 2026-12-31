package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.LarpCodeEgressMode
import dev.icode.mobile.domain.LarpCodeEgressState
import dev.icode.mobile.domain.LarpCodeNetworkSettings
import dev.icode.mobile.domain.LarpCodeNetworkState
import dev.icode.mobile.domain.LarpCodeWarpProtocol
import dev.icode.mobile.domain.OpenCodeCredential
import dev.icode.mobile.domain.OpenCodeIntegration
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LarpCodeNetworkTest {
    @Test fun `LarpCodeNetworkClient parses settings, env locks, actions, and routes via larpcode proxy`() = runBlocking {
        val seenPaths = mutableListOf<String>()
        val seenBodies = mutableListOf<String>()
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val acceptJob = launch(Dispatchers.IO) {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    sock.use {
                        val reader = it.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                        val reqLine = reader.readLine() ?: return@use
                        val path = reqLine.split(" ").getOrNull(1).orEmpty()
                        var contentLength = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val body = if (contentLength > 0) {
                            val buf = CharArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val n = reader.read(buf, read, contentLength - read)
                                if (n <= 0) break
                                read += n
                            }
                            String(buf, 0, read)
                        } else ""
                        synchronized(seenPaths) {
                            seenPaths += path
                            seenBodies += body
                        }
                        val json = when {
                            path.endsWith("/larpcode/settings") && reqLine.startsWith("GET") -> """
                                {
                                  "ok": true,
                                  "settings": {
                                    "egress": "warp",
                                    "warpProtocol": "masque",
                                    "autoRotate": true,
                                    "autoRotateMaxPerHour": 30,
                                    "resumeAfterRotation": true,
                                    "egressIdentity": false
                                  },
                                  "sources": { "egress": "file", "autoRotate": "env" },
                                  "egressState": { "mode": "warp", "phase": "ready", "exitIp": "104.28.1.9" },
                                  "dependencies": [
                                    { "id": "usque", "name": "usque", "installed": true, "source": "managed" },
                                    { "id": "tor", "name": "tor", "installed": false, "reason": "missing" }
                                  ],
                                  "missing": ["tor"]
                                }
                            """.trimIndent()
                            path.endsWith("/larpcode/egress/history") -> """{"ok":true,"burned":[{"ip":"1.2.3.4"}]}"""
                            path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") -> """
                                {
                                  "ok": true,
                                  "settings": {
                                    "egress": "tor",
                                    "warpProtocol": "wireguard",
                                    "autoRotate": true,
                                    "autoRotateMaxPerHour": 30,
                                    "resumeAfterRotation": false,
                                    "egressIdentity": true
                                  },
                                  "sources": {},
                                  "egressState": { "mode": "tor", "phase": "starting", "step": "Bootstrapping Tor" }
                                }
                            """.trimIndent()
                            path.endsWith("/larpcode/egress/rotate") -> """
                                {
                                  "ok": true,
                                  "state": { "mode": "warp", "phase": "ready", "exitIp": "104.28.9.9" },
                                  "outcome": { "status": "rotated", "ipBefore": "104.28.1.9", "ipAfter": "104.28.9.9" }
                                }
                            """.trimIndent()
                            path.endsWith("/larpcode/egress/burned/clear") -> """
                                { "ok": true, "state": { "mode": "warp", "phase": "ready" }, "burned": [] }
                            """.trimIndent()
                            path.endsWith("/larpcode/egress") -> """
                                { "ok": true, "state": { "mode": "tor", "phase": "ready", "exitIp": "185.220.101.1" } }
                            """.trimIndent()
                            else -> """{"ok":true}"""
                        }
                        val bytes = json.toByteArray(StandardCharsets.UTF_8)
                        val out = it.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        out.write(bytes)
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }
        try {
            val ep = AgentdEndpoint(server.localPort, "tok")
            val netClient = LarpCodeNetworkClient(AgentdClient())

            val loaded = netClient.fetchSettings(ep)
            assertTrue(loaded.loaded)
            assertEquals(LarpCodeEgressMode.Warp, loaded.settings.egress)
            assertEquals(LarpCodeWarpProtocol.Masque, loaded.settings.warpProtocol)
            assertEquals(setOf("autoRotate"), loaded.settings.envLockedKeys)
            assertEquals(1, loaded.burnedCount)
            assertEquals(listOf("tor"), loaded.missingDependencies)
            assertEquals("WARP · Connected · 104.28.1.9", loaded.summaryLine())

            val updated = netClient.updateSettings(
                ep,
                CodingAgentIntent.UpdateLarpCodeNetwork(
                    egress = LarpCodeEgressMode.Tor,
                    warpProtocol = LarpCodeWarpProtocol.WireGuard,
                    resumeAfterRotation = false,
                    egressIdentity = true,
                ),
                loaded,
            )
            assertEquals(LarpCodeEgressMode.Tor, updated.settings.egress)
            assertTrue(updated.isTransitioning)
            assertEquals("Tor · Connecting…", updated.summaryLine())

            val polled = netClient.fetchEgress(ep, updated)
            assertFalse(polled.isTransitioning)
            assertEquals("Tor · Connected · 185.220.101.1", polled.summaryLine())

            val rotated = netClient.runAction(ep, "rotate", loaded)
            assertEquals("New exit IP · 104.28.9.9", rotated.statusMessage)

            val cleared = netClient.runAction(ep, "clear_burned", loaded)
            assertEquals(0, cleared.burnedCount)

            assertTrue(seenPaths.contains("/api/larpcode/larpcode/settings"))
            assertTrue(seenPaths.contains("/api/larpcode/larpcode/egress/history"))
            assertTrue(seenPaths.contains("/api/larpcode/larpcode/egress/rotate"))
            assertTrue(seenPaths.contains("/api/larpcode/larpcode/egress/burned/clear"))
            assertTrue(seenBodies.any { it.contains("\"egress\":\"tor\"") && it.contains("\"egressIdentity\":true") })
        } finally {
            server.close()
            acceptJob.cancel()
        }
    }

    @Test fun `LarpCode uses isolated apiPrefix, OpenCode protocol helpers, and per-agent integration state`() {
        assertEquals("/api/larpcode", CodingAgentKind.LarpCode.apiPrefix)
        assertTrue(CodingAgentKind.LarpCode.capabilities.isOpenCodeProtocol)
        assertTrue(CodingAgentKind.LarpCode.capabilities.supportsNetworkSettings)
        assertEquals("/api/larpcode/custom-providers", AgentProviderSyncPayloads.restPath(CodingAgentKind.LarpCode))
        assertEquals("/api/opencode/custom-providers", AgentProviderSyncPayloads.restPath(CodingAgentKind.OpenCode))

        val ocCred = OpenCodeCredential("c1", "opencode", "oc", true, "oauth")
        val lpCred = OpenCodeCredential("c2", "opencode", "lp", true, "key")
        val ocInt = OpenCodeIntegration("opencode", "OpenCode", emptyList(), 1)
        val lpInt = OpenCodeIntegration("larpcode", "LarpCode", emptyList(), 1)
        val state = CodingAgentsState(
            integrations = mapOf(CodingAgentKind.OpenCode to listOf(ocInt), CodingAgentKind.LarpCode to listOf(lpInt)),
            integrationCredentials = mapOf(CodingAgentKind.OpenCode to listOf(ocCred), CodingAgentKind.LarpCode to listOf(lpCred)),
            loadingIntegrations = setOf(CodingAgentKind.LarpCode),
        )
        assertEquals(listOf(ocCred), state.credentialsOf(CodingAgentKind.OpenCode))
        assertEquals(listOf(lpCred), state.credentialsOf(CodingAgentKind.LarpCode))
        assertEquals(listOf(ocInt), state.integrationsOf(CodingAgentKind.OpenCode))
        assertEquals(listOf(lpInt), state.integrationsOf(CodingAgentKind.LarpCode))
        assertFalse(state.isLoadingIntegrations(CodingAgentKind.OpenCode))
        assertTrue(state.isLoadingIntegrations(CodingAgentKind.LarpCode))
        assertEquals("Direct or WARP", LarpCodeNetworkState().summaryLine())
        assertEquals("Checking…", LarpCodeNetworkState(loading = true).summaryLine())
        assertEquals(listOf(LarpCodeEgressMode.Direct, LarpCodeEgressMode.Warp), LarpCodeEgressMode.uiModes)
        assertEquals(
            "WARP · Connecting…",
            LarpCodeNetworkState(
                loaded = true,
                settings = LarpCodeNetworkSettings(egress = LarpCodeEgressMode.Warp),
                egressState = LarpCodeEgressState(mode = LarpCodeEgressMode.Warp, phase = "starting", exitIp = "104.28.1.9"),
            ).summaryLine(),
        )
        assertTrue(CodingAgentKind.LarpCode.capabilities.supportsWebUi)
        assertTrue(CodingAgentKind.LarpCode.capabilities.hasFreeTierWithoutAuth)
    }

    @Test fun `coordinator applies optimistic selection, clears error, auto-falls back, and prevents stale races`() = runBlocking {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val warpGate = CompletableDeferred<Unit>()
        val failMasque = AtomicInteger(1)
        val failToggle = AtomicInteger(0)
        val acceptJob = launch(Dispatchers.IO) {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    launch(Dispatchers.IO) {
                        sock.use {
                            val reader = it.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                            val reqLine = reader.readLine() ?: return@use
                            val path = reqLine.split(" ").getOrNull(1).orEmpty()
                            var contentLength = 0
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                                }
                            }
                            val body = if (contentLength > 0) {
                                val buf = CharArray(contentLength)
                                var read = 0
                                while (read < contentLength) {
                                    val n = reader.read(buf, read, contentLength - read)
                                    if (n <= 0) break
                                    read += n
                                }
                                String(buf, 0, read)
                            } else ""
                            val json = when {
                                path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") && "\"egress\":\"warp\"" in body -> {
                                    if (failMasque.get() == 2) {
                                        warpGate.await()
                                        """{"ok":true,"settings":{"egress":"warp","warpProtocol":"wireguard"},"egressState":{"mode":"warp","phase":"ready","exitIp":"104.28.9.9"}}"""
                                    } else if (failMasque.getAndSet(0) == 1) {
                                        """{"ok":false,"error":"trace probe timed out","settings":{"egress":"warp","warpProtocol":"masque"},"egressState":{"mode":"warp","phase":"failed","step":"trace","error":"trace probe timed out"}}"""
                                    } else {
                                        """{"ok":true,"settings":{"egress":"warp","warpProtocol":"wireguard"},"egressState":{"mode":"warp","phase":"ready","exitIp":"104.28.2.2"}}"""
                                    }
                                }
                                path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") && "\"warpProtocol\":\"wireguard\"" in body ->
                                    """{"ok":true,"settings":{"egress":"warp","warpProtocol":"wireguard"},"egressState":{"mode":"warp","phase":"ready","exitIp":"2a09:bac5::1"}}"""
                                path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") && "\"egress\":\"direct\"" in body ->
                                    """{"ok":true,"settings":{"egress":"direct","warpProtocol":"wireguard"},"egressState":{"mode":"direct","phase":"off"}}"""
                                path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") && "\"autoRotate\":" in body -> {
                                    if (failToggle.get() == 1) """{"ok":false,"error":"server rejected"}"""
                                    else """{"ok":true,"settings":{"egress":"direct","warpProtocol":"wireguard","autoRotate":false,"resumeAfterRotation":true}}"""
                                }
                                else -> """{"ok":true,"state":{"mode":"warp","phase":"starting","step":"Waiting…"}}"""
                            }
                            val bytes = json.toByteArray(StandardCharsets.UTF_8)
                            val out = it.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            out.write(bytes)
                            out.flush()
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var state = CodingAgentsState(
                larpCodeNetwork = LarpCodeNetworkState(
                    loaded = true,
                    settings = LarpCodeNetworkSettings(egress = LarpCodeEgressMode.Direct, warpProtocol = LarpCodeWarpProtocol.Masque),
                    egressState = LarpCodeEgressState(mode = LarpCodeEgressMode.Direct, phase = "off"),
                ),
            )
            val ep = AgentdEndpoint(server.localPort, "tok")
            val coord = LarpCodeNetworkCoordinator(
                client = LarpCodeNetworkClient(AgentdClient()),
                scope = testScope,
                ensureReady = { ep },
                currentState = { state },
                update = { fn -> state = fn(state) },
            )

            // 1. Direct -> WARP applies optimistic state immediately & auto-falls back from failed MASQUE to WireGuard.
            coord.updateSettings(CodingAgentIntent.UpdateLarpCodeNetwork(egress = LarpCodeEgressMode.Warp))
            assertEquals(LarpCodeEgressMode.Warp, state.larpCodeNetwork.settings.egress)
            assertEquals("starting", state.larpCodeNetwork.egressState.phase)
            repeat(40) { if (state.larpCodeNetwork.egressState.isReady) return@repeat; delay(50) }
            assertEquals(LarpCodeWarpProtocol.WireGuard, state.larpCodeNetwork.settings.warpProtocol)
            assertTrue(state.larpCodeNetwork.egressState.isReady)
            assertEquals("2a09:bac5::1", state.larpCodeNetwork.egressState.exitIp)

            // 2. Slow WARP superseded by Direct must stay on Direct even after WARP completes.
            failMasque.set(2)
            coord.updateSettings(CodingAgentIntent.UpdateLarpCodeNetwork(egress = LarpCodeEgressMode.Warp))
            assertEquals(LarpCodeEgressMode.Warp, state.larpCodeNetwork.settings.egress)
            coord.updateSettings(CodingAgentIntent.UpdateLarpCodeNetwork(egress = LarpCodeEgressMode.Direct))
            assertEquals(LarpCodeEgressMode.Direct, state.larpCodeNetwork.settings.egress)
            warpGate.complete(Unit)
            delay(150)
            assertEquals(LarpCodeEgressMode.Direct, state.larpCodeNetwork.settings.egress)
            assertEquals("off", state.larpCodeNetwork.egressState.phase)

            // 3. Toggle updates optimistically without setting busyAction.
            coord.updateSettings(CodingAgentIntent.UpdateLarpCodeNetwork(autoRotate = false))
            assertFalse(state.larpCodeNetwork.settings.autoRotate)
            assertEquals(null, state.larpCodeNetwork.busyAction)
        } finally {
            testScope.cancel()
            server.close()
            acceptJob.cancel()
        }
    }

    @Test fun `humanError translates raw backend tunnel errors into concise guidance`() {
        assertEquals(
            "MASQUE timed out on this network. Try WireGuard or Direct.",
            LarpCodeNetworkState(
                settings = LarpCodeNetworkSettings(warpProtocol = LarpCodeWarpProtocol.Masque),
                error = "trace probe timed out. Try switching the WARP protocol to WireGuard in Network settings.",
            ).humanError(),
        )
        assertEquals(
            "WireGuard timed out on this network. Try MASQUE or Direct.",
            LarpCodeNetworkState(
                settings = LarpCodeNetworkSettings(warpProtocol = LarpCodeWarpProtocol.WireGuard),
                error = "trace probe timed out.",
            ).humanError(),
        )
        assertEquals(
            "WireGuard UDP handshake timed out on this network. Try MASQUE or Direct.",
            LarpCodeNetworkState(error = "WARP handshake did not complete on 162.159.192.1:2408: DEBUG: 2026/12/27 17:28:54 Interface state was Down").humanError(),
        )
        assertEquals(
            "Tor is missing a required Linux library (libevent) in this runtime.",
            LarpCodeNetworkState(error = "Tor bootstrap timed out: /root/.larpcode/tor: error while loading shared libraries: libevent-2.1.so.7").humanError(),
        )
        assertEquals(
            "Custom tunnel error",
            LarpCodeNetworkState(error = "Custom tunnel error: DEBUG: noisy trace /root/secret/path").humanError(),
        )
    }

    @Test fun `parseSettingsPayload preserves failed egress error and checks only required helpers`() {
        val raw = AgentdJson.parseObject(
            """
            {
              "ok": true,
              "settings": { "egress": "warp", "warpProtocol": "masque" },
              "egressState": {
                "mode": "warp",
                "phase": "failed",
                "step": "trace",
                "error": "trace probe timed out. Try switching the WARP protocol to WireGuard in Network settings."
              },
              "dependencies": [
                { "id": "usque", "name": "usque", "installed": true, "source": "managed" },
                { "id": "wireproxy", "name": "wireproxy", "installed": false },
                { "id": "wgcf", "name": "wgcf", "installed": false },
                { "id": "tor", "name": "Tor", "installed": false }
              ],
              "missing": ["wireproxy", "wgcf", "tor"]
            }
            """.trimIndent(),
        )
        val masqueFailed = LarpCodeNetworkClient.parseSettingsPayload(raw)
        assertEquals(
            "trace probe timed out. Try switching the WARP protocol to WireGuard in Network settings.",
            masqueFailed.error,
        )
        assertFalse(masqueFailed.hasMissingRequiredHelpers())

        val wireGuard = masqueFailed.copy(settings = masqueFailed.settings.copy(warpProtocol = LarpCodeWarpProtocol.WireGuard))
        assertTrue(wireGuard.hasMissingRequiredHelpers())

        val tor = masqueFailed.copy(settings = masqueFailed.settings.copy(egress = LarpCodeEgressMode.Tor))
        assertTrue(tor.hasMissingRequiredHelpers())

        val direct = masqueFailed.copy(settings = masqueFailed.settings.copy(egress = LarpCodeEgressMode.Direct))
        assertFalse(direct.hasMissingRequiredHelpers())
        assertFalse(masqueFailed.settings.autoReset)

        val withAutoReset = LarpCodeNetworkClient.parseSettingsPayload(
            AgentdJson.parseObject("""{"ok":true,"settings":{"egress":"warp","autoReset":true,"autoRotate":true}}"""),
        )
        assertTrue(withAutoReset.settings.autoReset)
    }

    @Test fun `onLiveEgressUpdate mirrors failed errors and clears stale state on transitions and ready`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var state = CodingAgentsState(
            larpCodeNetwork = LarpCodeNetworkState(
                loaded = true,
                statusMessage = "Route healthy",
                settings = LarpCodeNetworkSettings(egress = LarpCodeEgressMode.Warp),
            ),
        )
        try {
            val coord = LarpCodeNetworkCoordinator(
                client = LarpCodeNetworkClient(AgentdClient()),
                scope = scope,
                ensureReady = { AgentdEndpoint(1, "tok") },
                currentState = { state },
                update = { fn -> state = fn(state) },
            )
            coord.onLiveEgressUpdate(LarpCodeEgressState(LarpCodeEgressMode.Warp, phase = "failed", error = "trace probe timed out"))
            assertEquals("trace probe timed out", state.larpCodeNetwork.error)
            assertEquals(null, state.larpCodeNetwork.statusMessage)

            coord.onLiveEgressUpdate(LarpCodeEgressState(LarpCodeEgressMode.Warp, phase = "rotating", step = "Rotating…"))
            assertEquals(null, state.larpCodeNetwork.error)
            assertEquals(null, state.larpCodeNetwork.statusMessage)

            coord.onLiveEgressUpdate(LarpCodeEgressState(LarpCodeEgressMode.Warp, phase = "failed", error = "boom"))
            assertEquals("boom", state.larpCodeNetwork.error)
            coord.onLiveEgressUpdate(LarpCodeEgressState(LarpCodeEgressMode.Warp, phase = "ready", exitIp = "2a09::9"))
            assertEquals(null, state.larpCodeNetwork.error)
            assertEquals("2a09::9", state.larpCodeNetwork.egressState.exitIp)
        } finally {
            scope.cancel()
        }
    }

    @Test fun `OpenCodeDriver parameterized for LarpCode routes catalog and MCP to api_larpcode`() = runBlocking {
        val seenPaths = mutableListOf<String>()
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val acceptJob = launch(Dispatchers.IO) {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    sock.use {
                        val reader = it.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                        val reqLine = reader.readLine() ?: return@use
                        val path = reqLine.split(" ").getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        synchronized(seenPaths) { seenPaths += path }
                        val json = when {
                            path.endsWith("/x/model") -> """{"data":[{"id":"kilo/free","providerID":"kilo","name":"Kilo Free","type":"chat"}]}"""
                            path.endsWith("/x/provider") -> """{"data":[{"id":"kilo","name":"Kilo"}]}"""
                            path.endsWith("/x/model/default") -> """{"data":{"providerID":"kilo","id":"kilo/free"}}"""
                            path.contains("/x/command") -> """{"data":[{"name":"larp","description":"Larp command"}]}"""
                            path.contains("/x/skill") -> """{"data":[{"id":"debug","description":"Debug skill"}]}"""
                            else -> """{"success":true}"""
                        }
                        val bytes = json.toByteArray(StandardCharsets.UTF_8)
                        val out = it.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        out.write(bytes)
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }
        try {
            val client = AgentdClient()
            val ep = AgentdEndpoint(server.localPort, "tok")
            val driver = OpenCodeDriver(client, CodingAgentKind.LarpCode)
            val models = driver.listModels(ep, "/root")
            assertEquals(1, models.size)
            assertEquals("kilo/free", models.single().id)

            val cmds = driver.listSlashCommands(ep, "/root")
            assertEquals(listOf("larp", "debug"), cmds.map { it.name })

            AgentMcpRegistry.register(client, ep, CodingAgentKind.LarpCode, File("/tmp"), "http://127.0.0.1:9/mcp", "t")
            assertTrue(seenPaths.any { it.startsWith("/api/larpcode/x/model") })
            assertTrue(seenPaths.any { it.startsWith("/api/larpcode/x/command") })
            assertTrue(seenPaths.any { it.startsWith("/api/larpcode/x/skill") })
            assertTrue(seenPaths.contains("/api/larpcode/mcp/icode"))
            assertFalse(seenPaths.any { it.startsWith("/api/opencode/") })
        } finally {
            server.close()
            acceptJob.cancel()
        }
    }

    @Test fun `LarpCodeNetworkCoordinator polling survives transient 502 during restart and settles connected`() = runBlocking {
        val egressHits = AtomicInteger(0)
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val acceptJob = launch(Dispatchers.IO) {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    launch(Dispatchers.IO) {
                        sock.use {
                            val reader = it.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                            val reqLine = reader.readLine() ?: return@use
                            val path = reqLine.split(" ").getOrNull(1).orEmpty()
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val (code, body) = when {
                                path.endsWith("/larpcode/egress") -> {
                                    val hit = egressHits.incrementAndGet()
                                    if (hit == 1) 502 to """{"error":"restarting"}"""
                                    else 200 to """{"ok":true,"state":{"mode":"warp","phase":"starting","step":"Connecting MASQUE"}}"""
                                }
                                path.endsWith("/larpcode/settings") && reqLine.startsWith("POST") -> {
                                    delay(3_600L)
                                    200 to """{"ok":true,"settings":{"egress":"warp","warpProtocol":"masque"},"egressState":{"mode":"warp","phase":"ready","exitIp":"2a09::1"}}"""
                                }
                                else -> 200 to """{"ok":true}"""
                            }
                            val bytes = body.toByteArray(StandardCharsets.UTF_8)
                            val out = it.getOutputStream()
                            out.write("HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            out.write(bytes)
                            out.flush()
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var state = CodingAgentsState()
        try {
            val ep = AgentdEndpoint(server.localPort, "tok")
            val coord = LarpCodeNetworkCoordinator(LarpCodeNetworkClient(AgentdClient()), scope, { ep }, { state }, { change -> state = change(state) })
            coord.updateSettings(CodingAgentIntent.UpdateLarpCodeNetwork(egress = LarpCodeEgressMode.Warp))
            val deadline = System.currentTimeMillis() + 8_000L
            while (System.currentTimeMillis() < deadline && !state.larpCodeNetwork.egressState.isReady) delay(100)
            assertTrue("expected polling to hit at least twice across 502, got ${egressHits.get()}", egressHits.get() >= 2)
            assertTrue(state.larpCodeNetwork.egressState.isReady)
            assertEquals("2a09::1", state.larpCodeNetwork.egressState.exitIp)
        } finally {
            scope.cancel()
            server.close()
            acceptJob.cancel()
        }
    }
}
