package dev.icode.mobile.domain.voice

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * What is spoken of the assistant (docs/voice-and-phone-control.md): its replies and its questions, read
 * as a person reads them — no Markdown, no code blocks, no links — sentence by sentence as they are
 * written ([ready]).
 */
object SpokenText {
    private val FENCE = Regex("(?ms)^\\s*(```|~~~).*?(^\\s*\\1\\s*$|\\z)")
    private val IMAGE = Regex("!\\[[^]]*]\\([^)]*\\)")
    private val LINK = Regex("\\[([^]]*)]\\([^)]*\\)")
    private val URL = Regex("<?\\b(?:https?|ftp)://\\S+>?")
    private val TAG = Regex("</?[A-Za-z][^>]*>")
    private val LINE_MARK = Regex("^\\s*(?:#{1,6}\\s+|>\\s?|[-*+]\\s+|\\d+[.)]\\s+)+")
    private val RULE = Regex("^\\s*(?:[-*_]\\s*){3,}$|^\\s*\\|?\\s*:?-{3,}.*$")
    private val EMPHASIS = Regex("\\*{1,3}|~~|`+|(?<![\\p{L}\\p{N}])_{1,3}|_{1,3}(?![\\p{L}\\p{N}])")
    private val SPACE = Regex("[ \\t]+")
    private val STOPPED = Regex("[.!?…:;,。！？]$")
    private val SENTENCE = Regex("(?<=[.!?…。！？])\\s+")
    private val FENCE_LINE = Regex("(?m)^\\s*(```|~~~)")

