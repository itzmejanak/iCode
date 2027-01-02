package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorJumpStackTest {
    @Test fun `pushes pops LIFO and ignores consecutive duplicate`() {
        val a = EditorPlace("/ws/a.kt", 1, 2)
        val b = EditorPlace("/ws/b.kt", 10, 0)
        val stack = EditorJumpStack().push(a).push(a).push(b)
        assertTrue(stack.isNotEmpty)
        assertEquals(listOf(a, b), stack.places)

        val (first, afterFirst) = checkNotNull(stack.pop())
        assertEquals(b, first)
        val (second, empty) = checkNotNull(afterFirst.pop())
        assertEquals(a, second)
        assertFalse(empty.isNotEmpty)
        assertNull(empty.pop())
    }

    @Test fun `caps history at fifty places dropping oldest`() {
        var stack = EditorJumpStack()
        repeat(60) { index -> stack = stack.push(EditorPlace("/ws/f$index.kt", index, 0)) }
        assertEquals(EditorJumpStack.MAX_PLACES, stack.places.size)
        assertEquals(EditorPlace("/ws/f10.kt", 10, 0), stack.places.first())
        assertEquals(EditorPlace("/ws/f59.kt", 59, 0), stack.places.last())
    }

    @Test fun `tracker suppresses only matching popped open and does not stay sticky after failure`() {
        val start = EditorJumpTracker().activeAt("/ws/a.kt")
        val jumped = start.recordJumpTo("/ws/b.kt", targetLineOneBased = 10, fromLine = 2, fromColumn = 4)
        assertEquals(listOf(EditorPlace("/ws/a.kt", 2, 4)), jumped.stack.places)

        val (popped, afterPop) = checkNotNull(jumped.pop())
        assertEquals(EditorPlace("/ws/a.kt", 2, 4), popped)
        val returned = afterPop.recordJumpTo("/ws/a.kt", targetLineOneBased = 3, fromLine = 9, fromColumn = 0)
        assertFalse(returned.hasJumpBack)
        assertNull(returned.suppressedTarget)

        // Simulate failed pop open (e.g. /ws/a.kt deleted): next jump to /ws/c.kt still records /ws/b.kt.
        val nextJump = afterPop.recordJumpTo("/ws/c.kt", targetLineOneBased = 1, fromLine = 9, fromColumn = 1)
        assertEquals(listOf(EditorPlace("/ws/b.kt", 9, 1)), nextJump.stack.places)
        assertNull(nextJump.suppressedTarget)

        // Same file but different line than popped place is not swallowed.
        val sameFileOtherLine = afterPop.recordJumpTo("/ws/a.kt", targetLineOneBased = 15, fromLine = 9, fromColumn = 1)
        assertEquals(listOf(EditorPlace("/ws/b.kt", 9, 1)), sameFileOtherLine.stack.places)
        assertNull(sameFileOtherLine.suppressedTarget)
    }

    @Test fun `tracker records same-file jump only when target line differs`() {
        val start = EditorJumpTracker().activeAt("/ws/a.kt")
        assertFalse(start.recordJumpTo("/ws/a.kt", targetLineOneBased = 5, fromLine = 4, fromColumn = 0).hasJumpBack)
        val moved = start.recordJumpTo("/ws/a.kt", targetLineOneBased = 12, fromLine = 4, fromColumn = 2)
        assertEquals(listOf(EditorPlace("/ws/a.kt", 4, 2)), moved.stack.places)
    }
}
