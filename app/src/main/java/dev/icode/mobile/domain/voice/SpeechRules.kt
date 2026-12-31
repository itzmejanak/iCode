package dev.icode.mobile.domain.voice

/** What a [SpeechProblem] is about: a field of a provider's form, or voice's one language. */
enum class SpeechField { Name, Key, Address, Region, Language, Speaking }

/** Why a provider cannot be saved as it is, in words that say what to do. */
data class SpeechProblem(val field: SpeechField, val words: String)

object SpeechRules {
    /** Where the user sets the providers up, named in what a failure says. */

    /**
     * Why [provider] cannot be saved as it is, among [others]; null when it can. [keyGiven]: a key
     * comes with it; [keySaved]: one is kept already.
     */
    fun problem(provider: SpeechProvider, others: List<SpeechProvider>, keyGiven: Boolean, keySaved: Boolean): SpeechProblem? {
        val name = provider.name.trim()
        val address = provider.address?.trim().orEmpty()
        return when {
            provider.kind == SpeechProviderKind.Android && provider.id != SpeechProvider.ANDROID -> SpeechProblem(SpeechField.Name, "Android's recognizer is already there")
            provider.kind == SpeechProviderKind.Local && others.any { it.kind == provider.kind && it.id != provider.id } -> SpeechProblem(SpeechField.Name, "${provider.kind.label} is already there: change that one")
            name.isEmpty() -> SpeechProblem(SpeechField.Name, "Name the provider")
            others.any { it.id != provider.id && it.name.trim().equals(name, ignoreCase = true) } -> SpeechProblem(SpeechField.Name, "Another provider is called $name")
            provider.keyFrom != null && provider.kind != SpeechProviderKind.OpenAI -> SpeechProblem(SpeechField.Key, "Only OpenAI can use the assistant's key")
            provider.kind.needsKey && !keyGiven && !keySaved && provider.keyFrom == null -> SpeechProblem(SpeechField.Key, "Enter $name's API key")
            provider.kind.asksAddress && address.isEmpty() -> SpeechProblem(SpeechField.Address, "Enter the server's address")
            provider.kind.asksAddress && !addressAllowed(address) -> SpeechProblem(SpeechField.Address, "Use https:// (http only to this phone)")
            else -> VoiceRules.problem(provider, name)
        }
    }

    /** Why [tag] cannot be voice's language; null when it can, as nothing typed can: the phone's. */
    fun languageProblem(tag: String?): SpeechProblem? =
        SpeechProblem(SpeechField.Language, "Write the language as a tag: en, or en-US").takeUnless { tag.isNullOrBlank() || LANGUAGE.matches(tag.trim()) }

    /** [provider] can serve [way], or why not. */
    fun wayProblem(provider: SpeechProvider, way: SpeechWay): String? = when {
        provider.kind.serves(way) -> null
        way == SpeechWay.Listening -> "${provider.name} cannot listen yet: choose it for reading aloud"
        else -> "${provider.name} cannot read aloud yet: choose it for listening"
    }

    /** An address iCode sends audio to: https, or plain http only to this phone. */
    fun addressAllowed(address: String): Boolean {
        val lower = address.trim().lowercase()
        return lower.startsWith("https://") || LOCAL.any { lower.startsWith(it) }
    }

    /** What a page and the agent say of [provider]: where its audio goes, or what it reads aloud, for [way]. */
    fun where(provider: SpeechProvider, way: SpeechWay = SpeechWay.Listening): String = when {
        provider.kind == SpeechProviderKind.Android -> if (way == SpeechWay.Listening) "Android's speech service" else "This phone"
        provider.kind == SpeechProviderKind.Local -> "This phone, offline"
        provider.kind.asksAddress -> provider.address?.substringAfter("://")?.substringBefore('/')?.ifBlank { null } ?: "Your server"
        way == SpeechWay.Listening -> provider.kind.host.orEmpty()
        else -> VoiceRules.host(provider)
    }