    /** [day] as it is said in the language of [tag] (BCP-47): what a voice reads to be heard. */
    fun today(day: LocalDate, tag: String): String = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Locale.forLanguageTag(tag)))

    /** Where a sentence may end while text still comes: a stop after a word (not "1." of a list, nor "3.5"), or a line's end. */
    private val BOUNDARY = Regex("(?<=[^\\s\\d][.!?…])\\s|(?<=[。！？])|\\n")
    private val CLAUSE_BREAK = Regex("(?:[,;:]\\s|\\s—\\s)")
    private val ABBREVIATIONS = setOf(
        "dr.", "mr.", "mrs.", "ms.", "prof.", "sr.", "jr.", "st.",
        "vs.", "etc.", "e.g.", "i.e.", "a.m.", "p.m.", "u.s.", "u.k.",
    )
    private val SEMVER = Regex("\\bv(\\d+)\\.(\\d+)\\.(\\d+)\\b")
    private val DATA_UNIT = Regex("\\b(\\d+(?:\\.\\d+)?)\\s*(KB|MB|GB|TB)\\b", RegexOption.IGNORE_CASE)
    private val FREQ_UNIT = Regex("\\b(\\d+(?:\\.\\d+)?)\\s*(kHz|MHz|GHz|Hz)\\b", RegexOption.IGNORE_CASE)
    private val MS_UNIT = Regex("\\b(\\d+(?:\\.\\d+)?)\\s*ms\\b")
    private val PERCENT = Regex("(\\d+(?:\\.\\d+)?)\\s*%")
    private const val FIRST_CLAUSE_MIN_TEXT = 60
    private const val FIRST_CLAUSE_MIN_INDEX = 20

    /** [markdown] as it is read aloud; a line that ends without a stop gets one, so a heading or a list pauses. */
    fun of(markdown: String): String = markdown
        .replace(FENCE, "\n")
        .replace(IMAGE, "")
        .replace(LINK, "$1")
        .replace(URL, "")
        .replace(TAG, "")
        .lines()
        .filterNot { RULE.matches(it) }
        .map { line -> line.replace(LINE_MARK, "").replace('|', ' ').replace(EMPHASIS, "").replace(SPACE, " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ") { if (STOPPED.containsMatchIn(it)) it else "$it." }

    /** Expands common version, unit, and percentage tokens for natural local/neural TTS pronunciation (#80). */
    fun normalizeForSpeech(text: String): String = text
        .replace(SEMVER) { m -> "version ${m.groupValues[1]} point ${m.groupValues[2]} point ${m.groupValues[3]}" }
        .replace(DATA_UNIT) { m ->
            val unit = when (m.groupValues[2].lowercase()) {
                "kb" -> "kilobytes"
                "mb" -> "megabytes"
                "gb" -> "gigabytes"
                else -> "terabytes"
            }
            "${m.groupValues[1]} $unit"
        }
        .replace(FREQ_UNIT) { m ->
            val unit = when (m.groupValues[2].lowercase()) {
                "khz" -> "kilohertz"
                "mhz" -> "megahertz"
                "ghz" -> "gigahertz"
                else -> "hertz"
            }
            "${m.groupValues[1]} $unit"
        }
        .replace(MS_UNIT) { m -> "${m.groupValues[1]} milliseconds" }
        .replace(PERCENT) { m -> "${m.groupValues[1]} percent" }

    /** [text] in parts of at most [max] characters, cut between sentences, else between words. */
    fun parts(text: String, max: Int): List<String> {
        val parts = mutableListOf<String>()
        var current = ""
        fun add(piece: String) {
            current = when {
                current.isEmpty() -> piece
                current.length + 1 + piece.length <= max -> "$current $piece"
                else -> piece.also { parts += current }
            }
        }
        splitSentences(text).forEach { sentence ->
            if (sentence.length <= max) add(sentence) else sentence.split(' ').flatMap { it.chunked(max) }.forEach(::add)
        }
        if (current.isNotEmpty()) parts += current
        return parts
    }

    /**
     * What of [raw] — a reply as far as it has been written — can be said now, and how much of it that
     * takes: its whole sentences, never a code block not yet closed nor a sentence cut in a block; all of
     * it once [final]. When [firstClause] is true before [final], a long opening sentence breaks early at
     * its first natural clause boundary to reduce time-to-first-audio (#80).
     */
    fun ready(raw: String, final: Boolean, firstClause: Boolean = false): Ready {
        val fences = FENCE_LINE.findAll(raw).map { it.range.first }.toList()
        fun outsideCode(at: Int) = fences.count { it < at } % 2 == 0
        var end = if (final) {
            raw.length
        } else {
            BOUNDARY.findAll(raw)
                .filter { match -> outsideCode(match.range.last + 1) && isRealBoundary(raw, match) }
                .map { it.range.last + 1 }
                .lastOrNull() ?: 0
        }
        if (!final && firstClause && end == 0 && raw.length >= FIRST_CLAUSE_MIN_TEXT) {
            end = CLAUSE_BREAK.findAll(raw)
                .firstOrNull { match -> match.range.first >= FIRST_CLAUSE_MIN_INDEX && outsideCode(match.range.last + 1) }
                ?.let { it.range.last + 1 } ?: 0
        }
        if (end == 0) return Ready(emptyList(), 0)
        return Ready(splitSentences(of(raw.substring(0, end))), end)
    }

    private fun splitSentences(text: String): List<String> {
        val matches = SENTENCE.findAll(text).filter { isRealBoundary(text, it) }.toList()
        if (matches.isEmpty()) return listOf(text.trim()).filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        var start = 0
        for (match in matches) {
            val piece = text.substring(start, match.range.first).trim()
            if (piece.isNotEmpty()) result += piece
            start = match.range.last + 1
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) result += tail
        return result
    }

    private fun isRealBoundary(text: String, match: MatchResult): Boolean {
        val breakChar = text.getOrNull(match.range.first) ?: return true
        if (breakChar == '\n') return true
        val stopIdx = match.range.first - 1
        if (stopIdx < 0 || text[stopIdx] != '.') return true
        val tokenStart = text.lastIndexOfAny(charArrayOf(' ', '\t', '\n', '(', '[', '"', '\''), stopIdx) + 1
        val token = text.substring(tokenStart, stopIdx + 1).lowercase()
        if (token in ABBREVIATIONS) return false
        if (token.length >= 3 && token.dropLast(1).contains('.')) return false
        val next = text.getOrNull(match.range.last + 1)
        return next == null || !next.isLowerCase()
    }

    /** [sentences] to say, taken from the first [taken] characters of a reply. */
    data class Ready(val sentences: List<String>, val taken: Int)
}
