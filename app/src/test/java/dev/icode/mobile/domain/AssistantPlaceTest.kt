package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantPlaceTest {
    private fun ws(name: String, openedAt: Long) = WorkspaceSummary(
        name = name,
        path = "/workspace/$name",
        branch = "main",
        lastOpenedAt = openedAt,
        location = "/data/ws/$name",
    )

    @Test
    fun `lists active workspace first then all others by recency and home last`() {
        val workspaces = listOf(
            ws("oldest", 10L),
            ws("newest", 30L),
            ws("middle", 20L),
            ws("fourth", 5L),
            ws("fifth", 2L),
            ws("sixth", 1L),
        )
        val places = AssistantPlace.places(workspaces, activeLocation = "/data/ws/middle", selectedLocation = "/data/ws/sixth")
        assertEquals(
            listOf("/data/ws/middle", "/data/ws/newest", "/data/ws/oldest", "/data/ws/fourth", "/data/ws/fifth", "/data/ws/sixth", null),
            places.map { it.location },
        )
        assertTrue(places.first().active)
        assertTrue(places.drop(1).none { it.active })
        assertTrue(places.last().isHome)
        assertEquals(AssistantPlace.HOME_LABEL, places.last().label)
    }

    @Test
    fun `works when no workspace is active and still includes all workspaces plus home`() {
        val workspaces = listOf(ws("beta", 10L), ws("alpha", 20L))
        val places = AssistantPlace.places(workspaces, activeLocation = null, selectedLocation = null)
        assertEquals(listOf("alpha", "beta", AssistantPlace.HOME_LABEL), places.map { it.label })
        assertFalse(places.any { it.active })
        assertNull(places.last().location)
    }

    @Test
    fun `keeps selected workspace even if not yet present in workspace summary list`() {
        val places = AssistantPlace.places(emptyList(), activeLocation = null, selectedLocation = "/data/ws/solo")
        assertEquals(listOf("/data/ws/solo", null), places.map { it.location })
        assertEquals(listOf("solo", AssistantPlace.HOME_LABEL), places.map { it.label })
    }
}
