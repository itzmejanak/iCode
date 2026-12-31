package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class StepWordsTest {
    @Test
    fun `a step is said as what goes on now`() {
        assertEquals("Opening YouTube", StepWords.now("Open YouTube"))
        assertEquals("Tapping “Search”", StepWords.now("Tap “Search”"))
        assertEquals("Double-tapping the picture", StepWords.now("Double-tap the picture"))
        assertEquals("Scrolling the screen to “Person 20”", StepWords.now(" Scroll the screen to “Person 20” "))
        assertEquals("Running 3 phone actions", StepWords.now("Run 3 phone actions"))
        assertEquals("what begins with no such verb stays", "Tapas near me", StepWords.now("Tapas near me"))
        assertEquals("Working…", StepWords.now("Working…"))
    }

    @Test
    fun `its picture is of the kind of act`() {
        assertEquals(StepWords.Act.Open, StepWords.act("Open YouTube"))
        assertEquals(StepWords.Act.Touch, StepWords.act("Tap “Search”"))
        assertEquals(StepWords.Act.Type, StepWords.act("Type “hi”"))
        assertEquals(StepWords.Act.Other, StepWords.act("Something else"))
    }
}
