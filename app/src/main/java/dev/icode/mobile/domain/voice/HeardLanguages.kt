package dev.icode.mobile.domain.voice

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** A language iCode can hear on the phone: its [name] as its speakers write it, and as the phone's user reads it ([known]). */
data class HeardLanguage(val code: String, val name: String, val known: String) {
    /** What a search finds it by: both names, and the English one. */
    internal val sought: List<String> = listOf(name, known, Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH)).map(::plain)
}

object HeardLanguages {
    /** Languages Google's speech service lists that no recognizer here knows: Android may hear them. */
    private val ANDROID = "ca eu gl jv ne su sw zu".split(' ')

    /** Every language a recognizer here or Android may know but the [phone]'s own (a BCP-47 tag), in the order the user reads them. */
    fun beside(phone: String): List<HeardLanguage> {
        val reader = Locale.forLanguageTag(phone)
        val own = SpeechRules.languageCode(phone)
        return LocalModelCatalog.sttModels().flatMapTo(sortedSetOf<String>().apply { addAll(ANDROID) }) { it.languages }
            .filter { it != own }
            .map { HeardLanguage(it, languageName(it), languageName(it, reader)) }
            // Android has two codes for some: "id" and "in", "he" and "iw".
            .distinctBy { it.name }
            .sortedWith(compareBy(Collator.getInstance(reader)) { it.known })
    }

    /** Those of [among] that [query] means: by the start of a word in one of their names, or by their code. */
    fun find(query: String, among: List<HeardLanguage>): List<HeardLanguage> {
        val words = plain(query.trim())
        if (words.isEmpty()) return among
        return among.filter { language -> language.code.lowercase() == words || language.sought.any { it.startsWith(words) || " $words" in it } }
    }
}

/** A language as one country speaks it, for a service that tells them apart: "en-GB". */
object HeardRegions {
    private const val SHORTEST = 3

    fun of(tag: String, phone: String): HeardLanguage = Locale.forLanguageTag(tag).let { locale ->
        val reader = Locale.forLanguageTag(phone)
        HeardLanguage(tag, locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }, "${locale.getDisplayLanguage(reader)}, ${locale.getDisplayCountry(reader)}")
    }

    /** Every one this phone has a name for: hundreds, so not on the thread that draws. */
    fun all(phone: String): List<HeardLanguage> = Locale.getAvailableLocales()
        .filter { it.country.length == 2 && it.script.isEmpty() && it.variant.isEmpty() && it.language.isNotEmpty() }
        .map { it.toLanguageTag() }.distinct().map { of(it, phone) }

    /** Those of [among] that [query] means; none for a word too short to mean one. */
    fun find(query: String, among: List<HeardLanguage>): List<HeardLanguage> =
        if (query.trim().length < SHORTEST) emptyList() else HeardLanguages.find(query, among)
}

/** The language this phone is set to, a BCP-47 tag. */
fun phoneLanguage(): String = Locale.getDefault().toLanguageTag()

/** The language of [tag] as its speakers write it, or as [reader] does. */
fun languageName(tag: String, reader: Locale? = null): String {
    val locale = Locale.forLanguageTag(tag)
    val shown = reader ?: locale
    return locale.getDisplayLanguage(shown).replaceFirstChar { it.titlecase(shown) }
}

/** Without capitals, accents and brackets: "espanol" finds "Español", "osterreich" "Deutsch (Österreich)". */
private fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").replace("(", "").lowercase(Locale.ROOT)

/** The accents of letters that are there without them too; an Indian or Thai vowel sign is no accent. */
private val MARKS = Regex("[\\u0300-\\u036f]")
