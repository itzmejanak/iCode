package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The languages to choose from, and what a search in them finds. */
class HeardLanguagesTest {
    private val all = HeardLanguages.beside("en-US")

    private fun found(query: String) = HeardLanguages.find(query, all).map { it.known }

    @Test
    fun `each language is there once, without the phone's own, as the user reads them`() {
        assertEquals(all.size, all.map { it.name }.distinct().size)
        assertFalse(all.any { it.code == "en" })
        assertTrue(all.size > 60)
        assertEquals(HeardLanguage("de", "Deutsch", "German"), all.first { it.code == "de" })
        assertTrue(all.indexOfFirst { it.known == "Arabic" } < all.indexOfFirst { it.known == "Zulu" || it.known == "Vietnamese" })
        assertTrue(HeardLanguages.beside("de-DE").any { it.code == "en" && it.known == "Englisch" })
    }

    @Test
    fun `it is found by its own name, by the user's, by the English one and by its code`() {
        assertEquals(listOf("German"), found("ger"))
        assertEquals(listOf("German"), found(" Deutsch "))
        assertTrue("German" in found("de"))
        assertEquals(listOf("Spanish"), found("espanol"))
        assertEquals(listOf("Hindi"), found("हिन्दी"))
        assertEquals(listOf("Deutsch"), HeardLanguages.find("german", HeardLanguages.beside("fr-FR")).map { it.name })
        assertEquals(all.map { it.known }, found(""))
        assertEquals(emptyList<String>(), found("klingon"))
    }

    @Test
    fun `a language only Android may hear is there too`() {
        assertEquals(listOf("Nepali"), found("nepali"))
        assertEquals(listOf("Catalan"), found("catala"))
        assertTrue(LocalModelCatalog.knowing("ne-NP").isEmpty())
    }

    @Test
    fun `as a country speaks it, it is found by the country, its names and its tag`() {
        val regions = HeardRegions.all("en-US")
        fun region(query: String) = HeardRegions.find(query, regions).map { it.code }
        assertEquals(HeardLanguage("en-GB", "English (United Kingdom)", "English, United Kingdom"), HeardRegions.of("en-GB", "en-US"))
        assertEquals(listOf("en-GB"), region("en-gb"))
        assertTrue("en-GB" in region("united kingdom"))
        assertTrue("de-AT" in region("österreich"))
        assertEquals("Too short to mean one", emptyList<String>(), region("en"))
        assertEquals(regions.size, regions.map { it.code }.distinct().size)
    }
}