    /** What [provider], a new one, is called among [others]: its kind's name, or with a number where that is taken. */
    fun freeName(provider: SpeechProvider, others: List<SpeechProvider>): String {
        val taken = others.filter { it.id != provider.id }.map { it.name.trim().lowercase() }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) provider.kind.label else "${provider.kind.label} $it" }.first { it.lowercase() !in taken }
    }

    /** [address] is still being typed: nothing is wrong with "http" yet. */
    fun addressBegun(address: String): Boolean = address.trim().lowercase().let { typed -> (LOCAL + "https://").any { it.startsWith(typed) } }

    /** The language's tag as an ISO-639-1 code: `en-US` is `en`. */
    fun languageCode(tag: String): String = tag.substringBefore('-').lowercase()

    private val LANGUAGE = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$")
    private val LOCAL = listOf("http://127.0.0.1", "http://localhost")

    /**
     * What [failure] says, naming [provider] — Android's as "Speech recognition" or "Text-to-speech", as
     * they always have been — for the [way] it served. [detail] is the provider's own words where it gave
     * some; for a network failure, iCode's.
     */
    fun words(failure: SpeechFailure, provider: SpeechProvider, detail: String? = null, way: SpeechWay = SpeechWay.Listening): String {
        val android = provider.kind == SpeechProviderKind.Android
        val listening = way == SpeechWay.Listening
        val who = when {
            !android -> provider.name
            listening -> "Speech recognition"
            else -> "Text-to-speech"
        }
        return when (failure) {
            SpeechFailure.NoKey -> "$who needs its API key"
            SpeechFailure.KeyRefused -> "$who refused the key"
            SpeechFailure.NoCredit -> "$who has no credit left"
            SpeechFailure.Busy -> "$who is busy: try again"
            SpeechFailure.Unreachable -> detail ?: "$who needs the network, and it is not there"
            SpeechFailure.Language -> if (listening) "$who cannot hear this language" else "$who cannot speak this language"
            SpeechFailure.TooLong -> "That was longer than $who takes at once"
            SpeechFailure.Server -> "$who did not answer: try again"
            SpeechFailure.NotAllowed -> "iCode may not use the microphone"
            SpeechFailure.Microphone -> "The microphone could not be read"
            SpeechFailure.Unavailable -> when {
                !android -> "$who is not available on this phone"
                listening -> "This phone has no speech recognition"
                else -> "This phone has no text-to-speech engine"
            }
            SpeechFailure.NoModel -> "$who needs its model"
            SpeechFailure.NothingHeard -> "Nothing was heard"
            SpeechFailure.Failed -> listOfNotNull("$who failed", detail?.take(DETAIL_CHARS)).joinToString(": ").let { if (detail == null) "$it: try again" else it }
        }
    }

    /** What a row says of [failure], in a few words; null for one that passes by itself. */
    fun brief(failure: SpeechFailure): String? = when (failure) {
        SpeechFailure.NoKey -> "Needs its API key"
        SpeechFailure.KeyRefused -> "Refused the key"
        SpeechFailure.NoCredit -> "Its account has no credit left"
        SpeechFailure.Unavailable -> "Not on this phone"
        else -> null
    }

    /** Why [provider] could not listen, short enough for a bar; [trouble]'s own words where only they say it. */
    fun reason(trouble: SpeechTrouble, provider: SpeechProvider): String = brief(trouble.failure) ?: when (trouble.failure) {
        SpeechFailure.Busy -> "${provider.name} is busy"
        SpeechFailure.Unreachable -> "${provider.name} needs the network"
        SpeechFailure.Language -> "${provider.name} cannot hear this language"
        SpeechFailure.TooLong -> "That was too long"
        SpeechFailure.Server -> "No answer from ${provider.name}"
        SpeechFailure.NoModel -> "Its model is not here yet"
        else -> trouble.words
    }

    /** A provider's own words are shown up to this long. */
    private const val DETAIL_CHARS = 160
}
