package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the user sees once the work on the phone is done: the app with a note, or the panel with the answer. */
class PhoneFinishTest {
    @Test fun `the assistant's choice decides, unless the turn failed`() {
        assertEquals(PhoneFinish.Answer, PhoneFinish.after(PhoneFinish.Answer, "Done.", failed = false))
        assertEquals(PhoneFinish.App, PhoneFinish.after(PhoneFinish.App, "A long answer\nover two lines", failed = false))
        assertEquals(PhoneFinish.Answer, PhoneFinish.after(PhoneFinish.App, "Done.", failed = true))
    }

    @Test fun `unchosen, a short reply leaves the app and a longer one opens the panel`() {
        assertEquals(PhoneFinish.App, PhoneFinish.after(null, "Playing lofi beats on YouTube.", failed = false))
        assertEquals(PhoneFinish.App, PhoneFinish.after(null, null, failed = false))
        assertEquals(PhoneFinish.App, PhoneFinish.after(null, "x".repeat(PhoneFinish.NOTE_CHARS), failed = false))
        assertEquals(PhoneFinish.Answer, PhoneFinish.after(null, "x".repeat(PhoneFinish.NOTE_CHARS + 1), failed = false))
        assertEquals(PhoneFinish.Answer, PhoneFinish.after(null, "Two need a reply:\n- Rent\n- Interview", failed = false))
    }

    @Test fun `the note is the reply's first line, without Markdown's marks`() {
        assertEquals("Playing lofi beats", PhoneFinish.note("\n  **Playing** lofi `beats`\nmore"))
        assertEquals("", PhoneFinish.note(null))
    }
}
