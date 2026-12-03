package dev.icode.mobile.domain.phone

/**
 * What the user sees once the assistant's work on the phone is done (docs/voice-and-phone-control.md;
 * owner's design, 2026-12-03): the app it worked in, with a short Done note, or the floating panel
 * with its answer. The assistant says which with `phone_done`; without it, a short reply leaves the
 * app and a longer one opens the panel. A turn that failed always opens the panel, to say why.
 */
enum class PhoneFinish {
    /** The result is on screen: a video playing, a message sent, a setting changed. */
    App,

    /** The result is something to read. */
    Answer;

    companion object {
        /** Up to this long, on one line, a reply is a note: the app stays on screen. */
        const val NOTE_CHARS = 120

        /** What [reply] is shown in, as the assistant [chosen] — or not — and whether its turn [failed]. */
        fun after(chosen: PhoneFinish?, reply: String?, failed: Boolean): PhoneFinish {
            if (failed) return Answer
            if (chosen != null) return chosen
            val text = reply.orEmpty().trim()
            return if ('\n' !in text && text.length <= NOTE_CHARS) App else Answer
        }

        /** The reply as the Done note says it: its first line, without Markdown's marks. */
        fun note(reply: String?): String =
            reply.orEmpty().lineSequence().map(String::trim).firstOrNull(String::isNotEmpty).orEmpty().replace(MARKS, "").trim()

        private val MARKS = Regex("[*_`#]+")
    }
}
