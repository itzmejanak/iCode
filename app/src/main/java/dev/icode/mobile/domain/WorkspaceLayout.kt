package dev.icode.mobile.domain

// Where the workspace tools stand and how the frame around them looks (design/v2/workspace/Tree Redesign.html, S6).

/** Where the workspace tools stand: left rail, right rail, or bottom tab bar. */
enum class ToolsLayout { Left, Right, Bottom }

/**
 * Persisted layout for workspaces, either app-wide or overridden for one workspace.
 * Older stores without a value read the defaults.
 */
data class WorkspaceLayout(
    val tools: ToolsLayout = ToolsLayout.Left,
    val roomyRows: Boolean = false,
    val gitWords: Boolean = false,
    val openEditors: Boolean = true,
    val toolsBesideCode: Boolean = false,
    val statusBar: Boolean = true,
) {
    fun encode(): String = listOf(
        "tools=${tools.name}",
        "roomy=${flag(roomyRows)}",
        "gitWords=${flag(gitWords)}",
        "openEditors=${flag(openEditors)}",
        "besideCode=${flag(toolsBesideCode)}",
        "statusBar=${flag(statusBar)}",
    ).joinToString(",")

    fun summary(onlyHere: Boolean): String {
        val where = when (tools) {
            ToolsLayout.Left -> "Tools on the left"
            ToolsLayout.Right -> "Tools on the right"
            ToolsLayout.Bottom -> "Tools at the bottom"
        }
        return "$where, ${if (onlyHere) "only here" else "as everywhere"}"
    }

    companion object {
        /** Decodes [raw], defaulting missing keys and ignoring unknown future keys; null if blank or malformed. */
        fun decode(raw: String?): WorkspaceLayout? {
            if (raw.isNullOrBlank()) return null
            val defaults = WorkspaceLayout()
            val entries = raw.split(',').mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) return@mapNotNull null
                part.substring(0, eq).trim() to part.substring(eq + 1).trim()
            }.toMap()
            if (entries.isEmpty()) return null
            val tools = entries["tools"]?.let { name -> ToolsLayout.entries.firstOrNull { it.name == name } }
                ?: if ("tools" in entries) return null else defaults.tools
            return WorkspaceLayout(
                tools = tools,
                roomyRows = entries.bool("roomy", defaults.roomyRows),
                gitWords = entries.bool("gitWords", defaults.gitWords),
                openEditors = entries.bool("openEditors", defaults.openEditors),
                toolsBesideCode = entries.bool("besideCode", defaults.toolsBesideCode),
                statusBar = entries.bool("statusBar", defaults.statusBar),
            )
        }

        private fun flag(value: Boolean) = if (value) "1" else "0"

        private fun Map<String, String>.bool(key: String, default: Boolean): Boolean = when (this[key]) {
            "1", "true" -> true
            "0", "false" -> false
            else -> default
        }
    }
}
