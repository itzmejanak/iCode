package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantPlaceActor
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.PhoneControlNeededException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.ClipboardAction
import dev.icode.mobile.domain.phone.ClipboardRequest
import dev.icode.mobile.domain.phone.ClipboardResult
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.ForegroundSnapshot
import dev.icode.mobile.domain.phone.LaunchRequest
import dev.icode.mobile.domain.phone.LaunchResult
import dev.icode.mobile.domain.phone.PackageCatalogQuery
import dev.icode.mobile.domain.phone.PackageCatalogResult
import dev.icode.mobile.domain.phone.PackageEntry
import dev.icode.mobile.domain.phone.PackageVisibilitySource
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import dev.icode.mobile.domain.phone.PhoneProof
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's tools (docs/voice-and-phone-control.md), over a scripted phone. */
class PhoneToolsTest {
    private fun element(number: Int, label: String, app: String = "com.whatsapp") =
        PhoneElement(number, "button", label, emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(0, 0, 10, 10), app, listOf(0, number))

    private inner class FakePhone : PhoneControl {
        val done = mutableListOf<String>()
        var reads = 0
        var resetCount = 0
        var finished: PhoneFinish? = null
        var markedPictureRequested = false
        var highDetailPictureRequested = false
        var screenNow = PhoneScreen(1, "com.whatsapp", "WhatsApp", listOf(element(1, "Alex"), element(2, "Send")), keyboard = false)
        var gone = false
        override var on = true
        override var latest: PhoneScreen? = null
        override var appInFront: String? = null
        override var proof: PhoneProof? = null
        override fun resetTurnApp() { resetCount++ }
        override fun label(packageName: String) = mapOf("com.whatsapp" to "WhatsApp", "com.android.settings" to "Settings", "com.android.chrome" to "Chrome")[packageName] ?: packageName
        override fun appNamed(name: String) = if (name.equals("whatsapp", true)) "WhatsApp" to "com.whatsapp" else null
        override suspend fun screen(settle: Boolean): PhoneScreen {
            reads++
            return screenNow.copy(id = reads).also { latest = it }
        }
        override suspend fun foreground(): ForegroundSnapshot = ForegroundSnapshot(
            packageName = screenNow.app,
            appLabel = label(screenNow.app),
            activity = "com.whatsapp.HomeActivity",
            windowTitle = screenNow.title,
            focused = true,
        )
        override suspend fun packages(query: PackageCatalogQuery): PackageCatalogResult {
            val catalog = listOf(
                PackageEntry("com.example.a", "CloneApp", "1.0", 1L, launcherActivity = "com.example.a.Main"),
                PackageEntry("com.example.b", "CloneApp", "2.0", 2L, launcherActivity = "com.example.b.Main"),
            )
            return dev.icode.mobile.domain.phone.PhonePackageQueryRules.filterAndRank(
                catalog,
                query,
                PackageVisibilitySource.PackageManagerQueries,
            )
        }
        override suspend fun act(number: Int, act: PhoneAct): String {
            if (number == 9) throw PhoneException("That is Android's permission dialog")
            done += "$act on $number"
            return "Tapped"
        }
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean): String {
            if (gone) throw PhoneControlException(PhoneStepOutcome.Error(PhoneErrorCode.SCREEN_CHANGED, "[7] Buy was at that point and is not on the screen any more", ControlLayer.Ui))
            val label = when {
                doubleTap -> "Double-tapped ($x, $y)"
                hold -> "Held ($x, $y)"
                else -> "Tapped ($x, $y)"
            }
            return label.also { done += it }
        }
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean) =
            "Typed focused".also { done += "typeFocused($text, replace=$replace, submit=$submit)" }
        override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int) =
            "Scrolled the screen".also { done += "swipe $direction" }
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long) =
            "Dragged ($x1, $y1) to ($x2, $y2)".also { done += "drag($x1,$y1->$x2,$y2,hold=$holdStartMillis)" }
        override suspend fun pinch(x: Int, y: Int, scale: Float) =
            "Pinched ($x, $y) $scale".also { done += "pinch($x,$y,$scale)" }
        override suspend fun waitFor(seconds: Int) = "Waited ${seconds}s".also { done += "wait $seconds" }
        override suspend fun key(key: PhoneKey) =
            "Pressed ${key.word}".also { done += it }
        var storedClip: String? = null
        var previousClip: String? = null
        var clipboardForeground = true
        override val isICodeForeground: Boolean get() = clipboardForeground
        override suspend fun clipboard(request: ClipboardRequest): ClipboardResult {
            return when (request.action) {
                ClipboardAction.Get -> {
                    dev.icode.mobile.domain.phone.PhoneClipboardRules.checkReadAllowed(clipboardForeground, serviceOn = false)
                        ?.let { throw PhoneControlException(it) }
                    val txt = storedClip
                    ClipboardResult(ClipboardAction.Get, request.mimeType, txt?.length ?: 0, verified = true, text = txt, empty = txt == null)
                }
                ClipboardAction.Set -> {
                    dev.icode.mobile.domain.phone.PhoneClipboardRules.validateWrite(request)
                        ?.let { throw PhoneControlException(it) }
                    previousClip = storedClip
                    storedClip = request.text
                    ClipboardResult(ClipboardAction.Set, request.mimeType, request.text!!.length, sensitive = request.sensitive, verified = true, undoAvailable = previousClip != null)
                }
                ClipboardAction.Clear -> {
                    previousClip = storedClip
                    storedClip = null
                    ClipboardResult(ClipboardAction.Clear, request.mimeType, 0, verified = true, undoAvailable = previousClip != null, empty = true)
                }
                ClipboardAction.Undo -> {
                    val prev = previousClip ?: throw PhoneControlException(PhoneStepOutcome.Error(PhoneErrorCode.NOT_FOUND, "No previous clip", ControlLayer.Internal))
                    storedClip = prev
                    previousClip = null
                    ClipboardResult(ClipboardAction.Undo, request.mimeType, prev.length, verified = true, undoAvailable = false)
                }
            }
        }
        override suspend fun openApp(name: String) = "Opened $name".also { done += it }
        override suspend fun launch(request: LaunchRequest): LaunchResult {
            if (request.label.equals("CloneApp", ignoreCase = true) && !request.probeDuplicates) {
                throw PhoneControlException(
                    PhoneStepOutcome.Error(
                        PhoneErrorCode.AMBIGUOUS,
                        "Multiple apps match “CloneApp” — refusing to guess",
                        ControlLayer.Internal,
                        candidates = listOf(
                            dev.icode.mobile.domain.phone.PhoneCandidate("com.example.a", "CloneApp", "com.example.a.Main"),
                            dev.icode.mobile.domain.phone.PhoneCandidate("com.example.b", "CloneApp", "com.example.b.Main"),
                        ),
                    ),
                )
            }
            val pkg = request.packageName ?: if (request.label.equals("WhatsApp", true)) "com.whatsapp" else "com.example.target"
            done += "launch(${request.packageName ?: request.label ?: request.action})"
            return LaunchResult(
                mode = if (request.resolveOnly) "resolve" else "package",
                summary = if (request.resolveOnly) "Resolved $pkg" else "Opened $pkg",
                launchedPackage = pkg,
                verified = !request.resolveOnly,
                foregroundPackage = pkg,
            )
        }
        override suspend fun openLink(link: String) = "Opened $link".also { done += it }
        override suspend fun openSettings(name: String, app: String?) = "Opened $name".also { done += it }
        override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot {
            markedPictureRequested = marked
            highDetailPictureRequested = highDetail
            return PhoneShot(byteArrayOf(7), 540, 1280, 0.5f)
        }
        override suspend fun clear() {
            done += "clear"
        }
        override fun finish(what: PhoneFinish) {
            finished = what
        }
    }

    private val phone = FakePhone()
    private var handedOver: String? = null
    private val step = AssistantStep { why -> handedOver = why }
    private val tools = PhoneTools(phone, step).all().associateBy { it.name }

    private fun tool(name: String): AssistantTool = tools.getValue(name)
    private fun call(id: String, tool: String) = AssistantCall(id, tool, "{}", tool, AssistantToolKind.Change)
    private fun args(vararg pairs: Pair<String, Any>) = JSONObject(pairs.toMap())

    @Test fun `reading never acts, and the screen is the model's text`() = runBlocking {
        assertEquals(AssistantToolKind.Read, tool("phone_screen").kind)
        val text = tool("phone_screen").run(JSONObject())
        assertTrue(text.startsWith("Screen 1 · WhatsApp (com.whatsapp)"))
        assertTrue(text.contains("[2] button \"Send\" · tap"))
        assertTrue(phone.done.isEmpty())
        assertNull(step.take())
    }

    @Test fun `only a reply's last act reads the screen after it, in its own result`() = runBlocking {
        step.calls = listOf(call("a", "phone_tap"), call("b", "phone_type"), call("c", "read_file"))
        step.current = step.calls[0]
        assertEquals("Tapped", tool("phone_tap").run(args("element" to 1)))
        step.current = step.calls[1]
        val typed = tool("phone_type").run(args("element" to 1, "text" to "on my way", "submit" to true))
        assertTrue(typed.startsWith("Tapped\n\nScreen 1"))
        // Each act clears iCode's panel off the screen first.
        assertEquals(listOf("clear", "Tap(hold=false, doubleTap=false) on 1", "clear", "Type(text=on my way, replace=true, submit=true) on 1"), phone.done)
        assertEquals(1, phone.reads)
    }

    @Test fun `a picture goes with the step when asked or when nothing reads, for a model that sees, and taps map back`() = runBlocking {
        assertTrue(tool("phone_look").run(JSONObject()).contains("does not see pictures"))
        assertNull(step.take())
        step.seesPictures = true
        assertTrue(tool("phone_look").run(JSONObject()).contains("540×1280"))
        assertEquals(listOf<Byte>(7), step.take()!!.bytes.toList())
        phone.screenNow = phone.screenNow.copy(elements = emptyList())
        tool("phone_screen").run(JSONObject())
        assertTrue(step.take() != null)
        tool("phone_tap").run(args("x" to 100, "y" to 200))
        assertEquals("Tapped (200, 400)", phone.done.last())
    }

    @Test fun `each act names the app it is in for the gate, from the screen or its own words`() = runBlocking {
        tool("phone_screen").run(JSONObject())
        fun app(name: String, vararg pairs: Pair<String, Any>) =
            (tool(name) as AssistantPlaceActor).place(args(*pairs))?.let { it.name to it.root.removePrefix("app:") }
        assertEquals("WhatsApp" to "com.whatsapp", app("phone_tap", "element" to 2))
        assertEquals("WhatsApp" to "com.whatsapp", app("phone_open_app", "name" to "WhatsApp"))
        assertEquals("Settings" to "com.android.settings", app("phone_open", "settings" to "Wi-Fi"))
        assertEquals("Links" to "links", app("phone_open", "link" to "https://example.com"))
        assertEquals("WhatsApp" to "com.whatsapp", app("phone_key", "key" to "back"))
        assertEquals("com.android.systemui", app("phone_key", "key" to "home")!!.second)
        assertEquals("Tap [2] “Send”", tool("phone_tap").summary(args("element" to 2)))
        assertEquals("Type “hi” into [1] “Alex” and submit", tool("phone_type").summary(args("element" to 1, "text" to "hi", "submit" to true)))
        assertFalse(tools.values.filter { it.kind == AssistantToolKind.Read }.any { it is AssistantPlaceActor })
    }

    @Test fun `a refusal and phone control off reach the model as what the user can do`() = runBlocking {
        val refused = runCatching { tool("phone_tap").run(args("element" to 9)) }.exceptionOrNull()
        assertTrue(refused is AssistantToolException && refused.message!!.contains("permission dialog"))
        // It brings the screen as it is now, so the model goes on without a call to read it.
        assertTrue(refused!!.message!!.contains("[2] button \"Send\" · tap"))
        assertEquals(1, phone.reads)
        assertNull(step.take())
        phone.on = false
        val off = runCatching { tool("phone_screen").run(JSONObject()) }.exceptionOrNull()
        assertTrue(off is PhoneControlNeededException && off.message!!.contains("Phone control is off"))
    }

    @Test fun `a refusal is pictured again when the model was working from a picture`() = runBlocking {
        step.seesPictures = true
        tool("phone_look").run(JSONObject())
        assertTrue(step.take() != null)
        phone.gone = true
        val moved = runCatching { tool("phone_tap").run(args("x" to 100, "y" to 200)) }.exceptionOrNull()
        assertTrue(moved!!.message!!.startsWith("[SCREEN_CHANGED]") && moved.message!!.contains("A picture of the screen"))
        assertTrue(step.take() != null)
        phone.gone = false
        tool("phone_tap").run(args("x" to 100, "y" to 200))
        assertEquals("Tapped (200, 400)", phone.done.last())
    }

    @Test fun `every tool that acts on the phone builds on what the last one did`() {
        val acting = tools.values.filter { it.kind == AssistantToolKind.Change }
        assertTrue(acting.size > 10)
        assertTrue(acting.all { it.buildsOn == ON_THE_PHONE })
        assertNull(tool("phone_screen").buildsOn)
    }

    @Test fun `a hand-over waits for the user, then reads the screen`() = runBlocking {
        val text = tool("phone_hand_over").run(args("reason" to "Type your password"))
        assertEquals("Type your password", handedOver)
        assertTrue(text.startsWith("The user says they are done.\n\nScreen 1"))
    }

    @Test fun `scrolls, keys and places go as asked, and what is not one is said`() = runBlocking {
        tool("phone_scroll").run(args("direction" to "down"))
        tool("phone_scroll").run(args("direction" to "Up", "element" to 1))
        tool("phone_key").run(args("key" to "quick_settings"))
        tool("phone_open").run(args("settings" to "Bluetooth"))
        tool("phone_open").run(args("settings" to "App info", "app" to "WhatsApp"))
        assertEquals(listOf("swipe Down", "Scroll(direction=Up, distance=Medium, count=1) on 1", "Pressed quick settings", "Opened Bluetooth", "Opened App info"), phone.done.filter { it != "clear" })
        assertTrue(runCatching { tool("phone_scroll").run(args("direction" to "sideways")) }.exceptionOrNull()!!.message!!.contains("up, down, left or right"))
    }

    @Test fun `phone_done says what the user sees after, without acting or clearing`() = runBlocking {
        assertEquals(AssistantToolKind.Read, tool("phone_done").kind)
        assertTrue(tool("phone_done").run(args("show" to "Answer")).contains("iCode's panel"))
        assertEquals(PhoneFinish.Answer, phone.finished)
        tool("phone_done").run(args("show" to "app"))
        assertEquals(PhoneFinish.App, phone.finished)
        assertTrue(runCatching { tool("phone_done").run(args("show" to "both")) }.exceptionOrNull()!!.message!!.contains("app or answer"))
        assertTrue(phone.done.isEmpty())
    }

    @Test fun `browser tools support double tap, focused typing, drag, slider, pinch, wait, and editor keys`() = runBlocking {
        phone.screenNow = PhoneScreen(
            id = 1,
            app = "com.android.chrome",
            title = "Chrome",
            elements = listOf(element(1, "Volume", "com.android.chrome")),
            keyboard = false,
            web = true,
        )
        step.seesPictures = true
        tool("phone_look").run(JSONObject())
        assertTrue(phone.markedPictureRequested)
        assertTrue(step.take() != null)

        tool("phone_tap").run(args("element" to 1, "double_tap" to true))
        tool("phone_type").run(args("text" to "hello", "submit" to true))
        tool("phone_drag").run(args("element" to 1, "percent" to 75))
        // Refresh picture before coordinate drag and pinch (non-picture trailing screen clears stale shots).
        tool("phone_look").run(JSONObject())
        step.take()
        tool("phone_drag").run(args("x1" to 100, "y1" to 200, "x2" to 300, "y2" to 200, "hold_start" to true))
        tool("phone_look").run(JSONObject())
        step.take()
        tool("phone_pinch").run(args("x" to 200, "y" to 400, "scale" to 2.0))
        tool("phone_key").run(args("key" to "enter"))
        val waited = tool("phone_wait").run(args("seconds" to 2))

        assertTrue(waited.startsWith("Waited 2s\n\nScreen "))
        assertTrue(phone.done.contains("Tap(hold=false, doubleTap=true) on 1"))
        assertTrue(phone.done.contains("typeFocused(hello, replace=true, submit=true)"))
        assertTrue(phone.done.contains("Progress(fraction=0.75) on 1"))
        assertTrue(phone.done.contains("drag(200,400->600,400,hold=600)"))
        assertTrue(phone.done.contains("pinch(400,800,2.0)"))
        assertTrue(phone.done.contains("Pressed enter"))
        assertTrue(phone.done.contains("wait 2"))
        // Editor/browser keys belong to the active browser app, not Android SystemUI.
        val keyPlace = (tool("phone_key") as AssistantPlaceActor).place(args("key" to "refresh"))
        assertEquals("app:com.android.chrome", keyPlace?.root)
    }

    @Test fun `unchanged screen triggers explicit note and automatic SoM visual recovery, and stale shots invalidate`() = runBlocking {
        step.seesPictures = true
        tool("phone_look").run(JSONObject())
        step.take()
        // A plain phone_screen supersedes the earlier screenshot so stale x/y cannot be tapped.
        tool("phone_screen").run(JSONObject())
        val stale = runCatching { tool("phone_tap").run(args("x" to 10, "y" to 10)) }.exceptionOrNull()
        assertTrue(stale is AssistantToolException && stale.message!!.contains("Look at the screen first"))

        // When an action leaves the screen identical, PhoneTools flags it and auto-attaches a marked picture.
        val result = tool("phone_tap").run(args("element" to 1))
        assertTrue(result.contains("screen did not visibly change"))
        assertTrue(step.take() != null)
        assertTrue(phone.markedPictureRequested)
    }

    @Test fun `a press that arrived and changed nothing is not to be pressed again`() = runBlocking {
        tool("phone_screen").run(JSONObject())
        phone.proof = PhoneProof.Reported
        val arrived = tool("phone_tap").run(args("element" to 1))
        assertTrue(arrived, "the press arrived, but the screen did not visibly change" in arrived && "Do not press again" in arrived)
    }

    @Test fun `an act that is not confirmed holds back those after it, and is told with the screen when it is the last`() = runBlocking {
        tool("phone_screen").run(JSONObject())
        phone.proof = PhoneProof.None
        val (first, second) = listOf("1", "2").map { AssistantCall(it, "phone_tap", "{}", "Tap", AssistantToolKind.Change) }
        step.calls = listOf(first, second)
        step.current = first
        val held = runCatching { tool("phone_tap").run(args("element" to 1)) }.exceptionOrNull()
        assertTrue(held is AssistantToolException && "Screen " in held.message!!)
        step.current = second
        assertTrue("Screen " in tool("phone_tap").run(args("element" to 2)))
    }

    @Test fun `opaque canvas terminal auto-attaches high-detail picture or reports honestly when text-only`() = runBlocking {
        val opaqueTerminal = PhoneElement(
            number = 1,
            role = "terminal",
            label = "",
            states = listOf("focused"),
            abilities = setOf(PhoneAbility.Type),
            bounds = PhoneBounds(0, 100, 1080, 1800),
            app = "com.sonelli.juicessh",
            path = listOf(0, 0),
            terminal = true,
            terminalOutput = "",
        )
        phone.screenNow = PhoneScreen(1, "com.sonelli.juicessh", "JuiceSSH", listOf(opaqueTerminal), keyboard = false)

        step.seesPictures = false
        val textOnly = tool("phone_screen").run(JSONObject())
        assertTrue(textOnly.contains("canvas with no accessibility text"))
        assertNull(step.take())

        step.seesPictures = true
        val withVision = tool("phone_screen").run(JSONObject())
        assertTrue(withVision.contains("read it directly from the picture"))
        assertTrue(phone.highDetailPictureRequested)
        assertTrue(step.take() != null)
    }

    @Test fun `dropdown expanding without popup options triggers automatic visual capture`() = runBlocking {
        step.seesPictures = true
        val collapsed = PhoneElement(1, "dropdown", "Area", listOf("collapsed"), setOf(PhoneAbility.Tap), PhoneBounds(40, 800, 900, 900), "com.android.chrome", listOf(0, 0), inWeb = true)
        phone.screenNow = PhoneScreen(1, "com.android.chrome", "Chrome", listOf(collapsed), keyboard = false, web = true)
        tool("phone_screen").run(JSONObject())

        // Simulate tapping the dropdown so it flips to expanded without adding any popup options to the tree.
        phone.screenNow = phone.screenNow.copy(elements = listOf(collapsed.copy(states = listOf("expanded"))))
        val result = tool("phone_tap").run(args("element" to 1))
        assertTrue("Expected opaque popup hint, got: $result", result.contains("dropdown expanded without exposing options"))
        assertTrue(step.take() != null)
    }

    @Test fun `new PhoneTools session resets prior turn target app`() {
        assertEquals(1, phone.resetCount)
        PhoneTools(phone, step)
        assertEquals(2, phone.resetCount)
    }

    @Test fun `phone_capabilities reports matrix, deferred P1-P2 honestly, redacted audit, and is exposed to MCP agents`() = runBlocking {
        val audit = dev.icode.mobile.data.phone.PhoneAuditLog()
        val auditedPhone = object : PhoneControl by phone {
            override val shizukuReady = true
            override val audit = audit
        }
        val capTools = PhoneTools(auditedPhone, step).all()
        val capTool = capTools.first { it.name == "phone_capabilities" }
        assertTrue(dev.icode.mobile.data.agents.AgentMcpBridge.filterSuperpowerTools(capTools).any { it.name == "phone_capabilities" })

        audit.record(
            dev.icode.mobile.domain.phone.ControlLayer.Internal,
            "phone_clipboard",
            "text/plain · 9 chars (redacted)",
            dev.icode.mobile.domain.phone.ControlTier.Confirm,
            dev.icode.mobile.domain.phone.VerificationClass.ReadBack,
            "ok",
        )
        val report = capTool.run(args("include_audit" to true))
        assertTrue(report.contains("shizuku=ready"))
        assertTrue(report.contains("settings_device_state [Internal · Ready] tool=phone_settings"))
        assertTrue(report.contains("notifications_access [Internal · Ready] tool=phone_notifications"))
        assertTrue(report.contains("media_file_query [Internal · Ready] tool=phone_media"))
        assertTrue(report.contains("package_management_ops [Internal · Ready] tool=phone_package_ops"))
        assertTrue(report.contains("clipboard_read: confirm"))
        assertTrue(report.contains("Recent audit (redacted):"))
        assertTrue(report.contains("text/plain · 9 chars (redacted)"))
    }

    @Test fun `phone_foreground returns identity with zero screen reads, and no act asks for a version of the screen`() = runBlocking {
        assertTrue(dev.icode.mobile.data.agents.AgentMcpBridge.filterSuperpowerTools(tools.values.toList()).any { it.name == "phone_foreground" })
        val fg = tool("phone_foreground").run(JSONObject())
        assertEquals(0, phone.reads)
        assertTrue(fg.contains("package: com.whatsapp"))
        assertTrue(fg.contains("activity: com.whatsapp.HomeActivity"))
        assertFalse(fg.contains("version"))
        assertTrue(tools.values.none { tool -> tool.parameters.any { it.name == "snapshot_version" } })
        // A saved chat, or an agent that learned the old tools, may still send one: the control decides, not the number.
        assertTrue(tool("phone_tap").run(args("element" to 1, "snapshot_version" to 3)).startsWith("Tapped"))
    }

    @Test fun `phone_packages reports duplicates honestly with zero screen reads and records audit`() = runBlocking {
        val audit = dev.icode.mobile.data.phone.PhoneAuditLog()
        val auditedPhone = object : PhoneControl by phone {
            override val audit = audit
        }
        val pkgTools = PhoneTools(auditedPhone, step).all()
        assertTrue(dev.icode.mobile.data.agents.AgentMcpBridge.filterSuperpowerTools(pkgTools).any { it.name == "phone_packages" })
        val out = pkgTools.first { it.name == "phone_packages" }.run(args("query" to "CloneApp"))
        assertEquals(0, phone.reads)
        assertTrue(out.contains("visibility_complete: false"))
        assertTrue(out.contains("duplicates:"))
        assertTrue(out.contains("com.example.a, com.example.b"))
        assertTrue(audit.entries().any { it.tool == "phone_packages" && it.outcome == "ok" })
    }

    @Test fun `phone_launch disambiguates duplicates, verifies canonical launches, and is exposed to MCP agents`() = runBlocking {
        assertTrue(dev.icode.mobile.data.agents.AgentMcpBridge.filterSuperpowerTools(tools.values.toList()).any { it.name == "phone_launch" })
        val ambig = runCatching { tool("phone_launch").run(args("label" to "CloneApp")) }.exceptionOrNull()
        assertTrue(ambig is AssistantToolException && ambig.message!!.startsWith("[AMBIGUOUS]"))
        assertTrue(ambig!!.message!!.contains("com.example.a") && ambig.message!!.contains("com.example.b"))

        val ok = tool("phone_launch").run(args("package_name" to "com.whatsapp"))
        assertEquals(0, phone.reads)
        assertTrue(ok.contains("Opened com.whatsapp"))
        assertTrue(ok.contains("verified: true"))
        assertEquals("WhatsApp", (tool("phone_launch") as AssistantPlaceActor).place(args("package_name" to "com.whatsapp"))?.name)
        assertNull((tool("phone_launch") as AssistantPlaceActor).place(args("action" to "view", "resolve_only" to true)))
    }

    @Test fun `a launch asks about what it opens, not about an app it does not read`() {
        fun root(vararg pairs: Pair<String, Any>) = (tool("phone_launch") as AssistantPlaceActor).place(args(*pairs))?.root
        assertEquals("app:com.android.settings", root("settings" to "Wi-Fi", "package_name" to "com.whatsapp"))
        assertEquals("app:com.other", root("component" to "com.other/.Main", "package_name" to "com.whatsapp"))
        assertEquals("app:com.whatsapp", root("component" to ".Main", "package_name" to "com.whatsapp"))
        assertEquals("app:com.whatsapp", root("action" to "send", "package_name" to "com.whatsapp"))
        assertEquals("app:links", root("data_uri" to "https://example.com"))
    }

    @Test fun `a call is stopped by the one step the user set to Never`() = runBlocking {
        val internal = PhoneInternalTools(phone, step) { AgentPolicy(phoneTiers = PhonePolicyCategory.defaults() + (PhonePolicyCategory.AppLaunch to ControlTier.Never)) }
        val steps = JSONObject("""{"steps":[{"act":"tap","element":1},{"act":"open","app":"Maps"}]}""")
        val refused = runCatching { internal.narrateAndAudit("phone_act", steps, "Act") { "ran" } }.exceptionOrNull()
        assertTrue(refused!!.message!!.startsWith("[PERMISSION_DENIED] App & component launch"))
        assertEquals("ran", internal.narrateAndAudit("phone_act", JSONObject("""{"steps":[{"act":"tap","element":1}]}"""), "Act") { "ran" })
        assertTrue(runCatching { internal.checkRoute("phone_new") }.exceptionOrNull() is AssistantToolException)
    }

    @Test fun `a control further down is named, and a password typed there is not shown`() {
        val secret = PhoneElement(9, "field", "Password", listOf("password"), setOf(PhoneAbility.Type), PhoneBounds(0, 3000, 100, 3001), "com.bank", listOf(0, 9))
        phone.latest = PhoneScreen(1, "com.whatsapp", null, emptyList(), keyboard = false, below = listOf(secret))
        assertEquals("Type (7 chars) into [9] “Password”", tool("phone_type").summary(args("element" to 9, "text" to "hunter2")))
        assertEquals("app:com.bank", (tool("phone_type") as AssistantPlaceActor).place(args("element" to 9, "text" to "hunter2"))?.root)
    }

    @Test fun `an act before any screen was read asks about the app in front`() {
        fun root(name: String, vararg pairs: Pair<String, Any>) = (tool(name) as AssistantPlaceActor).place(args(*pairs))?.root
        assertNull(root("phone_type", "text" to "hi"))
        phone.appInFront = "com.whatsapp"
        assertEquals("app:com.whatsapp", root("phone_type", "text" to "hi"))
        assertEquals("app:com.whatsapp", root("phone_scroll", "direction" to "down"))
        assertNull("an app nobody knows is not the one in front", root("phone_open_app", "name" to "Nothing"))
    }

    @Test fun `phone_clipboard supports round-trip, undo, BACKGROUND_RESTRICTED, redacts audit, and is exposed to MCP`() = runBlocking {
        val secret = "otp-code-773311"
        val audit = dev.icode.mobile.data.phone.PhoneAuditLog()
        val auditedPhone = object : PhoneControl by phone {
            override val audit = audit
        }
        val clipTools = PhoneTools(auditedPhone, step).all()
        val clipTool = clipTools.first { it.name == "phone_clipboard" }
        assertTrue(dev.icode.mobile.data.agents.AgentMcpBridge.filterSuperpowerTools(clipTools).any { it.name == "phone_clipboard" })

        val writeOut = clipTool.run(args("action" to "set", "text" to secret, "sensitive" to true))
        assertFalse(writeOut.contains(secret))
        assertTrue(writeOut.contains("verified: true"))
        assertTrue(clipTool.summary(args("action" to "set", "text" to secret)).contains("redacted"))
        assertFalse(clipTool.summary(args("action" to "set", "text" to secret)).contains(secret))
        assertTrue(audit.entries().all { !it.target.contains(secret) && !it.detail.contains(secret) })

        val readOut = clipTool.run(args("action" to "get"))
        assertTrue(readOut.contains(secret))
        clipTool.run(args("action" to "clear"))
        assertEquals("Clipboard is empty.", clipTool.run(args("action" to "get")))
        clipTool.run(args("action" to "undo"))
        assertTrue(clipTool.run(args("action" to "get")).contains(secret))

        phone.clipboardForeground = false
        val bg = runCatching { clipTool.run(args("action" to "get")) }.exceptionOrNull()
        assertTrue(bg is AssistantToolException && bg.message!!.startsWith("[BACKGROUND_RESTRICTED]"))
    }

    @Test fun `MCP single-call step without calls list still appends settled Screen inline`() = runBlocking {
        step.calls = emptyList()
        step.current = call("mcp-1", "phone_tap")
        val tapped = tool("phone_tap").run(args("element" to 1))
        assertTrue("Expected inline settled Screen after MCP phone_tap, got: $tapped", tapped.contains("Screen 1 · WhatsApp"))

        step.current = call("mcp-2", "phone_scroll")
        val scrolled = tool("phone_scroll").run(args("direction" to "down", "count" to 2))
        assertTrue("Expected inline settled Screen after MCP phone_scroll, got: $scrolled", Regex("""Screen \d+ · WhatsApp""").containsMatchIn(scrolled))
    }

    @Test fun `audit summaries redact typed text and URI secrets, live router enforces Never tier, and capture maps error codes`() = runBlocking {
        val secret = "SuperSecret123!"
        val pwElement = PhoneElement(1, "field", "Password", listOf("password"), setOf(PhoneAbility.Type), PhoneBounds(0, 0, 100, 50), "com.example", listOf(0, 0))
        val pwScreen = PhoneScreen(1, "com.example", "Login", listOf(pwElement), keyboard = false)
        assertFalse(PhoneSummaries.auditSummary("phone_type", args("element" to 1, "text" to secret), pwScreen).contains(secret))
        assertTrue(PhoneSummaries.auditSummary("phone_type", args("element" to 1, "text" to secret), pwScreen).contains("15 chars"))
        assertFalse(PhoneSummaries.of("phone_type", args("element" to 1, "text" to secret), pwScreen).contains(secret))
        assertEquals("https://example.com/auth", PhoneSummaries.sanitizeUri("https://user:pass@example.com/auth?token=abc#frag"))
        assertEquals("tel:(redacted)", PhoneSummaries.sanitizeUri("tel:+15551234567"))
        assertFalse(PhoneSummaries.auditSummary("phone_open", args("link" to "https://example.com/cb?code=secret"), pwScreen).contains("secret"))

        val audit = dev.icode.mobile.data.phone.PhoneAuditLog()
        val auditedPhone = object : PhoneControl by phone {
            override val audit = audit
            override val isScreenLocked = false
        }
        val neverPolicy = dev.icode.mobile.domain.AgentPolicy(
            phoneTiers = dev.icode.mobile.domain.phone.PhonePolicyCategory.defaults() + (dev.icode.mobile.domain.phone.PhonePolicyCategory.UiInteraction to dev.icode.mobile.domain.phone.ControlTier.Never),
        )
        val blockedTools = PhoneTools(auditedPhone, step) { neverPolicy }.all().associateBy { it.name }
        val blocked = runCatching { blockedTools.getValue("phone_type").run(args("element" to 1, "text" to secret)) }.exceptionOrNull()
        assertTrue(blocked is AssistantToolException && blocked.message!!.startsWith("[PERMISSION_DENIED]"))
        assertTrue(audit.entries().all { !it.target.contains(secret) && !it.detail.contains(secret) })

        assertEquals("the window is secure", dev.icode.mobile.data.phone.PhoneCapture.describeError(android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW))
        assertEquals("Android screenshot rate limit was hit", dev.icode.mobile.data.phone.PhoneCapture.describeError(android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT))
        assertEquals("accessibility screenshot permission is unavailable", dev.icode.mobile.data.phone.PhoneCapture.describeError(android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS))
        assertTrue(dev.icode.mobile.data.phone.PhoneCapture.describeError(99).contains("99"))
    }
}
