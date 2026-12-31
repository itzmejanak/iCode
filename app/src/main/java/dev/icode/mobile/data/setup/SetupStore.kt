package dev.icode.mobile.data.setup

import android.content.Context
import android.content.SharedPreferences
import dev.icode.mobile.data.io.commitOrFail
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.setup.SetupNews
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupState
import dev.icode.mobile.domain.setup.SetupWishes

/** The answers about setting iCode up (docs/first-start-and-setup.md), in the preferences `icode.setup`: what is ready is never written here. */
internal class SetupStore(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(NAME, Context.MODE_PRIVATE))

    /** Null before the first answer: iCode has not asked yet. */
    fun read(): SetupState? {
        if (!preferences.contains(ANSWERED)) return null
        fun <T : Enum<T>> named(key: String, all: List<T>): T? = preferences.getString(key, null)?.let { name -> all.firstOrNull { it.name == name } }
        val answered = preferences.getStringSet(ANSWERED, null).orEmpty()
        return SetupState(
            answered = SetupPage.entries.filterTo(mutableSetOf()) { it.name in answered },
            wishes = SetupWishes(
                linux = preferences.getBoolean(LINUX, false),
                tools = preferences.getStringSet(TOOLS, null)?.toSet(),
                licences = preferences.getStringSet(LICENCES, null).orEmpty().toSet(),
                agent = preferences.getString(AGENT, null)?.let(CodingAgentKind::of),
                model = named(MODEL, AssistantProviderKind.entries),
                listening = preferences.getString(LISTENING, null),
            ),
            news = named(NEWS, SetupNews.entries),
            listeningAnswered = preferences.getBoolean(LISTENING_ANSWERED, false),
            known = preferences.getBoolean(KNOWN, false),
        )
    }

    fun write(state: SetupState) = preferences.commitOrFail("Unable to save the setup") {
        putStringSet(ANSWERED, state.answered.mapTo(mutableSetOf()) { it.name })
        putBoolean(LINUX, state.wishes.linux)
        putStringSet(TOOLS, state.wishes.tools)
        putStringSet(LICENCES, state.wishes.licences)
        putString(AGENT, state.wishes.agent?.id)
        putString(MODEL, state.wishes.model?.name)
        putString(LISTENING, state.wishes.listening)
        putString(NEWS, state.news?.name)
        putBoolean(LISTENING_ANSWERED, state.listeningAnswered)
        putBoolean(KNOWN, state.known)
    }

    private companion object {
        const val NAME = "icode.setup"
        const val ANSWERED = "answered"
        const val LINUX = "linux"
        const val TOOLS = "tools"
        const val LICENCES = "licences"
        const val AGENT = "agent"
        const val MODEL = "model"
        const val LISTENING = "listening"
        const val NEWS = "news"
        const val LISTENING_ANSWERED = "listeningAnswered"
        const val KNOWN = "known"
    }
}
