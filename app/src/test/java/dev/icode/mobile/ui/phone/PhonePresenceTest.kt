package dev.icode.mobile.ui.phone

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
        presence.ended(failed = false, reply = "**Playing lofi beats**\nEnjoy!")
        assertEquals(PanelSurface.Done, presence.surface(asking = false, working = false))
        assertEquals("Playing lofi beats", presence.note)

        presence.noted()
        assertNull(presence.note)
        assertEquals(PanelSurface.Closed, presence.surface(asking = false, working = false))
    }

    @Test fun `failure during hands-off work opens the panel while user stop stays quiet`() {
        val failed = PhonePresence()
        failed.cleared()
        failed.ended(failed = true, reply = null)
        assertTrue(failed.open)
        assertEquals(PanelSurface.Open, failed.surface(asking = false, working = false))

        val stopped = PhonePresence()
        stopped.cleared()
        stopped.stopping()
        stopped.ended(failed = false, reply = "Stopped")
        assertFalse(stopped.open)
        assertNull(stopped.note)
        assertEquals(PanelSurface.Closed, stopped.surface(asking = false, working = false))
    }
}
