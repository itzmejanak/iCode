package dev.icode.mobile.domain.voice

import java.util.Locale

/** The languages this model knows, as [reader] reads them and short enough for a row: "English, Chinese", "English and 24 more". */
fun LocalModelSpec.known(reader: String): String {
    val names = languages.map { languageName(it, Locale.forLanguageTag(reader)) }.distinct()
    return if (names.size > 2) "${names.first()} and ${names.size - 1} more" else names.joinToString()
}

/** A voice as the user reads it: its [name], and in a few [words] who that is, where that is known. */
data class VoiceName(val id: String, val name: String, val words: String = "")

/** The voices' names out of what their makers call them: "af_bella" is Bella, American and female. */
object VoiceNames {
    private val KOKORO = Regex("^([ab])([fm])(?:_(.+))?$")

    fun of(kind: SpeechProviderKind, id: String): VoiceName = when (kind) {
        SpeechProviderKind.Local -> KOKORO.matchEntire(id)?.destructured?.let { (from, who, name) ->
            VoiceName(id, name.ifEmpty { "Standard" }.title(), "${if (from == "a") "American" else "British"}, ${if (who == "f") "female" else "male"}")
        }
        // "aura-2-thalia-en", and "aura-luna-en" of the generation before.
        SpeechProviderKind.Deepgram -> id.split('-').takeIf { it.size > 2 && it.first() == "aura" }?.let { VoiceName(id, it[it.size - 2].title(), if (it[1] == "2") "Aura 2" else "Aura") }
        SpeechProviderKind.AssemblyAI -> VoiceName(id, id.removePrefix("aai-").title())
        SpeechProviderKind.OpenAI -> VoiceName(id, id.title())
        else -> null
    } ?: VoiceName(id, id)

    private fun String.title() = replaceFirstChar { it.uppercase() }
}
