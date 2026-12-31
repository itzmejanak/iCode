package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one question that waits, whoever puts it: shown, read aloud and answered as the same thing. */
class AskedTest {
    private val call = AssistantCall("c1", "phone_act", "{}", "Tap “Search”", AssistantToolKind.Change)
    private val working = AssistantState(session = "s1", turn = AssistantTurn(null, "Home", "s1", "Working"))
    private val youTube = AssistantReach(emptyList(), listOf("app:yt"), AssistantElsewhere("YouTube", "app:yt", AssistantElsewhere.Kind.App))

    private fun approval(always: Boolean = false, reach: AssistantReach? = youTube, call: AssistantCall = this.call) =
        checkNotNull(Asked.of(working.copy(approval = AssistantApproval(call, call.summary, reach = reach, always = always))))

    private fun answers(what: AssistantAnswer) = listOf(ICodeIntent.AnswerAssistant("c1", what))

    @Test fun `an app is asked about once, and yes allows it for the chat as its button says`() {
        val asked = approval()
        assertEquals("Act in YouTube?", asked.title)
        assertEquals("Tap “Search”", asked.detail)
        assertEquals("No", asked.no?.label)
        assertEquals("Allow in YouTube", asked.yes?.label)
        assertEquals("Act in YouTube? Tap “Search”.", asked.spoken)
        assertEquals(answers(AssistantAnswer.AllowInChat), asked.answeredBy("Yes, please."))
        assertEquals(answers(AssistantAnswer.AllowInChat), asked.answeredBy("हाँ"))
        assertEquals(answers(AssistantAnswer.Deny), asked.answeredBy("No"))
        assertEquals(answers(AssistantAnswer.Deny), asked.answeredBy("नहीं"))
        assertNull("something else is no answer to it", asked.answeredBy("open Maps instead"))
    }

    @Test fun `a name too long for the button stands in the question alone`() {
        val name = "Google Play Store"
        val asked = approval(reach = AssistantReach(emptyList(), listOf("app:p"), AssistantElsewhere(name, "app:p", AssistantElsewhere.Kind.App)))
        assertEquals("Act in $name?", asked.title)
        assertEquals("Allow in App", asked.yes?.label)
    }

    @Test fun `what is always asked is allowed by a tap alone, and says so`() {
        val asked = approval(always = true, reach = null, call = call.copy(tool = "phone_apps", summary = "Remove YouTube"))
        assertEquals("Remove YouTube?", asked.title)
        assertEquals("the detail does not say it again", "", asked.detail)
        assertEquals("Remove", asked.yes?.label)
        assertEquals(Asked.Does.Send(answers(AssistantAnswer.Allow)), asked.yes?.does)
        assertEquals("a voice in the room allows nothing", emptyList<ICodeIntent>(), asked.answeredBy("yes"))
        assertEquals("but may refuse it", answers(AssistantAnswer.Deny), asked.answeredBy("no"))
        assertEquals("Remove YouTube? Tap to answer.", asked.spoken)
    }

    @Test fun `what a turn waits for is answered like it, and Android's own question by a finger`() {
        val goOn = checkNotNull(Asked.of(working.copy(pause = AssistantPause(AssistantPause.Kind.StepLimit, "40 steps so far"))))
        assertEquals(listOf(ICodeIntent.ContinueAssistant), goOn.answeredBy("go on"))
        assertEquals(listOf(ICodeIntent.StopAssistant), goOn.answeredBy("no"))
        val handed = checkNotNull(Asked.of(working.copy(pause = AssistantPause(AssistantPause.Kind.HandOver, "Type your password"))))
        assertTrue("it makes room for what the user does", handed.aside)
        assertEquals("Done", handed.yes?.label)
        assertEquals(listOf(ICodeIntent.ContinueAssistant), handed.answeredBy("I'm done"))
        val microphone = checkNotNull(Asked.of(working.copy(pause = AssistantPause(AssistantPause.Kind.Permission, "To hear you", SystemPermission.Microphone))))
        assertEquals(Asked.Does.Allow(SystemPermission.Microphone), microphone.yes?.does)
        assertTrue(microphone.tapOnly)
        assertEquals(emptyList<ICodeIntent>(), microphone.answeredBy("yes"))
        val phone = checkNotNull(Asked.of(working.copy(pause = AssistantPause(AssistantPause.Kind.PhoneControl, "To tap for you"))))
        assertEquals(Asked.Does.TurnOnPhone, phone.yes?.does)
    }

