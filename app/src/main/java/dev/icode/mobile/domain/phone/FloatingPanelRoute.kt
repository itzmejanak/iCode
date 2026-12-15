package dev.icode.mobile.domain.phone

import org.json.JSONArray
import org.json.JSONObject

/**
 * Typed inline navigation routes inside the floating assistant panel.
 *
 * Every menu, step list, step detail, and text selector lives inside the existing overlay sheet
 * rather than spawning detached Android dialogs. Back pops one level; closing the panel or
 * surviving process death always returns to a defined state ([FloatingPanelNav.onClose]).
 */
sealed interface FloatingPanelRoute {
    /** Main floating conversation / welcome view. */
    data object Chat : FloatingPanelRoute

    /** Inline Chats drawer with search, relative timestamps, inline rename, and row menus. */
    data object Chats : FloatingPanelRoute

    /** Inline Model picker. */
    data object Model : FloatingPanelRoute

    /** Vertical rail listing every step in a multi-step run (`entryKey` of `AssistantEntry.Steps`). */
    data class StepsRun(val entryKey: String) : FloatingPanelRoute

    /** Detailed view for a single tool step (command, file actions, output, or live terminal). */
    data class StepDetail(val entryKey: String, val stepKey: String) : FloatingPanelRoute

    /** Distinct role-badged inline action drawer opened by long press (or chat row `⋯`). */
    data class RowMenu(val target: PanelMenuTarget) : FloatingPanelRoute

    /** Inline text selection page with overlay Copy / Select All toolbar. */
    data class SelectText(val title: String, val subtitle: String, val text: String) : FloatingPanelRoute
}

/** What a floating panel long-press action menu targets; determines both header identity and actions. */
sealed interface PanelMenuTarget {
    data class UserMessage(val entryKey: String) : PanelMenuTarget
    data class Answer(val entryKey: String) : PanelMenuTarget
    data class Step(val entryKey: String, val stepKey: String) : PanelMenuTarget
    data class ChatSession(val sessionId: String) : PanelMenuTarget
}

/** Immutable navigation stack for the floating panel with deterministic pop, close, and reconciliation. */
data class FloatingPanelNav(
    val stack: List<FloatingPanelRoute> = listOf(FloatingPanelRoute.Chat),
) {
    val current: FloatingPanelRoute
        get() = stack.lastOrNull() ?: FloatingPanelRoute.Chat

    val canPop: Boolean
        get() = stack.size > 1

    fun push(route: FloatingPanelRoute): FloatingPanelNav {
        if (current == route) return this
        val base = stack.ifEmpty { listOf(FloatingPanelRoute.Chat) }
        return FloatingPanelNav(base + route)
    }

    fun replaceTop(route: FloatingPanelRoute): FloatingPanelNav {
        if (stack.size <= 1) return FloatingPanelNav(listOf(FloatingPanelRoute.Chat, route))
        return FloatingPanelNav(stack.dropLast(1) + route)
    }

    fun pop(): FloatingPanelNav {
        if (stack.size <= 1) return this
        return FloatingPanelNav(stack.dropLast(1))
    }

    fun resetToChat(): FloatingPanelNav = FloatingPanelNav(listOf(FloatingPanelRoute.Chat))

    /**
     * Defined return point on panel close or hands-off clear: dismisses ephemeral menus, step pages,
     * pickers, and text selection so reopening starts cleanly at [FloatingPanelRoute.Chat].
     */
    fun onClose(): FloatingPanelNav = resetToChat()

    /**
     * Unwinds any routes whose backing chat entry, step, or session no longer exists (for example
     * after switching chats, compacting, or deleting a message/session).
     */
    fun reconcile(
        validEntryKeys: Set<String>,
        validStepKeys: Set<String>,
        validSessionIds: Set<String>,
    ): FloatingPanelNav {
        if (stack.size <= 1) return this
        val kept = ArrayList<FloatingPanelRoute>(stack.size)
        for (route in stack) {
            val valid = when (route) {
                FloatingPanelRoute.Chat,
                FloatingPanelRoute.Chats,
                FloatingPanelRoute.Model,
                is FloatingPanelRoute.SelectText,
                -> true
                is FloatingPanelRoute.StepsRun -> route.entryKey in validEntryKeys
                is FloatingPanelRoute.StepDetail -> route.entryKey in validEntryKeys && route.stepKey in validStepKeys
                is FloatingPanelRoute.RowMenu -> when (val target = route.target) {
                    is PanelMenuTarget.UserMessage -> target.entryKey in validEntryKeys
                    is PanelMenuTarget.Answer -> target.entryKey in validEntryKeys
                    is PanelMenuTarget.Step -> target.entryKey in validEntryKeys && target.stepKey in validStepKeys
                    is PanelMenuTarget.ChatSession -> target.sessionId in validSessionIds
                }
            }
            if (!valid) break
            kept.add(route)
        }
        val normalized = kept.ifEmpty { listOf(FloatingPanelRoute.Chat) }
        return if (normalized == stack) this else FloatingPanelNav(normalized)
    }
}

/**
 * Durable floating-panel draft & return-point snapshot persisted across panel close and process death.
 * Never persists transient menus, step sheets, or selection state.
 */
data class FloatingPanelSavedState(
    val draft: String = "",
    val attachmentLocations: List<String> = emptyList(),
    val attachmentNames: List<String> = emptyList(),
    val attachmentKinds: List<String> = emptyList(),
    val tall: Boolean = false,
) {
    fun encode(): String = JSONObject()
        .put("draft", draft)
        .put("locations", JSONArray(attachmentLocations))
        .put("names", JSONArray(attachmentNames))
        .put("kinds", JSONArray(attachmentKinds))
        .put("tall", tall)
        .toString()

    companion object {
        fun decode(raw: String?): FloatingPanelSavedState {
            if (raw.isNullOrBlank()) return FloatingPanelSavedState()
            return runCatching {
                val json = JSONObject(raw)
                val locations = json.optJSONArray("locations")?.toStringList().orEmpty()
                val names = json.optJSONArray("names")?.toStringList().orEmpty()
                val kinds = json.optJSONArray("kinds")?.toStringList().orEmpty()
                val count = minOf(locations.size, names.size, kinds.size)
                FloatingPanelSavedState(
                    draft = json.optString("draft"),
                    attachmentLocations = locations.take(count),
                    attachmentNames = names.take(count),
                    attachmentKinds = kinds.take(count),
                    tall = json.optBoolean("tall"),
                )
            }.getOrDefault(FloatingPanelSavedState())
        }

        private fun JSONArray.toStringList(): List<String> = (0 until length()).map { optString(it) }
    }
}
