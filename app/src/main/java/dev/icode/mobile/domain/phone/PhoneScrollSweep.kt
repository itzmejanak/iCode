package dev.icode.mobile.domain.phone

/**
 * Aggregates read-only intermediate viewports captured during multi-swipe or long-distance scrolls
 * so the agent never misses questions, field values, or list entries it scrolled past.
 * Strictly separates historical read-only context from the authoritative current landing screen.
 */
object PhoneScrollSweep {
    const val MAX_CAPTURED_LINES = 120

    fun build(
        intermediateScreens: List<PhoneScreen>,
        finalScreen: PhoneScreen,
        requestedSwipes: Int,
        completedSwipes: Int,
        reachedEnd: Boolean,
        direction: PhoneDirection,
    ): String {
        val header = buildString {
            append("Scrolled ").append(direction.name.lowercase()).append(' ')
            append(completedSwipes).append('/').append(requestedSwipes).append(if (requestedSwipes == 1) " time" else " times")
            if (reachedEnd) append(" (reached end of scrollable area)")
        }
        if (intermediateScreens.isEmpty()) return header

        val finalKeys = finalScreen.elements.mapNotNullTo(HashSet()) { keyOf(it) }
        val seen = HashSet<String>(finalKeys)
        val captured = ArrayList<String>()

        for (screen in intermediateScreens) {
            for (el in screen.elements) {
                if (el.role == "web page") continue
                val key = keyOf(el) ?: continue
                if (!seen.add(key)) continue
                val line = formatElement(el)
                if (line.isNotEmpty()) {
                    captured += line
                    if (captured.size >= MAX_CAPTURED_LINES) break
                }
            }
            if (captured.size >= MAX_CAPTURED_LINES) break
        }
        if (captured.isEmpty()) return header

        val truncated = captured.size >= MAX_CAPTURED_LINES
        return buildString {
            appendLine(header)
            appendLine()
            appendLine("Scrolled past (read-only context — do NOT act on these items; act only on the current screen below):")
            captured.forEach { append("- ").appendLine(it) }
            if (truncated) appendLine("(truncated at $MAX_CAPTURED_LINES unique items)")
        }.trimEnd()
    }

    private fun keyOf(el: PhoneElement): String? {
        val label = el.label.replace(WS, " ").trim().lowercase()
        val states = meaningfulStates(el).joinToString("|").lowercase()
        if (label.isEmpty() && states.isEmpty()) return null
        return "${el.role}|$label|$states"
    }

    private fun formatElement(el: PhoneElement): String {
        val label = el.label.replace(WS, " ").trim()
        val states = meaningfulStates(el)
        if (label.isEmpty() && states.isEmpty()) return ""
        return buildString {
            append(el.role)
            if (label.isNotEmpty()) append(" \"").append(label).append('"')
            states.forEach { append(" · ").append(it) }
        }
    }

    private fun meaningfulStates(el: PhoneElement): List<String> =
        el.states.filterNot { it == "focused" || it == "selected" }

    private val WS = Regex("\\s+")
}
