package dev.icode.mobile.domain.phone

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a batch goes on, and when it stops: with a phone that does what each test says. */
class PhoneEngineTest {
    private var now = 0L
    private val phone = Phone()

    @Test
    fun `every step is done, and each that shows on the screen is proven before the next`() = runBlocking {
        val run = run(type(1), PhoneStep.Scroll(PhoneDirection.Down), type(2, submit = true), tap(3))
        assertEquals(listOf("act type 1", "act scroll", "prove scroll briefly", "act type 2", "prove type 2 briefly", "act tap 3", "prove tap 3"), phone.log)
        assertEquals(4, run.report.completed)
        assertNull(run.report.stoppedReason)
        assertEquals("rests since the last step was proven", 900L, run.restsAt)
    }

    @Test
    fun `a permission dialog that appears on the way is not touched, nor is anything after it`() = runBlocking {
        phone.onAct = { if (it == "tap 2") throw PhoneException("That is Android's permission dialog: only the user answers it") }
        val run = run(tap(1), tap(2), type(3))
        assertTrue("act type 3" !in phone.log && "prove tap 2" !in phone.log)
        assertEquals(1, run.report.completed)
        assertEquals("step 2: That is Android's permission dialog: only the user answers it", run.report.stoppedReason)
        assertNull("what is on the screen was not waited for", run.restsAt)
    }

    @Test
    fun `a tap that is not confirmed ends the batch and is not counted`() = runBlocking {
        phone.proofs["tap 1"] = PhoneProof.None
        val run = run(tap(1), type(2))
        assertEquals(listOf("act tap 1", "prove tap 1 briefly"), phone.log)
        assertEquals(0, run.report.completed)
        assertEquals("step 1: [1] c1: did tap 1", run.report.stoppedReason)
    }

    @Test
    fun `a control that is not there stops it before the first is touched, one on the screen a key leads to is looked for then`() = runBlocking {
        phone.missing += 2
        assertTrue(runCatching { run(tap(1), tap(2)) }.exceptionOrNull() is PhoneException)
        assertTrue(phone.log.isEmpty())
        phone.onArrival = { phone.missing.clear() }
        val run = run(tap(1), PhoneStep.Key(PhoneKey.Back), tap(2))
        assertEquals(3, run.report.completed)
        assertEquals(listOf("prove key Back briefly", "arrived", "act tap 2"), phone.log.subList(3, 6))
    }

    @Test
    fun `a field that lost its text again keeps the button from being tapped, and is told of at the end`() = runBlocking {
        phone.lost["type 1"] = { { "" } }
        val sent = run(type(1), type(2), tap(3))
        assertTrue("act tap 3" !in phone.log)
        assertTrue(sent.report.stoppedReason!!.startsWith("step 3: [1] c1 lost its text again"))
        assertEquals("[1] c1 did not keep the text", run(type(1), type(2)).report.stoppedReason)
    }

    @Test
    fun `a field written twice has to hold the second text, not the first`() = runBlocking {
        var writes = 0
        phone.onAct = { if (it == "type 1") writes++ }
        // Each text is gone as soon as the next one is written.
        phone.lost["type 1"] = { val mine = writes; { if (writes == mine) null else "the later text" } }
        val run = run(type(1), type(1), tap(2))
        assertNull(run.report.stoppedReason)
        assertEquals(3, run.report.completed)
        phone.lost["type 1"] = { { "" } }
        assertEquals("[1] c1 did not keep the text", run(type(1), type(1)).report.stoppedReason)
    }

    @Test
    fun `its time counts from what was last proven, and there is an end to that too`() = runBlocking {
        phone.onAct = { now += 5_000L }
        assertNull("each text was read back", run(type(1), type(2), type(3), type(4)).report.stoppedReason)
        val idle = run(*Array(4) { PhoneStep.Wait(5) })
        assertEquals("waiting proves nothing", 3, idle.report.completed)
        assertEquals("its time was up", idle.report.stoppedReason)
        val long = run(*Array(12) { type(it + 1) })
        assertEquals(9, long.report.completed)
        assertEquals("its time was up", long.report.stoppedReason)
    }

    @Test
    fun `it says how far it was when the user stops it`() = runBlocking {
        phone.onAct = { if (it == "type 2") throw CancellationException("stopped") }
        assertTrue(runCatching { run(type(1), type(2)) }.exceptionOrNull() is CancellationException)
        assertEquals("1/2", phone.interrupted)
    }

