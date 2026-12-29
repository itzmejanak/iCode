package dev.icode.mobile.domain.phone

import java.util.concurrent.ConcurrentHashMap

/**
 * iCode's own clipboard (docs/phone-control-engine.md, C3 and C4): texts on their way from one control to
 * another, each under a name. They go whole and exact, the model does not have to repeat them, and what the
 * user copied stays on the phone's clipboard. In memory alone, for as long as whoever made it needs it.
 */
class PhoneCarry {
    private val texts = ConcurrentHashMap<String, String>()

    val names: Set<String> get() = texts.keys.toSortedSet()

    operator fun get(name: String): String? = texts[name]

    fun keep(name: String, text: String) { texts[name] = text }
}
