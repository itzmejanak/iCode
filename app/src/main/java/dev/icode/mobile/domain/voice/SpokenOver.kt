package dev.icode.mobile.domain.voice

/**
 * What the user meant by speaking while the assistant spoke or worked (#80). A sound alone means
 * nothing: only recognized words change anything, and only [Stop] touches the work in hand.
 */
enum class SpokenOver {
    /** Nothing was said, or only that they are listening: the assistant goes on where it was. */
    Nothing,

    /** Stop talking; what it is working on goes on. */
    Quiet,

    /** Stop talking, and stop the work. */
    Stop,

    /** Something to answer. */
    Words,
    ;

    companion object {
        internal val FILLERS = TurnEndRules.FILLERS + setOf("mhm", "mhmm", "mm-hmm", "uh-huh")
        private val LISTENING = setOf("yeah", "yes", "yep", "right", "ok", "okay", "sure", "got it", "i see", "good", "great", "nice", "cool", "हाँ", "हां", "जी", "अच्छा", "ठीक", "ठीक है", "haan", "accha", "theek hai")
        private val QUIET = setOf("quiet", "be quiet", "shush", "shut up", "stop talking", "enough", "wait", "hold on", "one second", "बस", "चुप", "चुप रहो", "रुको", "एक मिनट", "bas", "chup", "chup raho", "ruko", "ek minute")
        private val STOP = setOf("stop", "stop it", "stop that", "stop now", "stop working", "cancel", "cancel it", "cancel that", "abort", "never mind", "nevermind", "forget it", "बंद करो", "बस करो", "रोको", "रोक दो", "रद्द करो", "स्टॉप", "band karo", "bas karo", "roko", "rok do")
        internal val POLITE = setOf("please", "now", "hey", "icode", "प्लीज़", "प्लीज", "कृपया")

        /**
         * What [said] means; null or blank when nothing was recognized. With [asked] the assistant has
         * just put a question, so "yes" is its answer.
         */
        fun of(said: String?, asked: Boolean): SpokenOver {
            val words = SpokenAnswer.words(said.orEmpty()).filterNot { it in FILLERS }
            val text = words.joinToString(" ")
            val bare = words.filterNot { it in POLITE }.joinToString(" ")
            return when {
                text.isEmpty() -> Nothing
                bare in STOP -> Stop
                bare in QUIET -> Quiet
                text in LISTENING -> if (asked) Words else Nothing
                else -> Words
            }
        }
    }
}
