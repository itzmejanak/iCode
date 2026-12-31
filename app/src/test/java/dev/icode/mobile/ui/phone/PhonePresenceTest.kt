package dev.icode.mobile.ui.phone

import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.phone.PhoneFinish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** State transitions of the floating assistant lifecycle and inline route stack. */
class PhonePresenceTest {
    @Test fun `opening and dismissing sub-views follows stack order before closing panel`() {
        val presence = PhonePresence()
        assertEquals(PanelSurface.Closed, presence.surface(asking = false, working = false))

        presence.opened(latestVoiceId = 7L)
        assertEquals(PanelSurface.Open, presence.surface(asking = false, working = false))
        assertEquals(7L, presence.voiceProblemSeenId)

        presence.typing = true
        presence.openAdd(true)
        assertTrue(presence.addOpen)
        assertFalse(presence.typing)

        presence.openModel()
        assertEquals(FloatingPanelRoute.Model, presence.route)
        assertFalse(presence.addOpen)

        presence.openChats()
        assertEquals(FloatingPanelRoute.Chats, presence.route)

        presence.openMenu(PanelMenuTarget.ChatSession("s1"))
        presence.confirmDeleteKey = "chat:s1"
        // Back unwinds confirm → row menu → Chats → Chat before closing panel.
        assertTrue(presence.dismissSubView())
        assertNull(presence.confirmDeleteKey)
        assertTrue(presence.route is FloatingPanelRoute.RowMenu)
        assertTrue(presence.dismissSubView())
        assertEquals(FloatingPanelRoute.Chats, presence.route)
        assertTrue(presence.dismissSubView())
        assertEquals(FloatingPanelRoute.Chat, presence.route)
        assertFalse(presence.dismissSubView())
        assertTrue(presence.open)
    }

    @Test fun `the card for phone control closes the tray it came from, and Back or closing takes it away`() {
        val presence = PhonePresence()
        presence.opened()
        presence.draft = "Keep this"
        presence.openAdd(true)
        presence.askForPhone()
        assertTrue(presence.phonePrompt && !presence.addOpen)
        assertTrue(presence.dismissSubView())
        assertFalse(presence.phonePrompt)
        presence.askForPhone()
        presence.closed()
        assertFalse(presence.phonePrompt)
        assertEquals("Keep this", presence.draft)
    }

    @Test fun `closing panel resets ephemeral routes and search while preserving draft and tall state`() {
        val presence = PhonePresence()
        presence.opened()
        presence.draft = "Keep this"
        presence.tall = true
        presence.askingAtTop = true
        presence.openChats()
        presence.chatsQuery = "filter"
        presence.startInlineRename("s1", "Old")

        presence.closed()
        assertEquals(FloatingPanelRoute.Chat, presence.route)
        assertEquals("", presence.chatsQuery)
        assertNull(presence.renamingSessionId)
        assertEquals("Keep this", presence.draft)
        assertTrue(presence.tall)
        assertFalse(presence.askingAtTop)
    }

    private fun end(failure: String? = null, stopped: Boolean = false) = AssistantTurnEnd("/w", 1, changedFiles = false, session = "s1", failure = failure, stopped = stopped)

    @Test fun `hands-off run transitions through working, asking, looking in, and app done pill`() {
        val presence = PhonePresence()
        presence.opened()
        presence.cleared()

        assertEquals(PanelSurface.Working, presence.surface(asking = false, working = true))
        assertEquals(PanelSurface.Asking, presence.surface(asking = true, working = true))

        // Looking in pauses hands-off acts while the panel is open.
        presence.opened()
        assertTrue(presence.looking)
        assertEquals(PanelSurface.Open, presence.surface(asking = false, working = true))

        // Closing resumes hands-off work.
        presence.closed()
        assertFalse(presence.looking)
        assertEquals(PanelSurface.Working, presence.surface(asking = false, working = true))

        presence.chose(PhoneFinish.App)
        presence.ended(end(), reply = "**Playing lofi beats**\nEnjoy!", away = true)
        assertEquals(PanelSurface.Done, presence.surface(asking = false, working = false))
        assertEquals("Playing lofi beats", presence.note)

        presence.noted()
        assertNull(presence.note)
        assertEquals(PanelSurface.Closed, presence.surface(asking = false, working = false))
    }

    @Test fun `failure during hands-off work opens the panel while user stop stays quiet`() {
        val failed = PhonePresence()
        failed.cleared()
        failed.ended(end(failure = "No"), reply = null, away = true)
        assertTrue(failed.open)
        assertEquals(PanelSurface.Open, failed.surface(asking = false, working = false))

        val stopped = PhonePresence()
        stopped.cleared()
        stopped.ended(end(stopped = true), reply = "Stopped", away = true)
        assertFalse(stopped.open)
        assertNull(stopped.note)
        assertEquals(PanelSurface.Closed, stopped.surface(asking = false, working = false))
    }

    @Test fun `what ended while the user was elsewhere is said by the bubble, until they look or something new begins`() {
        fun ended(failure: String? = null, stopped: Boolean = false, away: Boolean = true) = PhonePresence().apply { ended(end(failure, stopped), reply = "Done", away) }
        assertEquals(PearState.Done, ended().moments.last)
        assertEquals(PearState.Error, ended("No").moments.last)
        assertNull(ended(stopped = true).moments.last)
        assertNull("they see it in iCode", ended(away = false).moments.last)
        assertNull(ended("No").apply { opened() }.moments.last)
        val open = PhonePresence().apply { opened(); ended(end("No"), reply = null, away = true) }
        assertNull("they see it in the panel", open.moments.last)
    }

