package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is read aloud of the assistant, and when (docs/voice-and-phone-control.md). */
class SpokenTextTest {
    @Test fun `code blocks are not read aloud`() {
        assertEquals("Run this: Then it builds.", SpokenText.of("Run this:\n```bash\n./gradlew build\n```\nThen it builds."))
    }

    @Test fun `links are read as their words, addresses not at all`() {
        assertEquals("See the docs or go.", SpokenText.of("See [the docs](https://example.com/docs) or go https://example.com"))
    }

    @Test fun `markdown marks are dropped, and a heading or an item pauses`() {
        assertEquals("Done. The build passed. main.kt changed.", SpokenText.of("# Done\n- **The build** passed.\n- `main.kt` changed"))
        assertEquals("snake_case stays.", SpokenText.of("snake_case stays"))
        assertEquals("A b.", SpokenText.of("| A | b |\n|---|---|"))
    }

    @Test fun `replies are spoken in the bubble by default, never when off, always when always`() {
        assertEquals(SpokenReplies.InBubble, SpokenReplies.of(null))
        assertTrue(SpokenReplies.InBubble.speaks(aloud = true))
        assertFalse(SpokenReplies.InBubble.speaks(aloud = false))
        assertFalse(SpokenReplies.Off.speaks(aloud = true))
    }

    @Test fun `long text is cut between sentences, and a sentence too long between words`() {
        assertEquals(listOf("One. Two.", "Three."), SpokenText.parts("One. Two. Three.", 10))
        assertEquals(listOf("aaaa bbbb", "cccc"), SpokenText.parts("aaaa bbbb cccc", 9))
        assertEquals(emptyList<String>(), SpokenText.parts("  ", 9))
    }

    @Test fun `while a reply is written, only its whole sentences are ready, and how much they took`() {
        assertEquals(SpokenText.Ready(listOf("Opening Settings."), 18), SpokenText.ready("Opening Settings. Then Wi", final = false))
        assertEquals(SpokenText.Ready(emptyList(), 0), SpokenText.ready("Opening Sett", final = false))
        assertEquals(SpokenText.Ready(listOf("Then Wi-Fi."), 10), SpokenText.ready("Then Wi-Fi", final = true))
        // A list's "1." and a number's "3.5" are not the end of a sentence; a line's end is.
        assertEquals(SpokenText.Ready(listOf("Steps:"), 7), SpokenText.ready("Steps:\n1. Open it", final = false))
        assertEquals(SpokenText.Ready(emptyList(), 0), SpokenText.ready("Version 3.5 is", final = false))
    }

    @Test fun `code is never read, and nothing is taken from inside a block not yet closed`() {
        val open = "Run this:\n```bash\n./gradlew build. Then\n"
        assertEquals(SpokenText.Ready(listOf("Run this:"), 10), SpokenText.ready(open, final = false))
        val closed = "$open```\nIt builds. Next"
        val ready = SpokenText.ready(closed, final = false)
        assertEquals(listOf("Run this: It builds."), ready.sentences)
        assertEquals(closed.indexOf("Next"), ready.taken)
    }

    @Test fun `abbreviations and dotted terms are not split as sentence endings`() {
        assertEquals(SpokenText.Ready(emptyList(), 0), SpokenText.ready("Dr. Smith", final = false))
        assertEquals(listOf("Dr. Smith arrived.", "Next step."), SpokenText.parts("Dr. Smith arrived. Next step.", 20))
        assertEquals(listOf("Use e.g. Kotlin."), SpokenText.parts("Use e.g. Kotlin.", 40))
        assertEquals(listOf("Meet at 6:45 a.m. on Friday."), SpokenText.parts("Meet at 6:45 a.m. on Friday.", 40))
        assertEquals(listOf("Check Node.js docs."), SpokenText.parts("Check Node.js docs.", 40))
    }

    @Test fun `firstClause emits early on long opening sentences outside code fences`() {
        val longOpening = "Since we updated the audio pipeline yesterday morning, we can now speak much sooner"
        val ready = SpokenText.ready(longOpening, final = false, firstClause = true)
        assertEquals(listOf("Since we updated the audio pipeline yesterday morning,"), ready.sentences)
        assertEquals(longOpening.indexOf("we can"), ready.taken)
        // Without firstClause, waits for a full sentence boundary.
        assertEquals(SpokenText.Ready(emptyList(), 0), SpokenText.ready(longOpening, final = false, firstClause = false))
        // Short text does not split early.
        assertEquals(SpokenText.Ready(emptyList(), 0), SpokenText.ready("Hello, world", final = false, firstClause = true))
    }

    @Test fun `normalizeForSpeech expands versions units and percentages`() {
        assertEquals(
            "Upgraded to version 1 point 2 point 1 using 16 kilobytes pages at 24 kilohertz in 30 milliseconds and 95 percent done",
            SpokenText.normalizeForSpeech("Upgraded to v1.2.1 using 16KB pages at 24kHz in 30ms and 95% done"),
        )
    }
}
