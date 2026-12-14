package dev.icode.mobile.domain

import dev.icode.mobile.domain.PillPlaces.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * docs/design-and-navigation.md: the unified floating hub anywhere on the screen's four edges,
 * docked where it is let go, with seamless migration from legacy Dock/Bell preferences.
 */
class PillPlacesTest {
    private val width = 400f
    private val height = 800f
    private val foot = 100f

    @Test
    fun `left where it starts, the hub stands at the end edge's foot clear of bottom bars`() {
        assertEquals(Spot(352f, 652f), PillPlaces.spot(48f, 48f, width, height, place = null, foot, rtl = false))
        // Right to left, the end edge is the left.
        assertEquals(Spot(0f, 652f), PillPlaces.spot(48f, 48f, width, height, place = null, foot, rtl = true))
    }

    @Test
    fun `a hub placed on an edge stands there along the full edge`() {
        assertEquals(Spot(352f, 0f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.End, 1f), foot, rtl = false))
        assertEquals(Spot(352f, 752f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.End, 0f), foot, rtl = false))
        assertEquals(Spot(0f, 376f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.Start, 0.5f), foot, rtl = false))
        assertEquals(Spot(0f, 752f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.Bottom, 0f), foot, rtl = false))
        assertEquals(Spot(352f, 752f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.Bottom, 0f), foot, rtl = true))
        assertEquals(Spot(176f, 0f), PillPlaces.spot(48f, 48f, width, height, PillPlace(ScreenEdge.Top, 0.5f), foot, rtl = false))
    }

    @Test
    fun `let go, the hub docks on the edge nearest the finger, its middle where the finger was`() {
        assertEquals(PillPlace(ScreenEdge.Start, 0.5f), PillPlaces.placeAt(20f, 400f, width, height, 48f, 48f, rtl = false))
        assertEquals(PillPlace(ScreenEdge.End, 1f), PillPlaces.placeAt(390f, 24f, width, height, 48f, 48f, rtl = false))
        assertEquals(PillPlace(ScreenEdge.Top, 0.5f), PillPlaces.placeAt(200f, 10f, width, height, 48f, 48f, rtl = false))
        assertEquals(PillPlace(ScreenEdge.Bottom, 0f), PillPlaces.placeAt(24f, 795f, width, height, 48f, 48f, rtl = false))
        assertEquals(ScreenEdge.End, PillPlaces.placeAt(20f, 400f, width, height, 48f, 48f, rtl = true).edge)
    }

    @Test
    fun `anchor side follows edge and horizontal half`() {
        assertEquals(true, PillPlaces.iconAtEnd(null))
        assertEquals(true, PillPlaces.iconAtEnd(PillPlace(ScreenEdge.End, 0.3f)))
        assertEquals(false, PillPlaces.iconAtEnd(PillPlace(ScreenEdge.Start, 0.9f)))
        assertEquals(true, PillPlaces.iconAtEnd(PillPlace(ScreenEdge.Bottom, 0.8f)))
        assertEquals(false, PillPlaces.iconAtEnd(PillPlace(ScreenEdge.Top, 0.2f)))
    }

    @Test
    fun `where the hub stands is how far along its edge`() {
        assertEquals(0.5f, PillPlaces.alongOf(ScreenEdge.End, Spot(352f, 376f), 48f, 48f, width, height, rtl = false))
        assertEquals(0f, PillPlaces.alongOf(ScreenEdge.Bottom, Spot(0f, 752f), 48f, 48f, width, height, rtl = false))
        assertEquals(1f, PillPlaces.alongOf(ScreenEdge.Bottom, Spot(0f, 752f), 48f, 48f, width, height, rtl = true))
    }

    @Test
    fun `hub place encodes, decodes, clamps, and migrates legacy Dock or Bell placements`() {
        val place = PillPlace(ScreenEdge.Bottom, 0.25f)
        assertEquals(place, PillPlaces.decodeHub(PillPlaces.encodeHub(place)))
        // Legacy Dock takes precedence over legacy Bell; Hub takes precedence over both.
        assertEquals(PillPlace(ScreenEdge.Start, 0.4f), PillPlaces.decodeHub("Bell=Top@0.9;Dock=Start@0.4"))
        assertEquals(PillPlace(ScreenEdge.End, 0.2f), PillPlaces.decodeHub("Dock=Start@0.4;Hub=End@0.2"))
        assertEquals(PillPlace(ScreenEdge.End, 0.5f), PillPlaces.decodeHub("Bell=End@0.5;Ghost=End@0.5;Dock=Middle@0.5;Undo=Start@high"))
        assertNull(PillPlaces.decodeHub(null))
        assertEquals(1f, PillPlaces.decodeHub("Hub=Start@7")!!.along)
    }
}