    @Test
    fun `a control told by its words is waited for, and one told by its number is not`() = runBlocking {
        phone.shows(button(1, "Search"))
        phone.onAct = { if (it == "tap 1") phone.shows(button(1, "Search"), then = listOf(field(7, "Search apps"))) else if (it == "type 7") phone.shows(field(7, "Search apps"), then = listOf(button(9, "Chess"))) }
        val run = run(tap(1), PhoneStep.Type(said("Search"), "chess"), PhoneStep.Tap(said("Chess")))
        assertNull(run.report.stoppedReason)
        assertEquals(listOf("act tap 1", "act type 7", "act tap 9"), phone.log.filter { it.startsWith("act") })
        assertEquals("[9] c9: did tap 9", run.report.steps.last())
    }

    @Test
    fun `on a page that still loads the first step waits too, also a moment longer than the page says so`() = runBlocking {
        phone.loads()
        phone.onChange = { if (now >= 2_000L) phone.shows() ; if (now >= 2_500L) phone.shows(button(9, "Save")) }
        assertEquals("[9] c9: did tap 9", run(PhoneStep.Tap(said("Save"))).report.steps.single())
        phone.onChange = {}
        phone.loads()
        now = 0
        assertEquals("step 1: Nothing to tap says “Save”", run(PhoneStep.Tap(said("Save"))).report.stoppedReason)
        assertTrue("$now", now in 4_000L..6_000L)
    }

    @Test
    fun `none or two that say it stop it untouched, the first step without a long wait`() = runBlocking {
        phone.shows(button(1, "Follow"), button(2, "Follow"), button(3, "Save as draft"))
        assertEquals("step 1: 2 controls say “Follow”: [1] Follow, [2] Follow. Give the number of the one that is meant", run(PhoneStep.Tap(said("Follow"))).report.stoppedReason)
        assertTrue("$now", now in 1L..1_000L)
        now = 0
        assertEquals("step 1: Nothing to tap says “Save”, only [3] Save as draft comes near", run(PhoneStep.Tap(said("Save"))).report.stoppedReason)
        assertTrue("$now", now in 1L..1_000L)
        now = 0
        assertEquals("step 2: Nothing to tap says “Save”, only [3] Save as draft comes near", run(tap(3), PhoneStep.Tap(said("Save"))).report.stoppedReason)
        assertTrue("$now", now in 4_000L..6_000L)
        now = 0
        assertTrue(run(tap(3), PhoneStep.Tap(said("Follow"))).report.stoppedReason!!.startsWith("step 2: 2 controls say"))
        assertTrue("$now", now in 1L..1_000L)
        assertEquals(listOf("act tap 3", "act tap 3"), phone.log.filter { it.startsWith("act") })
    }

    @Test
    fun `points of the picture, a slider and the focused field are steps like the others`() = runBlocking {
        val run = run(PhoneStep.TapAt(5, 6), PhoneStep.TypeHere("a"), PhoneStep.TypeHere("b", submit = true), PhoneStep.Slide(PhoneAim.Number(2), 40), PhoneStep.Drag(1, 2, 3, 4, 350L), PhoneStep.Pinch(5, 5, 2f), type(3))
        assertNull(run.report.stoppedReason)
        assertEquals(
            listOf("act tap at 5,6", "prove tap at 5,6 briefly", "act type here a", "act type here b", "prove type here b briefly", "act slide 2 to 40", "prove slide 2 to 40 briefly", "act drag", "prove drag briefly", "act pinch", "prove pinch briefly", "act type 3", "prove type 3"),
            phone.log,
        )
    }

    @Test
    fun `a point is not touched once the screen has moved away under it`() = runBlocking {
        listOf(PhoneStep.Scroll(PhoneDirection.Down), PhoneStep.ScrollTo("Anna", PhoneDirection.Down), PhoneStep.Key(PhoneKey.Back), PhoneStep.Open(LaunchRequest(label = "Chess"))).forEach { moves ->
            val refused = runCatching { run(tap(1), moves, PhoneStep.TapAt(5, 6)) }.exceptionOrNull()
            assertTrue("$moves: $refused", refused is PhoneException && refused.message!!.startsWith("Step 2 moves the screen"))
        }
        assertTrue("nothing was touched", phone.log.isEmpty())
        assertNull(run(PhoneStep.TapAt(5, 6), PhoneStep.Scroll(PhoneDirection.Down)).report.stoppedReason)
    }

    @Test
    fun `a point is not tapped either once a field above has lost its text`() = runBlocking {
        phone.lost["type 1"] = { { "" } }
        assertTrue(run(type(1), PhoneStep.TapAt(5, 6)).report.stoppedReason!!.startsWith("step 2: [1] c1 lost its text again"))
        assertTrue(phone.log.none { it.startsWith("act tap") })
    }

    @Test
    fun `a scroll that tells what went by names its list, one that does not is an act on it`() = runBlocking {
        run(PhoneStep.Scroll(PhoneDirection.Down, element = 4, capture = true), PhoneStep.Scroll(PhoneDirection.Down, element = 4))
        assertEquals(listOf("act sweep 4", "act scroll Down"), phone.log.filter { it.startsWith("act") })
    }

