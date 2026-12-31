package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpokenAnswerTest {
    @Test
    fun `a yes is a yes in both languages, with what goes along with it`() =
        listOf("Yes.", "yeah, sure", "Okay!", "Um, yes please", "go ahead", "Do it", "I’m done", "हाँ", "हां जी", "ठीक है", "haan", "theek hai", "कर दो").forEach {
            assertEquals(it, SpokenAnswer.Yes, SpokenAnswer.of(it))
        }

    @Test
    fun `a no is a no, also where it holds a yes`() =
        listOf("No.", "nope", "No, thanks", "Not now", "Don't do it", "don’t allow it", "नहीं", "मत करो", "nahi", "rehne do").forEach {
            assertEquals(it, SpokenAnswer.No, SpokenAnswer.of(it))
        }

    @Test
    fun `anything more, or anything else, is a message`() =
        listOf(null, "", "Hmm", "yes, but in the other app", "no, open Maps", "open YouTube", "yesterday", "yes and no", "हाँ लेकिन बाद में").forEach {
            assertNull(it, SpokenAnswer.of(it))
        }
}
