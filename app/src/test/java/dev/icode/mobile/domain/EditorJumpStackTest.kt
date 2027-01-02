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
}
