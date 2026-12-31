package dev.icode.mobile.domain.voice

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** A language iCode can hear on the phone: its [name] as its speakers write it, and as the phone's user reads it ([known]). */
data class HeardLanguage(val code: String, val name: String, val known: String) {
    /** What a search finds it by: both names, and the English one. */
    internal val sought: List<String> = listOf(name, known, languageName(code, Locale.ENGLISH)).map(::plain)
}

object HeardLanguages {
    /** Every language a recognizer here knows but the [phone]'s own (a BCP-47 tag), in the order the user reads them. */
    fun beside(phone: String): List<HeardLanguage> {
        val reader = Locale.forLanguageTag(phone)
        val own = SpeechRules.languageCode(phone)
        return LocalModelCatalog.sttModels().flatMapTo(sortedSetOf()) { it.languages }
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
        return among.filter { language -> language.code == words || language.sought.any { it.startsWith(words) || " $words" in it } }
    }
}

/** The language of [tag] as its speakers write it, or as [reader] does. */
fun languageName(tag: String, reader: Locale? = null): String {
    val locale = Locale.forLanguageTag(tag)
    val shown = reader ?: locale
    return locale.getDisplayLanguage(shown).replaceFirstChar { it.titlecase(shown) }
}

/** Without capitals and accents: "espanol" finds "Español". */
private fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

/** The accents of letters that are there without them too; an Indian or Thai vowel sign is no accent. */
private val MARKS = Regex("[\\u0300-\\u036f]")
