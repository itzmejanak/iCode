package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantAllowed
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantPlaceActor
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTools
import dev.icode.mobile.data.assistant.PhoneControlNeededException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.data.phone.PhoneGestures
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The nine phone tools (docs/phone-control-engine.md, 6), over a phone that writes down what it is asked. */
class PhoneToolSetTest {
    private class NotedPhone : PhoneControl {
        val done = mutableListOf<String>()
        var steps = emptyList<PhoneStep>()
        val carries = mutableListOf<PhoneCarry>()
        var launched: LaunchRequest? = null
        var refusedApp: String? = null
        var stopped: String? = null
        var interrupted = false
        var text: String? = "all of it"
        var finished: PhoneFinish? = null
        override var on = true
        override var latest: PhoneScreen? = null
        override var appInFront: String? = "com.chat"
        override fun label(packageName: String) = packageName.substringAfterLast('.').replaceFirstChar(Char::uppercase)
        override fun appNamed(name: String) = mapOf("Chat" to "com.chat", "Booking.com" to "com.booking")[name]?.let { name to it }
        override suspend fun screen(settle: Boolean): PhoneScreen {
            done += "screen"
            val field = PhoneElement(1, "field", "Name", emptyList(), setOf(PhoneAbility.Type), PhoneBounds(0, 0, 9, 9), "com.chat", listOf(0, 1))
            return PhoneScreen(done.size, "com.chat", "Chat", listOf(field, field.copy(number = 3, role = "button", label = "Send ${done.size}", abilities = setOf(PhoneAbility.Tap), path = listOf(0, 3))), keyboard = false).also { latest = it }
        }
        override suspend fun foreground() = ForegroundSnapshot("com.chat", "Chat", activity = "com.chat.Main", screenLocked = false)
        override suspend fun textOf(number: Int) = text
        override suspend fun runSteps(steps: List<PhoneStep>, carry: PhoneCarry, refusal: (app: String) -> String?): PhoneBatchReport {
            done += "steps"; this.steps = steps; carries += carry; refusedApp = refusal("com.other")
            if (interrupted) return PhoneBatchReport(0, steps.size, emptyList(), interrupted = true)
            return PhoneBatchReport(if (stopped == null) steps.size else 0, steps.size, if (stopped == null) steps.map { "did it" } else emptyList(), stopped)
        }
        override suspend fun launch(request: LaunchRequest): LaunchResult { done += "launch"; launched = request; return LaunchResult("package", "Opened it") }
        override suspend fun packages(query: PackageCatalogQuery) = PackageCatalogResult(emptyList(), 0, true, PackageVisibilitySource.PackageManagerQueries).also { done += "packages ${query.query}" }
        override suspend fun waitFor(seconds: Int) = "Waited ${seconds}s"
        override suspend fun picture(marked: Boolean, highDetail: Boolean) = PhoneShot(byteArrayOf(7), 540, 1280, 0.5f)
        override suspend fun clear() = Unit
        override fun finish(what: PhoneFinish) { finished = what }
        override suspend fun act(number: Int, act: PhoneAct): String = error("goes by steps")
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean): String = error("goes by steps")
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean): String = error("goes by steps")
        override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String = error("goes by steps")
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long): String = error("goes by steps")
        override suspend fun pinch(x: Int, y: Int, scale: Float): String = error("goes by steps")
        override suspend fun key(key: PhoneKey): String = error("goes by steps")
        override suspend fun openApp(name: String): String = error("goes by requests")
        override suspend fun openLink(link: String): String = error("goes by requests")
        override suspend fun openSettings(name: String, app: String?): String = error("goes by requests")
    }

    private val phone = NotedPhone()
    private val step = AssistantStep().apply { seesPictures = true }
    private val tools = PhoneToolSet(phone, step).all().associateBy { it.name }

    private fun run(tool: String, json: String): String = runBlocking { tools.getValue(tool).run(JSONObject(json)) }
    private fun refused(tool: String, json: String): String = (runCatching { run(tool, json) }.exceptionOrNull() as? AssistantToolException)?.message ?: error("$tool $json was not refused")
    private fun acted(vararg steps: String): List<PhoneStep> { run("phone_act", """{"steps":[${steps.joinToString()}]}"""); return phone.steps }

    @Test fun `nine tools take over from all that there were`() {
        assertEquals(listOf("phone_see", "phone_act", "phone_open", "phone_apps", "phone_clipboard", "phone_notifications", "phone_media", "phone_settings", "phone_hand_over"), tools.keys.toList())
    }

    @Test fun `while phone control is off the same nine are offered, and those for the screen say that they ask for it`() = runBlocking {
        phone.on = false
        val off = PhoneToolSet(phone, step).all()
        assertEquals(tools.keys.toList(), off.map { it.name })
        assertEquals(listOf("phone_see", "phone_act"), off.filter { "Phone Control is off now" in it.description }.map { it.name })
        assertEquals(listOf("phone_see", "phone_act"), off.filter { runCatching { it.ready() }.exceptionOrNull() is PhoneControlNeededException }.map { it.name })
        assertTrue("nor does it say so while it is on", tools.values.none { "Phone Control is off" in it.description })
        val handed = mutableListOf<String>()
        val hand = PhoneToolSet(phone, AssistantStep { handed += it }).all().last()
        assertEquals("waiting for the user needs no screen", "The user says they are done.", hand.run(JSONObject("""{"reason":"Pay"}""")))
        assertEquals(listOf("Pay"), handed)
        assertTrue(phone.done.isEmpty())
    }

    /** Where each field of the old tools went: "tool field", or "tool step field", or in brackets why there is none. */
    private val places: Map<String, Map<String, String>> = mapOf(
        "phone_capabilities" to mapOf("filter" to "(icode_setup, 5.9)", "include_audit" to "(icode_setup, 5.9)"),
        "phone_foreground" to emptyMap(), "phone_screen" to emptyMap(), "phone_look" to emptyMap(),
        "phone_done" to mapOf("show" to "phone_act finish"),
        "phone_wait" to mapOf("seconds" to "phone_see seconds"),
        "phone_tap" to listOf("element", "x", "y", "hold", "double_tap").associateWith { "phone_act steps $it" } + ("finish" to "phone_act finish"),
        "phone_type" to listOf("text", "element", "x", "y", "replace", "submit").associateWith { "phone_act steps $it" } + ("finish" to "phone_act finish"),
        "phone_fill" to mapOf("fields" to "phone_act steps", "tap_after" to "phone_act steps element", "finish" to "phone_act finish"),
        "phone_actions" to mapOf("steps" to "phone_act steps", "finish" to "phone_act finish"),
        "phone_scroll" to listOf("direction", "element", "distance", "count", "capture_along").associateWith { "phone_act steps $it" } + ("finish" to "phone_act finish"),
        "phone_drag" to listOf("element", "percent", "direction", "distance", "x2", "y2", "duration_ms", "hold_start").associateWith { "phone_act steps $it" } + mapOf("x1" to "phone_act steps x", "y1" to "phone_act steps y"),
        "phone_pinch" to listOf("x", "y", "scale").associateWith { "phone_act steps $it" },
        "phone_key" to mapOf("key" to "phone_act steps key", "finish" to "phone_act finish"),
        "phone_open_app" to mapOf("name" to "phone_open app", "finish" to "phone_open finish"),
        "phone_open" to listOf("link", "settings", "app", "finish").associateWith { "phone_open $it" },
        "phone_launch" to listOf("action", "categories", "mime_type", "extras", "settings", "chooser_title").associateWith { "phone_open $it" } + listOf("package_name", "component", "label", "settings_app").associateWith { "phone_open app" } +
            mapOf("data_uri" to "phone_open link", "file_path" to "phone_open file", "resolve_only" to "phone_open check", "probe_duplicates" to "phone_open check", "use_chooser" to "phone_open chooser", "verify_foreground" to "(the screen comes back)"),
        "phone_packages" to listOf("query", "package_name", "include_non_launcher", "include_system", "use_shizuku", "force_refresh", "limit").associateWith { "phone_apps $it" },
        "phone_package_ops" to listOf("action", "package_name", "apk_path", "expected_installed", "expected_version_code", "verify").associateWith { "phone_apps $it" },
    )

    @Test fun `the chat has words of its own for each of them`() {
        tools.keys.forEach { assertTrue(it, AssistantToolName.canonical(it) != null) }
    }

    @Test fun `every field of the old tools has a place in the new ones`() {
        fun fieldsOf(tool: AssistantTool): Set<String> = tool.parameters.flatMap { field ->
            val inside = (field.type as? AssistantParameterType.Items)?.of as? AssistantParameterType.Fields
            listOf("${tool.name} ${field.name}") + inside?.fields.orEmpty().map { "${tool.name} ${field.name} ${it.name}" }
        }.toSet()
        val there = tools.values.flatMap(::fieldsOf).toSet()
        PhoneTools(phone, step).all().filterNot { it.name in tools && it.name != "phone_open" }.forEach { old ->
            val kept = places[old.name] ?: error("${old.name} has no place")
            assertEquals(old.name, old.parameters.map { it.name }.toSet(), kept.keys)
            kept.forEach { (field, place) -> assertTrue("${old.name}.$field: $place", place.startsWith("(") || place in there) }
        }
        // What phone_actions could do in a step, a step still can.
        val steps = PhoneTools(phone, step).all().first { it.name == "phone_actions" }.parameters.first { it.name == "steps" }
        ((steps.type as AssistantParameterType.Items).of as AssistantParameterType.Fields).fields.forEach { assertTrue(it.name, "phone_act steps ${it.name}" in there) }
    }

    @Test fun `each step is read as what it says`() {
        run("phone_see", """{"show":"picture"}""")
        assertEquals(
            listOf(
                PhoneStep.Tap(3), PhoneStep.Tap(PhoneAim.Words("Next"), hold = true), PhoneStep.Tap(3, doubleTap = true), PhoneStep.TapAt(20, 40),
                PhoneStep.Type(1, "Ann"), PhoneStep.Type(PhoneAim.Words("Name"), " B", replace = false, submit = true), PhoneStep.TypeHere("ls", submit = true),
                PhoneStep.Choose(PhoneAim.Words("Country"), "Norway"), PhoneStep.Pick("Norway"), PhoneStep.Slide(PhoneAim.Number(1), 40),
            ),
            acted(
                """{"act":"tap","element":3}""", """{"act":"tap","find":"Next","hold":true}""", """{"act":" Tap ","element":3,"double_tap":true}""", """{"act":"tap","x":10,"y":20}""",
                """{"act":"type","element":1,"text":"Ann"}""", """{"act":"type","find":"Name","text":" B","replace":false,"submit":true}""", """{"act":"type","text":"ls","submit":true}""",
                """{"act":"choose","find":"Country","option":"Norway"}""", """{"act":"choose","option":" Norway "}""", """{"act":"slide","element":1,"percent":40}""",
            ),
        )
        assertEquals(
            listOf(
                PhoneStep.Scroll(PhoneDirection.Down), PhoneStep.Scroll(PhoneDirection.Up, 1, PhoneScrollDistance.Small, 2, capture = true), PhoneStep.Scroll(PhoneDirection.Up, null, PhoneScrollDistance.Large, 1, capture = false),
                PhoneStep.ScrollTo("Person 20", PhoneDirection.Down), PhoneStep.ScrollTo("Top", PhoneDirection.Up, 1),
                PhoneStep.Key(PhoneKey.Back), PhoneStep.Wait(1), PhoneStep.Wait(5), PhoneStep.Until("Sent", 10), PhoneStep.Until("Sent"),
                PhoneStep.Copy(PhoneAim.Number(3), "town"), PhoneStep.Paste(PhoneAim.Number(1), "town", replace = false),
                PhoneStep.Open(LaunchRequest(packageName = "com.chat")), PhoneStep.Open(LaunchRequest(settings = "Wi-Fi")),
            ),
            acted(
                """{"act":"scroll","direction":"down"}""", """{"act":"scroll","element":1,"direction":"up","distance":"small","count":2}""", """{"act":"scroll","direction":"up","distance":"large","capture_along":false}""",
                """{"act":"scroll","until":"Person 20"}""", """{"act":"scroll","element":1,"direction":"up","until":" Top "}""",
                """{"act":"key","key":"back"}""", """{"act":"wait"}""", """{"act":"wait","seconds":5}""", """{"act":"wait","until":"Sent","seconds":10}""", """{"act":"wait","until":"Sent"}""",
                """{"act":"copy","element":3,"name":"town"}""", """{"act":"paste","element":1,"name":"town","replace":false}""",
                """{"act":"open","app":"Chat"}""", """{"act":"open","settings":"Wi-Fi"}""",
            ),
        )
        run("phone_see", """{"show":"picture"}""")
        assertEquals(
            listOf(PhoneStep.Drag(2, 4, 6, 8, PhoneGestures.SWIPE_MILLIS), PhoneStep.Drag(2, 4, 6, 8, 900L, PhoneGestures.HOLD_MILLIS), PhoneStep.Pinch(2, 4, 2f)),
            acted("""{"act":"drag","x":1,"y":2,"x2":3,"y2":4}""", """{"act":"drag","x":1,"y":2,"x2":3,"y2":4,"duration_ms":900,"hold_start":true}""", """{"act":"pinch","x":1,"y":2,"scale":2}"""),
        )
    }

    @Test fun `what is written wrongly is said, and nothing is touched`() {
        mapOf(
            """{"act":"tap"}""" to "steps[0] (tap) needs element, a control's number, or find, its words, or x and y of the picture",
            """{"act":"tap","element":3,"find":"Send"}""" to "steps[0] (tap) has both element and find: give the one that is meant",
            """{"act":"tap","element":3,"x":1,"y":1}""" to "steps[0] (tap) has both a control and a point: give the one that is meant",
            """{"act":"tap","element":0}""" to "steps[0] (tap) element is a control's number",
            """{"act":"tap","x":1,"y":1}""" to "Look at the screen first: x and y are the picture's",
            """{"act":"type","element":1}""" to "steps[0] (type) needs text",
            """{"act":"slide","element":1,"percent":101}""" to "steps[0] (slide) percent is 0 to 100",
            """{"act":"slide","element":1}""" to "steps[0] (slide) percent is 0 to 100",
            """{"act":"choose","element":1}""" to "steps[0] (choose) needs option",
            """{"act":"scroll"}""" to "steps[0] (scroll) needs direction",
            """{"act":"scroll","until":"Ann","direction":"north"}""" to "steps[0] (scroll) goes up, down, left or right",
            """{"act":"wait","seconds":6}""" to "steps[0] (wait) seconds is 1 to 5",
            """{"act":"copy","element":1}""" to "steps[0] (copy) needs name",
            """{"act":"open","app":"Chat","check":"handlers"}""" to "steps[0] (open) only opens: check with phone_open",
            """{"act":"open"}""" to "Say what to open: app, link, settings, file or action",
            """{"act":"open","link":"https://a.b","settings":"Wi-Fi"}""" to "Give settings, or a link, action or file, not both",
            """{"element":1}""" to "steps[0] act is one of tap, type, choose, slide, scroll, key, open, wait, copy, paste, drag, pinch",
        ).forEach { (json, why) -> assertTrue("$json: ${refused("phone_act", """{"steps":[$json]}""")}", refused("phone_act", """{"steps":[$json]}""").startsWith(why)) }
        refused("phone_act", "{}"); refused("phone_act", """{"steps":[]}"""); refused("phone_act", """{"steps":[1]}""")
        assertTrue("steps" !in phone.done && "launch" !in phone.done)
        val blind = PhoneToolSet(phone, AssistantStep()).all(includeVision = false).first { it.name == "phone_act" }
        assertTrue(runCatching { runBlocking { blind.run(JSONObject("""{"steps":[{"act":"tap","x":1,"y":1}]}""")) } }.exceptionOrNull()!!.message!!.startsWith("steps[0] (tap) needs a picture, and this model does not see any"))
    }

    @Test fun `an act gives the screen back, one that stopped is a refusal with the screen, and it says how it ends`() {
        val out = run("phone_act", """{"steps":[{"act":"tap","find":"Send"}],"finish":"app"}""")
        assertTrue(out, out.startsWith("Completed 1/1 steps:\n- did it") && "[3] button \"Send" in out)
        assertEquals(PhoneFinish.App, phone.finished)
        phone.stopped = "step 1: gone"
        val why = refused("phone_act", """{"steps":[{"act":"tap","element":3}]}""")
        assertTrue(why, why.startsWith("Completed 0/1 steps (stopped early: step 1: gone)") && "[3] button" in why)
    }

    @Test fun `a number stands for what was read, words can go first`() {
        assertEquals(listOf("screen", "steps"), run("phone_act", """{"steps":[{"act":"tap","find":"Send"}]}""").let { phone.done.take(2) })
        phone.done.clear(); phone.latest = null
        run("phone_act", """{"steps":[{"act":"tap","element":3}]}""")
        assertEquals("the phone refuses what nobody has read", "steps", phone.done.first())
    }

    @Test fun `what one turn copied no other can paste`() {
        val copy = """{"steps":[{"act":"copy","element":1,"name":"a"}]}"""
        run("phone_act", copy); run("phone_act", copy)
        val other = PhoneToolSet(phone, step).all().first { it.name == "phone_act" }
        runBlocking { other.run(JSONObject(copy)) }
        assertTrue(phone.carries[0] === phone.carries[1])
        assertFalse(phone.carries[0] === phone.carries[2])
    }

    @Test fun `it acts in the app in front and in what it opens, and asks nothing to wait`() {
        val act = tools.getValue("phone_act") as AssistantPlaceActor
        fun places(vararg steps: String) = act.places(JSONObject("""{"steps":[${steps.joinToString()}]}""")).map { it.root }
        val tap = """{"act":"tap","find":"Send"}"""
        assertEquals(listOf("app:com.chat"), places(tap, """{"act":"type","element":1,"text":"a"}"""))
        assertEquals(listOf("app:com.chat", "app:com.booking"), places(tap, """{"act":"open","app":"Booking.com"}""", tap))
        assertEquals("what comes after is in the app that was opened", listOf("app:com.booking"), places("""{"act":" OPEN ","app":"Booking.com"}""", tap))
        assertEquals("opening alone, or to look at it, asks nothing", emptyList<String>(), places("""{"act":"open","app":"Booking.com"}""", """{"act":"wait","until":"Search"}"""))
        assertEquals(listOf("app:links"), places("""{"act":"open","link":"https://a.b"}"""))
        assertEquals(listOf("app:com.android.systemui"), places("""{"act":"key","key":"home"}"""))
        assertEquals(emptyList<String>(), places("""{"act":"wait","until":"Sent"}"""))
        runBlocking { withContext(AssistantAllowed { it.root == "app:com.chat" }) { tools.getValue("phone_act").run(JSONObject("""{"steps":[$tap]}""")) } }
        assertEquals("Other is in front now, and the user was not asked about acting there. Go on with a new call", phone.refusedApp)
        runBlocking { withContext(AssistantAllowed { true }) { tools.getValue("phone_act").run(JSONObject("""{"steps":[$tap]}""")) } }
        assertNull(phone.refusedApp)
    }

    @Test fun `seeing gives the screen, its picture, what is in front, or one text in full`() {
        assertTrue(run("phone_see", "{}").startsWith("Screen "))
        assertTrue("A picture of the screen" in run("phone_see", """{"show":"picture"}"""))
        assertTrue(run("phone_see", """{"show":"app"}""").startsWith("package: com.chat"))
        assertEquals("[1] says, in full (9 characters):\nall of it", run("phone_see", """{"element":1}"""))
        phone.text = "a".repeat(20_005)
        assertTrue(run("phone_see", """{"element":1}""").endsWith("(and 5 characters more: copy and paste in phone_act take all of it)"))
        phone.text = "a".repeat(10_000)
        assertTrue("(A browser shows no more than this" in run("phone_see", """{"element":1}"""))
        phone.text = null
        assertEquals("[1] is a password: it is not read", refused("phone_see", """{"element":1}"""))
        assertTrue(run("phone_see", """{"seconds":10}""").startsWith("Waited 10s\n\nScreen"))
        assertTrue(run("phone_see", """{"until":"Sent","seconds":7}""").startsWith("did it\n\nScreen"))
        assertEquals(listOf(PhoneStep.Until("Sent", 7)), phone.steps)
        phone.stopped = "step 1: “Sent” did not appear within 5 s"
        assertTrue("not an error: the screen is what was asked for", run("phone_see", """{"until":"Sent"}""").startsWith("“Sent” did not appear within 5 s\n\nScreen"))
        phone.interrupted = true
        assertTrue("the user took the phone while it waited", "[USER_INTERRUPTED]" in run("phone_see", """{"until":"Sent"}"""))
        refused("phone_see", """{"seconds":11}"""); refused("phone_see", """{"show":"all"}""")
    }

    @Test fun `opening finds out what is meant, and gives the screen`() {
        fun request(json: String): LaunchRequest { run("phone_open", json); return phone.launched!! }
        assertTrue("[3] button" in run("phone_open", """{"app":"Chat","finish":"app"}"""))
        assertEquals(PhoneFinish.App, phone.finished)
        assertEquals("the app that was asked about is the one that opens", LaunchRequest(packageName = "com.chat"), phone.launched)
        assertEquals("a name that is not clear is left to the launcher, which refuses it", LaunchRequest(label = "Notes"), request("""{"app":"Notes"}"""))
        assertEquals(LaunchRequest(packageName = "org.other.app"), request("""{"app":"org.other.app"}"""))
        assertEquals("an app of that name goes first", LaunchRequest(packageName = "com.booking"), request("""{"app":"Booking.com"}"""))
        assertEquals(LaunchRequest(component = "com.chat/.Main"), request("""{"app":"com.chat/.Main"}"""))
        assertEquals(LaunchRequest(dataUri = "https://a.b", useChooser = true), request("""{"link":"https://a.b"}"""))
        assertEquals(LaunchRequest(dataUri = "https://a.b", packageName = "org.other.app"), request("""{"link":"https://a.b","app":"org.other.app","chooser":false}"""))
        assertEquals(LaunchRequest(settings = "App info", settingsApp = "Chat"), request("""{"settings":"App info","app":"Chat"}"""))
        assertEquals(
            LaunchRequest(action = "insert", mimeType = "vnd.x", categories = listOf("a", "b"), extras = mapOf("n" to LaunchExtraValue.IntValue(1)), chooserTitle = "Which"),
            request("""{"action":"insert","mime_type":"vnd.x","categories":"a, b","extras":"{\"n\":1}","chooser_title":"Which"}"""),
        )
        assertEquals(LaunchRequest(filePath = "/a/b.txt"), request("""{"file":"/a/b.txt"}"""))
        phone.done.clear()
        assertFalse("Screen " in run("phone_open", """{"app":"Chat","check":"handlers"}"""))
        assertTrue(phone.launched!!.resolveOnly && "screen" !in phone.done)
        run("phone_open", """{"app":"Chat","check":"duplicates"}""")
        assertEquals(LaunchRequest(label = "Chat", probeDuplicates = true), phone.launched)
        phone.on = false; phone.done.clear()
        assertEquals("without phone control it opens, and there is no screen to give", listOf("launch"), run("phone_open", """{"app":"Chat"}""").let { phone.done })
    }

    @Test fun `a link that goes to an app is asked about as that app, whichever way it is named`() {
        val open = tools.getValue("phone_open") as AssistantPlaceActor
        fun place(json: String) = open.place(JSONObject(json))?.root
        assertEquals("app:links", place("""{"link":"https://a.b"}"""))
        assertEquals("app:com.booking", place("""{"link":"https://a.b","app":"Booking.com"}"""))
        assertEquals("app:org.other.app", place("""{"link":"https://a.b","app":"org.other.app"}"""))
        assertEquals("app:org.other.app", place("""{"link":"https://a.b","app":"org.other.app/.Main"}"""))
        assertEquals("an app nobody knows is not opened, so it is not named", "app:links", place("""{"link":"https://a.b","app":"Nothing"}"""))
        assertEquals("app:com.android.settings", place("""{"settings":"App info","app":"Chat"}"""))
        assertNull(place("""{"link":"https://a.b","check":"handlers"}"""))
    }

    @Test fun `looking up apps is offered where nothing may be changed, and is never asked about there`() {
        val apps = tools.getValue("phone_apps")
        assertEquals(AssistantToolKind.Read, apps.kindOf(JSONObject("""{"query":"a"}""")))
        assertEquals(AssistantToolKind.Read, apps.kindOf(JSONObject("""{"action":" List "}""")))
        listOf("install", "uninstall", "force_stop", "app_info", "inspect", "verify_state", "other").forEach { assertEquals(it, AssistantToolKind.Change, apps.kindOf(JSONObject("""{"action":"$it"}"""))) }
        run("phone_apps", """{"query":"a"}""")
        assertEquals("packages a", phone.done.last())
        val plan = AssistantTools.offered(AssistantMode.Plan, apps)!!
        assertEquals(AssistantToolKind.Read, plan.kind)
        assertTrue("action" !in plan.parameters.map(AssistantParameter::name))
        assertTrue(runCatching { runBlocking { plan.run(JSONObject("""{"action":"uninstall","package_name":"com.chat"}""")) } }.exceptionOrNull() is AssistantToolException)
        assertEquals(listOf("phone_see", "phone_apps", "phone_media", "phone_hand_over"), tools.values.mapNotNull { AssistantTools.offered(AssistantMode.Ask, it) }.map { it.name })
        assertTrue(AssistantTools.offered(AssistantMode.Code, apps) === apps)
    }

    @Test fun `the old phone_open takes nothing from the new one that would ask for less`() {
        val old = PhoneTools(phone, step).all().first { it.name == "phone_open" }
        assertTrue(runCatching { runBlocking { old.run(JSONObject("""{"link":"https://a.b","check":"handlers"}""")) } }.exceptionOrNull()!!.message!!.startsWith("phone_open has no “check” here"))
    }

    @Test fun `what the user is asked about is said in words, without the text that is typed`() {
        fun words(tool: String, json: String) = tools.getValue(tool).summary(JSONObject(json))
        run("phone_see", "{}")
        val type = """{"steps":[{"act":"type","element":1,"text":"secret"}]}"""
        assertEquals("Type “secret” into [1] “Name”", words("phone_act", type))
        assertEquals("Type (6 chars) into [1] “Name”", PhoneSummaries.auditSummary("phone_act", JSONObject(type), phone.latest))
        assertEquals("Tap “Next”", words("phone_act", """{"steps":[{"act":"tap","find":"Next"}]}"""))
        assertEquals("Set [1] “Name” to 40%", words("phone_act", """{"steps":[{"act":"slide","element":1,"percent":40}]}"""))
        assertEquals("Choose “Norway” in “Country”", words("phone_act", """{"steps":[{"act":"choose","find":"Country","option":"Norway"}]}"""))
        assertEquals("Choose “Norway” in a list", words("phone_act", """{"steps":[{"act":"choose","option":"Norway"}]}"""))
        assertEquals("Scroll the screen to “Person 20”", words("phone_act", """{"steps":[{"act":"scroll","until":"Person 20"}]}"""))
        assertEquals("Run 2 phone actions", words("phone_act", """{"steps":[{"act":"tap","element":1},{"act":"wait"}]}"""))
        assertEquals("Open Chat", words("phone_open", """{"app":"Chat"}"""))
        assertEquals("Open https://a.b/c", words("phone_open", """{"link":"https://me:pw@a.b/c?token=1"}"""))
        assertEquals("Open App info of Chat", words("phone_open", """{"settings":"App info","app":"Chat"}"""))
        assertEquals("Check which apps can open https://a.b", words("phone_open", """{"link":"https://a.b","check":"handlers"}"""))
        assertEquals("Remove Chat", words("phone_apps", """{"action":"uninstall","package_name":"com.chat"}"""))
    }

    @Test fun `step by step means one step`() {
        val one = PhoneToolSet(phone, step, PhoneBatchCapacity.StepByStep).all().first { it.name == "phone_act" }
        assertTrue("one step per call" in one.description)
        assertEquals(1, PhoneBatchCapacity.StepByStep.most)
        assertEquals("a form as big as phone_fill took, and its button", PhoneBatchCapacity.Auto.maxFields + 1, PhoneBatchCapacity.Auto.most)
    }
}
