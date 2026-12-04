package dev.icode.mobile.ui.phone

import dev.icode.mobile.domain.phone.PhoneFinish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** State transitions of the 15-state floating assistant lifecycle. */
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
        assertTrue(presence.modelOpen)
        assertFalse(presence.addOpen)

        presence.openChats()
        assertTrue(presence.chatsOpen)
        assertFalse(presence.modelOpen)

        assertTrue(presence.dismissSubView())
        assertFalse(presence.chatsOpen)
        assertFalse(presence.dismissSubView())
        assertTrue(presence.open)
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
