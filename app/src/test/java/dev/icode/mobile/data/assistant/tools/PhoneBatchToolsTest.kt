package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantAllowed
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBatchReport
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCarry
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneStep
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBatchToolsTest {
    private class StubPhone : PhoneControl {
        var filled: List<PhoneFieldEntry> = emptyList()
        var tapAfter: Int? = null
        var ranSteps: List<PhoneStep> = emptyList()
        /** What the batch would be told of coming to another app. */
        var refusedApp: String? = null
        var lastAct: Pair<Int, PhoneAct>? = null
        var finished: PhoneFinish? = null
        var screenReads = 0
        var rechecks = 0
        var screenOnRecheck: PhoneScreen? = null
        override val on = true
        override var latest: PhoneScreen? = PhoneScreen(
            id = 1,
            app = "com.android.chrome",
            title = "Form",
            elements = listOf(
                PhoneElement(1, "field", "Name", listOf("empty"), setOf(PhoneAbility.Type), PhoneBounds(0, 0, 100, 40), "com.android.chrome", listOf(0, 1), inWeb = true),
                PhoneElement(2, "field", "Email", listOf("empty"), setOf(PhoneAbility.Type), PhoneBounds(0, 50, 100, 90), "com.android.chrome", listOf(0, 2), inWeb = true),
                PhoneElement(3, "button", "Submit", emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(0, 100, 100, 140), "com.android.chrome", listOf(0, 3), inWeb = true),
            ),
            keyboard = false,
            web = true,
        )

        override fun label(packageName: String) = "Chrome"
        override fun appNamed(name: String): Pair<String, String>? = null
        override suspend fun screen(settle: Boolean): PhoneScreen {
            screenReads++
            return latest!!.copy(id = screenReads + 1).also { latest = it }
        }
        override suspend fun recheckScreen(): PhoneScreen {
            rechecks++
            return (screenOnRecheck ?: latest!!).copy(id = screenReads + rechecks + 1).also { latest = it }
        }
        override suspend fun act(number: Int, act: PhoneAct): String {
            lastAct = number to act
            return "OK"
        }
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean) = "OK"
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean) = "OK"
        override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int) = "OK"
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long) = "OK"
        override suspend fun pinch(x: Int, y: Int, scale: Float) = "OK"
        override suspend fun waitFor(seconds: Int) = "Waited"
        override suspend fun key(key: PhoneKey) = "Pressed"
        override suspend fun openApp(name: String) = "Opened"
        override suspend fun openLink(link: String) = "Opened"
        override suspend fun openSettings(name: String, app: String?) = "Opened"
        override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = null
        override suspend fun clear() = Unit
        override fun finish(what: PhoneFinish) { finished = what }

        override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?): PhoneBatchReport {
            filled = fields
            this.tapAfter = tapAfter
            return PhoneBatchReport(fields.size + if (tapAfter != null) 1 else 0, fields.size + if (tapAfter != null) 1 else 0, listOf("[1] Name: ok", "[2] Email: ok"))
        }

        override suspend fun runSteps(steps: List<PhoneStep>, carry: PhoneCarry, refusal: (app: String) -> String?): PhoneBatchReport {
            refusedApp = refusal("com.launcher")
            ranSteps = steps
            return PhoneBatchReport(1, steps.size, listOf("[3] Submit: Tapped"), stoppedReason = "after step 1: unexpected modal dialog appeared")
        }
    }

    @Test fun `phone_fill executes multi-field batch and applies inline finish`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_fill" }
        val args = JSONObject(
            """{"fields":[{"element":1,"text":"Alex"},{"element":2,"text":"a@b.dev","replace":false}],"tap_after":3,"finish":"app"}""",
        )

        val out = tool.run(args)
        assertEquals(listOf(PhoneFieldEntry(1, "Alex", true), PhoneFieldEntry(2, "a@b.dev", false)), phone.filled)
        assertEquals(3, phone.tapAfter)
        assertEquals(PhoneFinish.App, phone.finished)
        assertEquals(1, phone.screenReads)
        assertTrue(out.contains("Completed 3/3 steps"))
    }

    @Test fun `a batch may go on in an app the user allowed, not in another, and anywhere when nothing is asked`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_actions" }
        val args = JSONObject("""{"steps":[{"act":"key","key":"home"},{"act":"tap","element":1}]}""")
        runCatching { withContext(AssistantAllowed { it.root == "app:com.chat" }) { tool.run(args) } }
        assertTrue(phone.refusedApp!!.endsWith("is in front now, and the user was not asked about acting there. Go on with a new call"))
        runCatching { withContext(AssistantAllowed { it.root == "app:com.launcher" }) { tool.run(args) } }
        assertNull(phone.refusedApp)
        runCatching { tool.run(args) }
        assertNull(phone.refusedApp)
    }

    @Test fun `phone_actions parses typed steps and surfaces early surprise abort`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_actions" }
        val args = JSONObject(
            """{"steps":[{"act":"tap","element":3},{"act":"type","element":1,"text":"hi"},{"act":"scroll","direction":"down"},{"act":"key","key":"enter"},{"act":"wait","seconds":2}]}""",
        )

        // A batch that stopped early did not do what it was asked: the model reads it as failed, with the screen.
        val out = (runCatching { tool.run(args) }.exceptionOrNull() as AssistantToolException).message!!
        assertEquals(5, phone.ranSteps.size)
        assertTrue(phone.ranSteps[0] is PhoneStep.Tap)
        assertTrue(phone.ranSteps[1] is PhoneStep.Type)
        assertEquals(PhoneStep.Scroll(PhoneDirection.Down, null), phone.ranSteps[2])
        assertEquals(PhoneStep.Key(PhoneKey.Enter), phone.ranSteps[3])
        assertEquals(PhoneStep.Wait(2), phone.ranSteps[4])
        assertTrue(out.contains("stopped early: after step 1: unexpected modal dialog appeared"))
        assertTrue(out.contains("[3] button \"Submit\""))
    }

    @Test fun `invalid finish value is refused cleanly`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_tap" }
        val err = runCatching { tool.run(JSONObject("""{"element":3,"finish":"invalid"}""")) }.exceptionOrNull()
        assertTrue(err is AssistantToolException)
    }

    @Test fun `text-only models omit vision tools and get honest non-vision recovery guidance`() = runBlocking {
        val phone = StubPhone()
        val step = AssistantStep().apply { seesPictures = false }
        val tools = PhoneTools(phone, step).all(includeVision = false)
        assertFalse(tools.any { it.name == "phone_look" })
        assertFalse(tools.any { it.name == "phone_pinch" })

        val tap = tools.first { it.name == "phone_tap" }
        val out = tap.run(JSONObject("""{"element":3}"""))
        assertEquals(1, phone.rechecks)
        assertTrue(out.contains("scroll wheel/picker"))
        assertFalse(out.contains("inspect the picture"))
    }

    @Test fun `late animation recheck clears false no-op when animation finishes`() = runBlocking {
        val phone = StubPhone()
        phone.screenOnRecheck = phone.latest!!.copy(
            elements = phone.latest!!.elements.map { if (it.number == 3) it.copy(label = "AM") else it },
        )
        val step = AssistantStep().apply { seesPictures = false }
        val tap = PhoneTools(phone, step).all(includeVision = false).first { it.name == "phone_tap" }
        val out = tap.run(JSONObject("""{"element":3}"""))
        assertEquals(1, phone.rechecks)
        assertTrue(out.contains("Delta: appeared: \"AM\""))
        assertFalse(out.contains("did not visibly change"))
    }

    @Test fun `precision scroll and directional element drag route with distance and count`() = runBlocking {
        val phone = StubPhone()
        val tools = PhoneTools(phone, AssistantStep()).all(includeVision = false)
        tools.first { it.name == "phone_scroll" }.run(JSONObject("""{"element":1,"direction":"down","distance":"small","count":3}"""))
        assertEquals(1 to PhoneAct.Scroll(PhoneDirection.Down, PhoneScrollDistance.Small, 3), phone.lastAct)

        tools.first { it.name == "phone_drag" }.run(JSONObject("""{"element":1,"direction":"up","distance":"large"}"""))
        assertEquals(1 to PhoneAct.Scroll(PhoneDirection.Up, PhoneScrollDistance.Large, 1), phone.lastAct)

        val box = PhoneBounds(0, 0, 300, 600)
        val small = PhoneSwipes.inside(box, PhoneDirection.Down, PhoneScrollDistance.Small)
        val large = PhoneSwipes.inside(box, PhoneDirection.Down, PhoneScrollDistance.Large)
        assertTrue((small.y1 - small.y2) < (large.y1 - large.y2))
    }

    @Test fun `out-of-range count and wait seconds are rejected instead of silently clamped`() = runBlocking {
        val phone = StubPhone()
        val tools = PhoneTools(phone, AssistantStep()).all(includeVision = false)
        assertTrue(runCatching { tools.first { it.name == "phone_scroll" }.run(JSONObject("""{"direction":"down","count":50}""")) }.exceptionOrNull() is AssistantToolException)
        assertTrue(runCatching { tools.first { it.name == "phone_actions" }.run(JSONObject("""{"steps":[{"act":"wait","seconds":60}]}""")) }.exceptionOrNull() is AssistantToolException)
        assertTrue(runCatching { tools.first { it.name == "phone_wait" }.run(JSONObject("""{"seconds":99}""")) }.exceptionOrNull() is AssistantToolException)
    }
}