    private fun question(text: String, vararg options: String, multiple: Boolean = false) =
        AssistantQuestion("Step", text, options.map { AssistantQuestion.Option(it, "") }, multiple)

    private fun clarification(vararg questions: AssistantQuestion) =
        checkNotNull(Asked.of(working.copy(clarification = AssistantClarification(call, questions.toList()))))

    @Test fun `one question has its answers as buttons, and any words answer it`() {
        val asked = clarification(question("Which one shall I play?", "The newest video", "The most watched"))
        assertEquals("Which one shall I play?", asked.title)
        assertEquals(listOf("The newest video", "The most watched"), asked.choices.map { it.label })
        assertNull(asked.yes)
        assertEquals(listOf(ICodeIntent.ReplyAssistant("c1", AssistantReply.Said("the one from yesterday"))), asked.answeredBy(" the one from yesterday "))
        assertEquals("yes is an answer in words here", listOf(ICodeIntent.ReplyAssistant("c1", AssistantReply.Said("yes"))), asked.answeredBy("yes"))
    }

    @Test fun `several questions, or one with several answers, are gone through in the chat`() {
        val several = clarification(question("Where to?", "Oslo", "Rome"), question("When?", "May", "June"))
        assertEquals("And 1 more", several.detail)
        assertEquals(listOf(Asked.Does.OpenChat), several.choices.map { it.does })
        assertEquals(listOf(Asked.Does.OpenChat), clarification(question("Which?", "A", "B", multiple = true)).choices.map { it.does })
    }

    @Test fun `its own words heard back are no answer, one of its choices is`() {
        val asked = clarification(question("Which one shall I play?", "The newest video", "The most watched"))
        assertTrue(asked.echoedBy("one shall I play"))
        assertFalse(asked.echoedBy("The newest video"))
        assertFalse("one word may be an answer", asked.echoedBy("play"))
        assertFalse(asked.echoedBy("play something else"))
    }

    @Test fun `a server's question may be about a secret, so it is never answered by voice`() {
        val page = checkNotNull(Asked.of(working, McpQuestion(7, "GitHub", "Sign in to GitHub", url = "https://github.com/login?x=1")))
        assertEquals("GitHub opens github.com", page.detail)
        assertTrue(page.tapOnly)
        assertEquals(emptyList<ICodeIntent>(), page.answeredBy("yes"))
        assertEquals(listOf(McpIntent.Answer(McpAnswer(7, McpAnswer.Action.Accept)), ICodeIntent.OpenExternalUrl("https://github.com/login?x=1")), (page.yes?.does as Asked.Does.Send).intents)
        assertEquals(Asked.Does.OpenChat, Asked.of(working, McpQuestion(8, "GitHub", "Which token?"))?.yes?.does)
    }

    @Test fun `a coding agent asks as the assistant does, and one of another chat only by a tap`() {
        val plan = AgentPendingAction("p1", CodingAgentKind.OpenCode, "x", "approval", "Go on with this plan?", "3 steps", localSessionId = "s1")
        val here = checkNotNull(Asked.of(working, pending = listOf(plan)))
        assertTrue(here.here)
        assertEquals(listOf(CodingAgentIntent.AnswerAgentAction(plan, "approve", answer = "")), here.answeredBy("yes"))
        val elsewhere = checkNotNull(Asked.of(working.copy(session = "s2"), pending = listOf(plan)))
        assertFalse("no word said in this chat is for it", elsewhere.here)
        assertTrue(elsewhere.tapOnly)
        assertTrue("another chat" in elsewhere.detail)
        val open = plan.copy(id = "p2", kind = "question", options = listOf("Rust", "Go"))
        val asked = checkNotNull(Asked.of(working, pending = listOf(open)))
        assertEquals(listOf("Rust", "Go"), asked.choices.map { it.label })
        assertEquals(listOf(CodingAgentIntent.AnswerAgentAction(open, "answer", answer = "neither")), asked.answeredBy("neither"))
    }

    @Test fun `the turn's own question comes before the others, and without one nothing waits`() {
        val pause = AssistantPause(AssistantPause.Kind.StepLimit, "")
        assertEquals("Keep going?", Asked.of(working.copy(pause = pause), McpQuestion(1, "GitHub", "Which?"))?.title)
        assertNull(Asked.of(working))
        assertNull("what is left of a turn that is over", Asked.of(working.copy(turn = null, pause = pause)))
    }
}
