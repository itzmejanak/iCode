package dev.icode.mobile.domain

import dev.icode.mobile.domain.phone.FloatingPanelNav
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.FloatingPanelSavedState
import dev.icode.mobile.domain.phone.PanelMenuTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPanelRouteTest {
    @Test fun `push, replaceTop, pop, and onClose maintain deterministic return point`() {
        val start = FloatingPanelNav()
        assertEquals(FloatingPanelRoute.Chat, start.current)
        assertFalse(start.canPop)

        val run = FloatingPanelRoute.StepsRun("m1-s0")
        val detail = FloatingPanelRoute.StepDetail("m1-s0", "m1-s1")
        val menu = FloatingPanelRoute.RowMenu(PanelMenuTarget.Step("m1-s0", "m1-s1"))
        val select = FloatingPanelRoute.SelectText("Select text", "Assistant reply", "Hello world")

        val pushed = start.push(run).push(run).push(detail).push(menu).push(select)
        assertEquals(listOf(FloatingPanelRoute.Chat, run, detail, menu, select), pushed.stack)
        assertTrue(pushed.canPop)

        val replaced = pushed.pop().replaceTop(detail)
        assertEquals(listOf(FloatingPanelRoute.Chat, run, detail, detail), replaced.stack)

        val closed = pushed.onClose()
        assertEquals(listOf(FloatingPanelRoute.Chat), closed.stack)
        assertFalse(closed.canPop)
    }

    @Test fun `reconcile unwinds deleted message, step, or chat session back to deepest valid ancestor`() {
        val chatMenu = FloatingPanelNav()
            .push(FloatingPanelRoute.Chats)
            .push(FloatingPanelRoute.RowMenu(PanelMenuTarget.ChatSession("s1")))
        assertEquals(
            listOf(FloatingPanelRoute.Chat, FloatingPanelRoute.Chats),
            chatMenu.reconcile(emptySet(), emptySet(), validSessionIds = setOf("s2")).stack,
        )

        val stepDetail = FloatingPanelNav()
            .push(FloatingPanelRoute.StepsRun("run-1"))
            .push(FloatingPanelRoute.StepDetail("run-1", "step-2"))
        assertEquals(
            listOf(FloatingPanelRoute.Chat, FloatingPanelRoute.StepsRun("run-1")),
            stepDetail.reconcile(validEntryKeys = setOf("run-1"), validStepKeys = setOf("step-1"), emptySet()).stack,
        )
        assertEquals(
            listOf(FloatingPanelRoute.Chat),
            stepDetail.reconcile(validEntryKeys = emptySet(), validStepKeys = emptySet(), emptySet()).stack,
        )

        val messageMenu = FloatingPanelNav()
            .push(FloatingPanelRoute.RowMenu(PanelMenuTarget.UserMessage("m0")))
        assertEquals(
            listOf(FloatingPanelRoute.Chat),
            messageMenu.reconcile(validEntryKeys = setOf("m2"), emptySet(), emptySet()).stack,
        )
    }

    @Test fun `saved state round-trips draft, attachments, and tall toggle and handles corrupt input`() {
        val original = FloatingPanelSavedState(
            draft = "Fix the floating panel",
            attachmentLocations = listOf("/w/app/a.kt", "content://icode/edit-1.jpg"),
            attachmentNames = listOf("a.kt", "photo.jpg"),
            attachmentKinds = listOf("Text", "Image"),
            tall = true,
        )
        assertEquals(original, FloatingPanelSavedState.decode(original.encode()))
        assertEquals(FloatingPanelSavedState(), FloatingPanelSavedState.decode(null))
        assertEquals(FloatingPanelSavedState(), FloatingPanelSavedState.decode("{broken"))
    }
}
