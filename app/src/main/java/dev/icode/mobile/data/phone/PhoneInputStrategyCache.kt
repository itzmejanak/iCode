package dev.icode.mobile.data.phone

/**
 * Bounded per-turn cache of winning text-delivery strategies and delivery verification helpers (#90).
 */
internal class PhoneInputStrategyCache(private val maxEntries: Int = MAX_ENTRIES) {
    enum class Strategy { SetText, Ime, Shizuku, LegacyPaste }

    private data class Key(val pkg: String, val inWeb: Boolean, val multiLine: Boolean)

    private val lock = Any()
    private val entries = object : LinkedHashMap<Key, Strategy>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Strategy>): Boolean =
            size > maxEntries
    }

    fun get(pkg: String?, inWeb: Boolean, multiLine: Boolean): Strategy? {
        val key = Key(pkg.orEmpty(), inWeb, multiLine)
        return synchronized(lock) { entries[key] }
    }

    fun put(pkg: String?, inWeb: Boolean, multiLine: Boolean, strategy: Strategy) {
        val key = Key(pkg.orEmpty(), inWeb, multiLine)
        synchronized(lock) { entries[key] = strategy }
    }

    fun reset() {
        synchronized(lock) { entries.clear() }
    }

    internal suspend fun deliver(
        pkg: String?,
        inWeb: Boolean,
        multiLine: Boolean,
        allowSetText: Boolean,
        canUseIme: Boolean,
        canUseShizuku: Boolean,
        canUseLegacyPaste: Boolean,
        focusOnFallback: Boolean,
        arrived: () -> Boolean,
        focus: suspend () -> Unit,
        trySetText: suspend () -> Boolean,
        tryIme: suspend () -> Boolean,
        tryShizuku: suspend () -> Boolean,
        tryLegacyPaste: () -> Boolean,
    ): Boolean {
        fun record(strategy: Strategy): Boolean {
            put(pkg, inWeb, multiLine, strategy)
            return true
        }
        val cached = get(pkg, inWeb, multiLine)
        // Re-check arrival before each fallback so async commits never double-type (#58).
        if (cached == Strategy.Ime && canUseIme) {
            if (focusOnFallback) focus()
            if (tryIme() || arrived()) return record(Strategy.Ime)
        }
        if (allowSetText && (trySetText() || arrived())) return record(Strategy.SetText)
        if (focusOnFallback) {
            focus()
            if (arrived()) return if (allowSetText) record(Strategy.SetText) else true
        }
        if (inWeb && canUseIme && !arrived() && (tryIme() || arrived())) return record(Strategy.Ime)
        if (allowSetText && !arrived() && (trySetText() || arrived())) return record(Strategy.SetText)
        if (!inWeb && canUseIme && !arrived() && (tryIme() || arrived())) return record(Strategy.Ime)
        if (canUseShizuku && !arrived() && tryShizuku()) return record(Strategy.Shizuku)
        if (canUseLegacyPaste && !arrived() && tryLegacyPaste()) return record(Strategy.LegacyPaste)
        return arrived()
    }

    companion object {
        private const val MAX_ENTRIES = 32

        fun matchesExpected(after: String, expected: String): Boolean =
            after == expected || after.trim() == expected.trim()

        fun matchesDelivery(after: String, before: String, text: String, replace: Boolean): Boolean {
            val expected = if (replace) text else before + text
            if (matchesExpected(after, expected)) return true
            if (after == before) return false
            if (replace) {
                return '\n' in text && normalize(after) == normalize(text)
            }
            return matchesAppend(after, before, text)
        }

        private fun matchesAppend(after: String, before: String, text: String): Boolean {
            val added = normalize(text)
            if (added.isEmpty()) return true
            val normBefore = normalizeNewlines(before)
            val normAfter = normalizeNewlines(after)
            if (normAfter.length < normBefore.length + added.length) return false
            val tail = normAfter.substring(normBefore.length)
            val idx = tail.indexOf(added)
            if (idx < 0) return false
            val prefix = tail.substring(0, idx)
            val suffix = tail.substring(idx + added.length)
            return prefix.none(Char::isLetterOrDigit) && suffix.none(Char::isLetterOrDigit)
        }

        private fun normalizeNewlines(value: String): String =
            value.replace("\r\n", "\n").replace('\r', '\n')

        private fun normalize(value: String): String =
            normalizeNewlines(value).trim()
    }
}
