package dev.icode.mobile.domain.voice

/**
 * A yes or a no, said to a question that waits (docs/voice-and-phone-control.md), in English and Hindi. Only an
 * answer from its first word to its last counts: "yes, but in the other app" is a new message.
 */
enum class SpokenAnswer {
    Yes,
    No,
    ;

    companion object {
        private val YES = said(
            "yes", "yeah", "yep", "yup", "ok", "okay", "sure", "right", "of course", "go ahead", "go on", "continue", "do it", "do that", "allow", "allow it", "allow that", "open it",
            "sounds good", "that's fine", "fine", "done", "i'm done", "ready",
            "हाँ", "हां", "जी", "ठीक है", "ठीक", "करो", "करो न", "कर दो", "खोलो", "खोल दो", "चलो", "बिल्कुल", "हो गया", "ओके", "यस",
            "haan", "haanji", "ji", "theek hai", "thik hai", "theek", "thik", "karo", "kar do", "kholo", "khol do", "chalo", "bilkul", "ho gaya",
        )
        private val NO = said(
            "no", "nope", "nah", "no thanks", "no thank you", "not now", "don't", "do not", "don't do it", "don't do that", "don't allow", "don't allow it", "deny", "deny it",
            "नहीं", "नही", "ना", "मत करो", "मत", "रहने दो", "अभी नहीं", "नो",
            "nahi", "nahin", "naa", "mat karo", "rehne do", "rahne do", "abhi nahi", "abhi nahin",
        )

        /** Marks belong to the letters before them: without them Hindi falls apart. */
        private val WORD = Regex("[\\p{L}\\p{M}\\p{N}'-]+")

        /** The words of [text], in small letters. */
        fun words(text: String): List<String> = WORD.findAll(text.lowercase().replace('’', '\'')).map { it.value }.toList()

        fun of(said: String?): SpokenAnswer? {
            val words = words(said.orEmpty()).filterNot { it in SpokenOver.FILLERS || (it in SpokenOver.POLITE && it != "now") }.joinToString(" ")
            // A no before a yes: "don't do it" ends with one.
            return when {
                NO.matches(words) -> No
                YES.matches(words) -> Yes
                else -> null
            }
        }

        /** Any of [phrases], one after the other. */
        private fun said(vararg phrases: String): Regex = phrases.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }.let { Regex("(?:$it)(?: (?:$it))*") }
    }
}
