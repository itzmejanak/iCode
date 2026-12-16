package dev.icode.mobile.domain.phone

/**
 * Structured semantic diff between consecutive [PhoneScreen] snapshots (docs/voice-and-phone-control.md).
 * Gives the LLM a concise one-line verification summary (`Delta: ...`) right above the settled screen
 * so it immediately sees what changed (app switch, field values, toggles, newly appeared popup/modal
 * controls, keyboard state, or genuine no-op) without re-scanning every element mentally.
 */
object PhoneDiff {
    data class Summary(
        val changed: Boolean,
        val line: String,
        val appChanged: Boolean = false,
        val modalAppeared: Boolean = false,
    )

    fun summarize(before: PhoneScreen?, after: PhoneScreen): Summary {
        if (before == null) return Summary(changed = true, line = "")
        val changed = PhoneWeb.changed(before, after)
        if (!changed) return Summary(changed = false, line = "Unchanged: no visible UI delta")

        val parts = mutableListOf<String>()
        val appChanged = before.app != after.app
        if (appChanged) {
            val dest = after.title?.takeIf { it.isNotBlank() }?.let { "$it (${after.app})" } ?: after.app
            parts += "switched to ${dest.take(MAX_PART)}"
        } else if (!after.title.isNullOrBlank() && before.title != after.title) {
            parts += "title → \"${after.title.take(MAX_LABEL)}\""
        }

        if (!before.keyboard && after.keyboard) parts += "keyboard opened"
        else if (before.keyboard && !after.keyboard) parts += "keyboard closed"

        var modalAppeared = false
        if (!appChanged) {
            val updates = stateUpdates(before, after)
            if (updates.isNotEmpty()) {
                parts += "updated: " + formatList(updates, MAX_ITEMS)
            }
            val beforeLabels = before.elements.mapNotNullTo(HashSet()) { normLabel(it) }
            val afterLabels = after.elements.mapNotNullTo(LinkedHashSet()) { normLabel(it) }
            val appeared = afterLabels.filter { it !in beforeLabels }
            val removedCount = beforeLabels.count { it !in afterLabels }
            if (appeared.isNotEmpty()) {
                modalAppeared = after.elements.any { el ->
                    normLabel(el) in appeared && (el.role == "menu item" || MODAL_WORDS.any { el.label.contains(it, ignoreCase = true) })
                }
                parts += "appeared: " + formatList(appeared.map { "\"${it.take(MAX_LABEL)}\"" }, MAX_ITEMS)
            } else if (removedCount > 0 && updates.isEmpty()) {
                parts += "closed/removed $removedCount ${if (removedCount == 1) "item" else "items"}"
            }
        }

        val line = if (parts.isEmpty()) "Delta: screen layout updated" else "Delta: ${parts.joinToString(" · ")}"
        return Summary(changed = true, line = line, appChanged = appChanged, modalAppeared = modalAppeared)
    }

    private fun stateUpdates(before: PhoneScreen, after: PhoneScreen): List<String> {
        val beforeMap = HashMap<Pair<String, String>, List<String>>()
        before.elements.forEach { el ->
            if (el.role in STATEFUL_ROLES && el.label.isNotEmpty()) {
                beforeMap.putIfAbsent(el.role to el.label, meaningfulStates(el))
            }
        }
        val out = mutableListOf<String>()
        after.elements.forEach { el ->
            if (el.role in STATEFUL_ROLES && el.label.isNotEmpty()) {
                val prev = beforeMap[el.role to el.label] ?: return@forEach
                val next = meaningfulStates(el)
                if (prev != next && next.isNotEmpty() && "password" !in next) {
                    val value = next.joinToString(", ")
                    out += "\"${el.label.take(MAX_LABEL)}\" → $value"
                }
            }
        }
        return out
    }

    private fun meaningfulStates(el: PhoneElement): List<String> =
        el.states.filterNot { it == "focused" || it == "selected" }

    private fun normLabel(el: PhoneElement): String? =
        el.label.trim().takeIf { it.isNotEmpty() && el.role != "web page" }

    private fun formatList(items: List<String>, max: Int): String =
        if (items.size <= max) items.joinToString(", ") else items.take(max).joinToString(", ") + " (+${items.size - max} more)"

    private val STATEFUL_ROLES = setOf("field", "checkbox", "switch", "radio", "slider", "dropdown")
    private val MODAL_WORDS = listOf("notice", "alert", "confirm", "dismiss", "cancel", "permission", "allow")
    private const val MAX_ITEMS = 3
    private const val MAX_LABEL = 42
    private const val MAX_PART = 64
}
