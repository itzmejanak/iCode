package dev.icode.mobile.domain

import dev.icode.mobile.domain.setup.SetupAssistant
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupPart

/** Answers about setting up: they never wait on the mutation lock. */
sealed interface SetupIntent : ICodeIntent {
    /** [page] is answered; it does not come back. */
    data class Answered(val page: SetupPage) : SetupIntent

    /** Bring [agent], with Linux and its tools where they are missing, and let it answer. */
    data class SetUpAgent(val agent: CodingAgentKind = SetupDefaults.AGENT) : SetupIntent

    /** Bring Linux; the user chooses the agent, or the model, themselves. */
    data class SetUpLinux(val choose: SetupAssistant) : SetupIntent

    /** "Later": Home's bar says once more how it begins. [all]: the other pages wait too, there being no internet. */
    data class Later(val all: Boolean = false) : SetupIntent

    /** Bring [model] and listen with it, to [language] (a BCP-47 tag) or the phone's own. */
    data class ListenHere(val model: String, val language: String? = null) : SetupIntent

    /** Android listens: a choice, not the lack of one. */
    data object ListenWithAndroid : SetupIntent

    /** [part] again, after it failed. */
    data class Retry(val part: SetupPart) : SetupIntent

    /** Home's bar was read, or closed. */
    data object BarSeen : SetupIntent
}