    @Test
    fun `words never press again what was pressed just before`() = runBlocking {
        phone.shows(button(1, "Next"))
        val twice = run(PhoneStep.Tap(said("Next")), PhoneStep.Tap(said("Next")))
        assertEquals("step 2: “Next” is still only [1], which was tapped just before: give its number to tap it again", twice.report.stoppedReason)
        assertEquals("nor after a rest", 2, run(PhoneStep.Tap(said("Next")), PhoneStep.Wait(1), PhoneStep.Tap(said("Next"))).report.completed)
        phone.onAct = { if (it == "tap 1") phone.shows(button(1, "Next"), then = listOf(button(2, "Next"))) }
        assertEquals(2, run(PhoneStep.Tap(said("Next")), PhoneStep.Tap(said("Next"))).report.completed)
        phone.onAct = {}
        phone.shows(button(1, "Next"), field(4, "Name"))
        assertEquals("another page of the same form", 3, run(PhoneStep.Tap(said("Next")), type(4), PhoneStep.Tap(said("Next"))).report.completed)
    }

    @Test
    fun `nothing is done by its words in an app the user was not asked about`() = runBlocking {
        phone.shows(button(1, "Allow").copy(app = "com.permissions"))
        val run = PhoneEngine { now }.run(listOf(PhoneStep.Tap(said("Allow"))), phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertEquals("step 1: com.permissions was not asked about", run.report.stoppedReason)
        assertTrue(phone.log.none { it.startsWith("act") })
    }

    @Test
    fun `a text goes from one control to another whole and exact, also in a later call`() = runBlocking {
        val long = List(400) { "Line $it, “näh”, नमस्ते, 👋" }.joinToString("\n")
        val carry = PhoneCarry()
        phone.texts[1] = long
        val run = PhoneEngine { now }.run(listOf(PhoneStep.Copy(PhoneAim.Number(1), "note"), PhoneStep.Paste(PhoneAim.Number(2), "note")), phone, carry)
        assertEquals(listOf("[1] c1: copied ${long.length} characters as “note”", "[2] c2: pasted “note”: did type 2"), run.report.steps)
        assertEquals(listOf(long), phone.typed)
        assertEquals(1, PhoneEngine { now }.run(listOf(PhoneStep.Paste(PhoneAim.Number(3), "note", submit = true)), phone, carry).report.completed)
        assertEquals(listOf(long, long), phone.typed)
        assertTrue("what was copied is not told", "Line 1" !in run.report.format() && "नमस्ते" !in run.report.format())
    }

    @Test
    fun `a password is not copied, nor nothing, and no form is begun for a text that is not there`() = runBlocking {
        phone.texts[1] = null
        assertEquals("step 1: A password is not copied: the user types it", run(PhoneStep.Copy(PhoneAim.Number(1), "a")).report.stoppedReason)
        phone.texts[1] = ""
        assertEquals("step 1: There is no text in it to copy", run(PhoneStep.Copy(PhoneAim.Number(1), "a")).report.stoppedReason)
        phone.log.clear()
        val carry = PhoneCarry().apply { keep("street", "Main road") }
        val missing = runCatching { PhoneEngine { now }.run(listOf(type(1), PhoneStep.Paste(PhoneAim.Number(2), "town")), phone, carry) }
        assertEquals("Nothing was copied as “town”, only as “street”", missing.exceptionOrNull()?.message)
        assertEquals("another turn's texts are not this one's", "Nothing was copied as “street”", runCatching { run(PhoneStep.Paste(PhoneAim.Number(2), "street")) }.exceptionOrNull()?.message)
        assertTrue(phone.log.isEmpty())
    }

    @Test
    fun `a pasted text that is gone again keeps the button from being tapped`() = runBlocking {
        phone.texts[1] = "Main road"
        phone.lost["type 2"] = { { "" } }
        val run = run(PhoneStep.Copy(PhoneAim.Number(1), "a"), PhoneStep.Paste(PhoneAim.Number(2), "a"), tap(3))
        assertTrue(run.report.stoppedReason!!.startsWith("step 3: [2] c2 lost its text again"))
    }

    @Test
    fun `a wait ends when the words are there, or stops the batch when they do not come`() = runBlocking {
        phone.shows(button(1, "Send"))
        phone.onAct = { if (it == "tap 1") phone.shows(button(1, "Send"), then = listOf(button(5, "Message sent"))) }
        val sent = run(tap(1), PhoneStep.Until("sent"), type(1))
        assertEquals(3, sent.report.completed)
        assertEquals("“sent” is there: [5] Message sent", sent.report.steps[1])
        now = 0
        phone.onAct = {}
        val never = run(PhoneStep.Until("Paid", seconds = 3), tap(1))
        assertEquals("step 1: “Paid” did not appear within 3 s", never.report.stoppedReason)
        assertEquals(3_000L, now)
        assertEquals("as often as something changes, not without rest", 1, phone.log.count { it == "act tap 1" })
    }

    @Test
    fun `an option is chosen in the list that opens, and the control says it`() = runBlocking {
        phone.dropDown(listOf("Small", "Medium", "Large"), size = 3)
        val run = run(PhoneStep.Choose(PhoneAim.Number(1), "large"), type(8))
        assertNull(run.report.stoppedReason)
        assertEquals("[1] c1: chose “large”", run.report.steps.first())
        assertEquals("Large · Size", phone.screen.element(1)?.label)
        phone.log.clear()
        assertEquals("[1] c1: “large” was chosen already", run(PhoneStep.Choose(PhoneAim.Number(1), "large")).report.steps.single())
        assertTrue(phone.log.none { it.startsWith("act") })
    }

    @Test
    fun `an option further down or up is scrolled to, and one that is not there is told with those that are`() = runBlocking {
        val lands = List(20) { "Land $it" }
        phone.dropDown(lands, size = 4)
        assertEquals(1, run(PhoneStep.Choose(PhoneAim.Number(1), "Land 17")).report.completed)
        assertEquals("Land 17 · Size", phone.screen.element(1)?.label)
        phone.dropDown(lands, size = 4, from = 12)
        assertEquals(1, run(PhoneStep.Choose(PhoneAim.Number(1), "Land 2")).report.completed)
        phone.dropDown(listOf("Small", "Medium"), size = 4)
        phone.also { it.shows(*it.screen.elements.toTypedArray(), button(90, "Rotate").copy(app = "android")) }
        now = 0
        assertEquals("step 1: The list has no “Large”: Small, Medium", run(PhoneStep.Choose(PhoneAim.Number(1), "Large")).report.stoppedReason)
        assertTrue("$now", now in 500L..1_000L)
    }

    @Test
    fun `a list too long to go through is not said to lack the option`() = runBlocking {
        phone.dropDown(List(200) { "Land $it" }, size = 4)
        val scrolls = phone.onAct
        phone.onAct = { act -> if (act.startsWith("scroll")) now += 500L; scrolls(act) }
        assertEquals("step 1: “Peru” did not come up in 12 s of scrolling", run(PhoneStep.Choose(PhoneAim.Number(1), "Peru")).report.stoppedReason)
    }

    @Test
    fun `options that come one after another are waited for, as long as more come`() = runBlocking {
        phone.dropDown(emptyList(), size = 0, choice = "Free")
        val opens = phone.onAct
        val slow = listOf(600L to "Pro", 1_200L to "Team", 1_800L to "Company")
        var opened = 0L
        phone.onAct = { act -> if (act == "tap 1") opened = now else if (act == "tap 102") phone.shows(element(1, "dropdown", "Company · Size")) else opens(act) }
        phone.onChange = { if (now >= opened) phone.shows(element(1, "dropdown", "Free · Size"), *slow.withIndex().filter { now - opened >= it.value.first }.map { (index, it) -> button(100 + index, it.second) }.toTypedArray()) }
        assertEquals("[1] c1: chose “Company”", run(PhoneStep.Choose(PhoneAim.Number(1), "Company")).report.steps.singleOrNull())
    }

    @Test
    fun `a control is read again where it stood when it has another number, and what it says in short is told`() = runBlocking {
        phone.shows(button(1, "Plan Free"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(button(100, "Pro")) else phone.shows(button(7, "Rotate").copy(app = "android"), button(1, "Plan Pro").copy(number = 30, path = listOf(1, 1))) }
        assertEquals("[1] c1: chose “Pro”", run(PhoneStep.Choose(PhoneAim.Number(1), "Pro")).report.steps.single())
        phone.shows(element(1, "dropdown", "+91 · Code"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(button(100, "Nepal (+977)")) else phone.shows(element(1, "dropdown", "+977 · Code")) }
        assertEquals("[1] c1: chose “Nepal (+977)”, it says “+977 · Code” now", run(PhoneStep.Choose(PhoneAim.Number(1), "Nepal (+977)")).report.steps.single())
        phone.shows(element(1, "dropdown", "Free trial · Plan"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(button(100, "Free")) else phone.shows(element(1, "dropdown", "Free trial · Plan")) }
        assertEquals("it said so before, so that proves nothing", "[1] c1: tapped “Free”, it says “Free trial · Plan” as before", run(PhoneStep.Choose(PhoneAim.Number(1), "Free")).report.steps.single())
        phone.shows(button(1, "Sort"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(button(100, "Newest")) else phone.shows(button(1, "Sort")) }
        assertEquals("[1] c1: tapped “Newest” in what it opened", run(PhoneStep.Choose(PhoneAim.Number(1), "Newest")).report.steps.single())
    }

    @Test
    fun `an option is looked for in what opened alone, and a list that is open already is not closed`() = runBlocking {
        val size = element(1, "dropdown", "Small · Size")
        phone.shows(size, button(2, "Large"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(size, button(2, "Large"), button(100, "Large")) else phone.shows(element(1, "dropdown", "Large · Size")) }
        assertEquals(1, run(PhoneStep.Choose(PhoneAim.Number(1), "Large")).report.completed)
        assertEquals(listOf("act tap 1", "act tap 100"), phone.log.filter { it.startsWith("act") })
        phone.log.clear()
        phone.shows(size.copy(states = listOf("expanded")), button(100, "Large"))
        assertEquals(1, run(PhoneStep.Choose(PhoneAim.Number(1), "Large")).report.completed)
        assertEquals(listOf("act tap 100"), phone.log.filter { it.startsWith("act") })
    }

    @Test
    fun `an option that another app shows is not taken unasked`() = runBlocking {
        phone.shows(element(1, "dropdown", "None · File"))
        phone.onAct = { phone.shows(button(100, "Photo").copy(app = "com.files")) }
        val run = PhoneEngine { now }.run(listOf(PhoneStep.Choose(PhoneAim.Number(1), "Photo")), phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertEquals("step 1: com.files was not asked about", run.report.stoppedReason)
        assertEquals(listOf("act tap 1"), phone.log.filter { it.startsWith("act") })
    }

    @Test
    fun `an option alone is one of the list that the tap before opened`() = runBlocking {
        val lands = List(20) { "Land $it" }
        phone.dropDown(lands, size = 4)
        val run = run(tap(1), PhoneStep.Pick("Land 17"), type(8))
        assertEquals(listOf("[1] c1: did tap 1", "chose “Land 17”", "[8] c8: did type 8"), run.report.steps)
        phone.dropDown(lands, size = 4)
        assertEquals("also with a wait between them", "chose “Land 9”", run(tap(1), PhoneStep.Wait(1), PhoneStep.Pick("Land 9")).report.steps.last())
        phone.dropDown(lands, size = 4)
        assertEquals("and with words that are waited for", "chose “Land 9”", run(tap(1), PhoneStep.Until("Land 2"), PhoneStep.Pick("Land 9")).report.steps.last())
        phone.dropDown(listOf("Small", "Large"), size = 4, takes = false)
        assertEquals("step 2: “Large” was tapped, but it still says “Small · Size”", run(tap(1), PhoneStep.Pick("Large"), type(8)).report.stoppedReason)
        phone.dropDown(listOf("Small", "Medium"), size = 4)
        assertEquals("step 2: The list has no “Large”: Small, Medium", run(tap(1), PhoneStep.Pick("Large")).report.stoppedReason)
        val size = element(1, "dropdown", "Small · Size")
        phone.shows(size, button(2, "Large"))
        phone.onAct = { act -> if (act == "tap 1") phone.shows(size, button(2, "Large"), button(100, "Large")) else phone.shows(element(1, "dropdown", "Large · Size")) }
        phone.log.clear()
        assertEquals("not what was there before", 2, run(tap(1), PhoneStep.Pick("Large")).report.completed)
        assertEquals(listOf("act tap 1", "act tap 100"), phone.log.filter { it.startsWith("act") })
    }

    @Test
    fun `an option alone is else what is in front, and nothing is guessed`() = runBlocking {
        suspend fun pick(option: String, vararg shown: PhoneElement): PhoneBatchReport { phone.log.clear(); phone.shows(*shown); return run(PhoneStep.Pick(option)).report }
        fun touched() = phone.log.filter { it.startsWith("act") }
        assertEquals(listOf("tapped “Nepal”"), pick("nepal", button(100, "India"), button(101, "Nepal")).steps)
        assertEquals(listOf("act tap 101"), touched())
        val none = "step 1: No list with “Nepal” is open: tap the control that opens it in the step before, or name that control with element or find"
        assertEquals(none, pick("Nepal", button(1, "Country"), button(2, "Save")).stoppedReason)
        assertEquals("a drop-down's name is no option", "step 1: No list with “Country” is open: tap the control that opens it in the step before, or name that control with element or find", pick("Country", element(1, "dropdown", "India · Country")).stoppedReason)
        assertEquals("step 1: 2 controls say “Nepal”: [1] Nepal, [2] Nepal. Give the number of the one that is meant", pick("Nepal", button(1, "Nepal"), button(2, "Nepal")).stoppedReason)
        assertEquals(listOf("“Nepal” was chosen already"), pick("Nepal", element(1, "dropdown", "Nepal · Country")).steps)
        assertEquals("the open list may be of the other one", none, pick("Nepal", element(1, "dropdown", "Nepal · Billing"), element(2, "dropdown", "India · Shipping")).stoppedReason)
        val page = element(9, "web page", "", PhoneAbility.Scroll)
        assertEquals("a page is not gone through for it", none, pick("Nepal", page, button(1, "Country")).stoppedReason)
        assertEquals("a second tap would take it away", listOf("“Nepal” was chosen already"), pick("Nepal", element(1, "checkbox", "Nepal").copy(states = listOf("checked"))).steps)
        assertEquals("none of these touched anything", emptyList<String>(), touched())
        phone.people(12, size = 5)
        assertEquals(listOf("tapped “Person 9”"), run(PhoneStep.Pick("Person 9")).report.steps)
        phone.people(12, size = 5)
        assertEquals("step 1: The list has no “Anna”: Person 0, Person 1, Person 2, Person 3, Person 4, Person 5, Person 6, Person 7, Person 8, Person 9, Person 10, Person 11", run(PhoneStep.Pick("Anna")).report.stoppedReason)
        phone.onAct = {}
        phone.shows(field(1, "Search"), button(3, "Cancel"))
        phone.onChange = { if (now >= 2_000L) phone.shows(field(1, "Search"), button(3, "Cancel"), button(2, "Nepal")) }
        now = 0
        assertEquals("the step before brings it", 2, run(type(1), PhoneStep.Pick("Nepal")).report.completed)
        phone.onChange = {}
        phone.log.clear()
        phone.shows(button(1, "Photo").copy(app = "com.files"))
        val asked = PhoneEngine { now }.run(listOf(PhoneStep.Pick("Photo")), phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertEquals("step 1: com.files was not asked about", asked.report.stoppedReason)
        assertEquals(emptyList<String>(), touched())
    }

    @Test
    fun `it is scrolled until the words are in view, and no further`() = runBlocking {
        phone.people(40, size = 5)
        val run = run(tap(103), PhoneStep.ScrollTo("Person 20", PhoneDirection.Down), tap(120))
        assertEquals("“Person 20” is there: [120] Person 20", run.report.steps[1])
        assertEquals(3, run.report.completed)
        assertEquals(4, phone.log.count { it == "act scroll Down" })
        phone.log.clear()
        assertEquals("[50] c50: “person 21” is there: [121] Person 21", run(PhoneStep.ScrollTo("person 21", PhoneDirection.Up, element = 50)).report.steps.single())
        assertEquals("it was in view already", 0, phone.log.count { it.startsWith("act") })
        phone.loads()
        phone.onChange = { if (now >= 2_000L) phone.shows(button(1, "Anna")) }
        now = 0
        assertEquals("a page that loads is not scrolled yet", 1, run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down)).report.completed)
        assertEquals(0, phone.log.count { it.startsWith("act") })
    }

    @Test
    fun `what a scroll went past is found on the way back`() = runBlocking {
        phone.people(40, size = 5, step = 9)
        assertEquals(1, run(PhoneStep.ScrollTo("Person 7", PhoneDirection.Down)).report.completed)
        assertTrue("act scroll Up" in phone.log)
        phone.people(40, size = 5, from = 30)
        assertEquals("the way was wrong", 1, run(PhoneStep.ScrollTo("Person 2", PhoneDirection.Down)).report.completed)
    }

    @Test
    fun `words that are not in it are told, and so is a list too long to go through`() = runBlocking {
        phone.people(12, size = 5)
        assertEquals("step 1: “Person 20” is not in it: it was scrolled to the end and back", run(PhoneStep.ScrollTo("Person 20", PhoneDirection.Down), tap(1)).report.stoppedReason)
        phone.people(9_999, size = 5)
        val scrolls = phone.onAct
        phone.onAct = { act -> now += 500L; scrolls(act) }
        now = 0
        assertEquals("step 1: “Anna” did not come up in 12 s of scrolling", run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down)).report.stoppedReason)
        phone.onAct = { throw PhoneException("Android refused that action") }
        assertEquals("a screen that was never scrolled was not gone through", "step 1: Android refused that action", run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down)).report.stoppedReason)
    }

    @Test
    fun `the list that is scrolled is the one given, else the largest, else whatever is under the finger`() = runBlocking {
        fun list(number: Int, height: Int) = element(number, "list", "", PhoneAbility.Scroll).let { it.copy(bounds = it.bounds.copy(bottom = it.bounds.top + height)) }
        val scrolled = mutableListOf<Int>()
        phone.onScroll = { number -> scrolled += number; phone.shows(button(1, "Anna")) }
        phone.shows(list(7, 100), list(8, 900), list(9, 200))
        run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down))
        phone.shows(list(7, 100), list(8, 900), list(9, 200))
        run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down, element = 9))
        assertEquals(listOf(8, 9), scrolled)
        scrolled.clear()
        phone.shows(list(7, 100), button(2, "Bob"))
        phone.onAct = { if (it == "scroll") phone.shows(button(1, "Anna")) }
        run(PhoneStep.ScrollTo("Anna", PhoneDirection.Right))
        assertEquals("sideways it is not the list that goes up and down", emptyList<Int>(), scrolled)
        phone.shows(button(2, "Bob"))
        phone.onAct = { if (it == "scroll") phone.shows(button(1, "Anna")) }
        assertEquals(1, run(PhoneStep.ScrollTo("Anna", PhoneDirection.Down)).report.completed)
    }

    @Test
    fun `it does not scroll on in what came in front`() = runBlocking {
        phone.people(40, size = 5)
        phone.onAct = { phone.shows(element(50, "list", "", PhoneAbility.Scroll).copy(app = "com.other"), button(1, "Person 20").copy(app = "com.other"), app = "com.other") }
        val asked = PhoneEngine { now }.run(listOf(PhoneStep.ScrollTo("Person 20", PhoneDirection.Down)), phone) { app -> "$app was not asked about" }
        assertEquals("step 1: com.chat was not asked about", asked.report.stoppedReason)
        assertEquals(0, phone.log.count { it.startsWith("act") })
        assertEquals("step 1: Something else came in front while it was scrolled", run(PhoneStep.ScrollTo("Person 20", PhoneDirection.Down)).report.stoppedReason)
        assertEquals(1, phone.log.count { it.startsWith("act") })
    }

    @Test
    fun `a drop-down that does not say what was chosen is not done`() = runBlocking {
        phone.dropDown(listOf("Small", "Large"), size = 4, takes = false)
        val run = run(PhoneStep.Choose(PhoneAim.Number(1), "Large"), type(8))
        assertEquals("step 1: [1] c1: “Large” was tapped, but it still says “Small · Size”", run.report.stoppedReason)
        assertEquals(0, run.report.completed)
    }

    @Test
    fun `an app that is opened is asked about before anything is done in it`() = runBlocking {
        val steps = listOf(PhoneStep.Open(LaunchRequest(label = "Shop")), tap(2))
        phone.front = "com.shop"
        val stopped = PhoneEngine { now }.run(steps, phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertEquals("step 1: com.shop was not asked about", stopped.report.stoppedReason)
        phone.missing += 2
        phone.onArrival = { phone.missing.clear() }
        assertEquals("what is on its screen is looked for there", 2, run(*steps.toTypedArray()).report.completed)
    }

    @Test
    fun `nothing is done in an app the user was not asked about, which a key led to`() = runBlocking {
        val steps = listOf(tap(1), PhoneStep.Key(PhoneKey.Home), tap(2))
        phone.front = "com.launcher"
        val stopped = PhoneEngine { now }.run(steps, phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertTrue("act tap 2" !in phone.log)
        assertEquals("the key was pressed", 2, stopped.report.completed)
        assertEquals("step 2: com.launcher was not asked about", stopped.report.stoppedReason)
        phone.front = "com.chat"
        assertNull(PhoneEngine { now }.run(steps, phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }.report.stoppedReason)
    }

    private suspend fun run(vararg steps: PhoneStep) = PhoneEngine { now }.run(steps.toList(), phone)

    private fun tap(element: Int) = PhoneStep.Tap(element)

    private fun type(element: Int, submit: Boolean = false) = PhoneStep.Type(element, "text", submit = submit)

    private fun said(words: String) = PhoneAim.Words(words)

    private inner class Phone : PhoneEngine.Phone {
        val log = mutableListOf<String>()
        val missing = mutableSetOf<Int>()
        val proofs = mutableMapOf<String, PhoneProof>()
        /** Asked when a field is written: what then tells whether it lost its text. */
        val lost = mutableMapOf<String, () -> () -> String?>()
        var onAct: (String) -> Unit = {}
        var onArrival: () -> Unit = {}
        /** What controls say in full; null for a password. */
        val texts = mutableMapOf<Int, String?>()
        val typed = mutableListOf<String>()
        var onChange: () -> Unit = {}
        var interrupted: String? = null
        var front = "com.chat"
        var screen = screenOf()
            private set
        /** What is on the screen after the next change. */
        private var coming: PhoneScreen? = null

        var onScroll: (Int) -> Unit = {}

        /** A list of [count] people, of which [size] show; a scroll goes [step] further. */
        fun people(count: Int, size: Int, from: Int = 0, step: Int = size) {
            var at = from
            fun shown() = shows(element(50, "list", "", PhoneAbility.Scroll), *List(count) { it }.drop(at).take(size).map { button(100 + it, "Person $it") }.toTypedArray())
            shown()
            onAct = { act ->
                if (act == "scroll Down") { at = minOf(at + step, count - size); shown() }
                if (act == "scroll Up") { at = maxOf(at - size, 0); shown() }
            }
        }

        fun shows(vararg elements: PhoneElement, then: List<PhoneElement>? = null, app: String = "com.chat") { screen = screenOf(*elements).copy(app = app); coming = then?.let { screenOf(*it.toTypedArray()) } }

        fun loads() { screen = screenOf().copy(loading = true) }

        /** Control 1 opens a list of [options], of which [size] show, the first at [from]; it says the one tapped if it [takes] it. */
        fun dropDown(options: List<String>, size: Int, from: Int = 0, takes: Boolean = true, choice: String = options.first()) {
            var at = from
            var chosen = choice
            fun closed() = shows(element(1, "dropdown", "$chosen · Size"), field(8, "Notes"))
            fun open() = shows(element(1, "dropdown", "$chosen · Size"), element(50, "list", "", PhoneAbility.Scroll), *options.withIndex().drop(at).take(size).map { (index, name) -> button(100 + index, name) }.toTypedArray())
            closed()
            onAct = { act ->
                when {
                    act == "tap 1" -> open()
                    act == "scroll Down" -> { at = minOf(at + size, maxOf(0, options.size - size)); open() }
                    act == "scroll Up" -> { at = maxOf(at - size, 0); open() }
                    act.startsWith("tap 1") -> { if (takes) chosen = options[act.removePrefix("tap ").toInt() - 100]; closed() }
                }
            }
        }

        override fun name(number: Int): String = if (number in missing) throw PhoneException("no element $number") else "[$number] c$number"

        override suspend fun act(number: Int, act: PhoneAct, again: Boolean): PhoneEngine.Act = did(
            when (act) {
                is PhoneAct.Tap -> "tap $number"
                is PhoneAct.Type -> "type $number".also { typed += act.text }
                is PhoneAct.Scroll -> "scroll ${act.direction}".also { onScroll(number) }
                is PhoneAct.Progress -> "slide $number to ${(act.fraction * 100).toInt()}"
            },
        )

        override suspend fun text(number: Int): String? = texts.getValue(number)

        override suspend fun act(step: PhoneStep.OnScreen, again: Boolean): PhoneEngine.Act = did(
            when (step) {
                is PhoneStep.Scroll -> if (step.capture) "sweep ${step.element}" else "scroll"
                is PhoneStep.TapAt -> "tap at ${step.x},${step.y}"
                is PhoneStep.TypeHere -> "type here ${step.text}"
                is PhoneStep.Drag -> "drag"
                is PhoneStep.Pinch -> "pinch"
                is PhoneStep.Key -> "key ${step.key}"
                is PhoneStep.Wait -> "wait"
                is PhoneStep.Open -> "open ${step.request.label}"
            },
        )

        private fun did(name: String): PhoneEngine.Act {
            onAct(name)
            log += "act $name"
            return PhoneEngine.Act("did $name", lost[name]?.invoke() ?: { null }.takeIf { name.startsWith("type") }) { between ->
                log += "prove $name" + if (between) " briefly" else ""
                PhoneEngine.Outcome("did $name", proofs[name] ?: PhoneProof.Seen.takeIf { name.startsWith("tap") }, at = 900L)
            }
        }

        override suspend fun screen(): PhoneScreen = screen

        override suspend fun change(atMost: Long) {
            now += minOf(atMost, 100L)
            coming?.let { screen = it; coming = null }
            onChange()
        }

        override suspend fun arrived(): String { log += "arrived"; onArrival(); return front }

        override fun interrupted(completed: Int, total: Int) { interrupted = "$completed/$total" }
    }

    private companion object {
        fun screenOf(vararg elements: PhoneElement) = PhoneScreen(1, "com.chat", null, elements.toList(), keyboard = false)

        fun button(number: Int, label: String) = element(number, "button", label)

        fun field(number: Int, label: String) = element(number, "field", label, PhoneAbility.Type)

        fun element(number: Int, role: String, label: String, ability: PhoneAbility = PhoneAbility.Tap) =
            PhoneElement(number, role, label, emptyList(), setOf(ability), PhoneBounds(0, number * 100, 100, number * 100 + 80), "com.chat", listOf(0, number))
    }
}