    @Test fun `after phone work the Done note stays as it was, and the bubble says done too`() {
        val app = PhonePresence().apply { cleared(); chose(PhoneFinish.App); ended(end(), reply = "Playing", away = true) }
        assertEquals("Playing", app.note)
        assertEquals(PearState.Done, app.moments.last)
        val failed = PhonePresence().apply { cleared(); ended(end("No"), reply = null, away = true) }
        assertTrue("its panel opens and says why", failed.open)
        assertNull(failed.moments.last)
    }

    @Test fun `resetHandsOff clears stuck handsOff and hasAskingCard guards PanelSurface Asking`() {
        val presence = PhonePresence()
        presence.cleared()
        assertEquals(PanelSurface.Working, presence.surface(asking = true, working = true, hasAskingCard = false))
        assertEquals(PanelSurface.Asking, presence.surface(asking = true, working = true, hasAskingCard = true))
        presence.resetHandsOff()
        assertFalse(presence.handsOff)
        assertEquals(PanelSurface.Closed, presence.surface(asking = false, working = false))

        val approval = dev.icode.mobile.domain.AgentPendingAction(
            id = "a1",
            agent = dev.icode.mobile.domain.CodingAgentKind.OpenCode,
            chatId = "c1",
            kind = "approval",
            title = "Allow shell?",
            detail = "ls",
        )
        val agentSnap = snapshot(
            codingAgents = dev.icode.mobile.domain.CodingAgentsState(pendingActions = listOf(approval)),
        )
        val idleOverlay = dev.icode.mobile.domain.phone.PhoneOverlay.of(
            agentSnap.assistant,
            agentSnap.voice,
            dev.icode.mobile.domain.phone.PhoneAccess(service = true, bubble = true),
            ground = dev.icode.mobile.domain.phone.PearGround.Abroad,
            looking = false,
            agentAsking = true,
        )
        assertTrue(idleOverlay.asking)
        assertFalse(idleOverlay.working)
        // With handsOff == false (no active hands-off phone turn), pendingActions never trap Back or force Asking.
        assertEquals(PanelSurface.Closed, presence.surface(idleOverlay.asking, idleOverlay.working, hasAskingCard = hasAskingOverlayCard(agentSnap)))
        assertTrue(hasAskingOverlayCard(agentSnap))
        assertFalse(askingCardNeedsIme(agentSnap))
        assertTrue(hasActivePhoneWork(agentSnap))

        presence.cleared()
        assertEquals(PanelSurface.Asking, presence.surface(idleOverlay.asking, idleOverlay.working, hasAskingCard = hasAskingOverlayCard(agentSnap)))
        presence.resetHandsOff()

        val workingSnap = snapshot(
            codingAgents = dev.icode.mobile.domain.CodingAgentsState(
                runningCommands = listOf(dev.icode.mobile.domain.AgentRunningCommand("r1", "gradle test")),
            ),
        )
        val workingOverlay = dev.icode.mobile.domain.phone.PhoneOverlay.of(
            workingSnap.assistant,
            workingSnap.voice,
            dev.icode.mobile.domain.phone.PhoneAccess(service = true, bubble = true),
            ground = dev.icode.mobile.domain.phone.PearGround.Abroad,
            looking = false,
            agentWorking = true,
        )
        assertTrue(workingOverlay.working)
        assertTrue(hasActivePhoneWork(workingSnap))
        assertFalse(hasActivePhoneWork(snapshot()))
        val turnSnap = snapshot(
            assistant = dev.icode.mobile.domain.AssistantState(
                turn = dev.icode.mobile.domain.AssistantTurn(null, "Home", "s1", "Working"),
            ),
        )
        assertTrue(hasActivePhoneWork(turnSnap))
    }

    @Test fun `askingCardNeedsIme enables focus only for free-text coding agent questions and assistant clarification`() {
        val optionQuestion = dev.icode.mobile.domain.AgentPendingAction(
            id = "q1",
            agent = dev.icode.mobile.domain.CodingAgentKind.OpenCode,
            chatId = "c1",
            kind = "question",
            title = "Pick one",
            detail = "",
            options = listOf("Yes", "No"),
        )
        val optionSnap = snapshot(
            codingAgents = dev.icode.mobile.domain.CodingAgentsState(pendingActions = listOf(optionQuestion)),
        )
        assertFalse(askingCardNeedsIme(optionSnap))

        val freeTextQuestion = optionQuestion.copy(id = "q2", options = emptyList(), localSessionId = "s1")
        val freeTextSnap = snapshot(
            assistant = dev.icode.mobile.domain.AssistantState(session = "s1"),
            codingAgents = dev.icode.mobile.domain.CodingAgentsState(pendingActions = listOf(freeTextQuestion)),
        )
        assertTrue(askingCardNeedsIme(freeTextSnap))

        val otherSessionSnap = freeTextSnap.copy(assistant = dev.icode.mobile.domain.AssistantState(session = "s2"))
        assertFalse(askingCardNeedsIme(otherSessionSnap))

        val clarificationSnap = snapshot(
            assistant = dev.icode.mobile.domain.AssistantState(
                clarification = dev.icode.mobile.domain.AssistantClarification(
                    call = dev.icode.mobile.domain.AssistantCall("c1", "ask_user", "", "Clarify", dev.icode.mobile.domain.AssistantToolKind.Read),
                    questions = emptyList(),
                ),
            ),
        )
        assertTrue(askingCardNeedsIme(clarificationSnap))
    }

    private fun snapshot(
        assistant: dev.icode.mobile.domain.AssistantState = dev.icode.mobile.domain.AssistantState(),
        codingAgents: dev.icode.mobile.domain.CodingAgentsState = dev.icode.mobile.domain.CodingAgentsState(),
    ) = dev.icode.mobile.domain.paletteReadySnapshot.copy(assistant = assistant, codingAgents = codingAgents)
}
