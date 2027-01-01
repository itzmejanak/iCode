package dev.icode.mobile.domain

// The run that installs or removes runtime tools (docs/runtime-and-terminal.md): apt, then each
// tool's setup, as the page, a button waiting on it, Downloads and its notification see it.

enum class RuntimeToolAction { Install, Remove }

/**
 * A tool's setup as it goes, in its own words: "Downloading Android SDK Command-line Tools", how
 * far, the file in hand, and whether stopping now leaves nothing half done.
 */
data class ToolSetupProgress(val step: String, val fraction: Float? = null, val item: String? = null, val cancellable: Boolean)

/** The one run for tools — apt, then any setup: what the page, Downloads, buttons and notification show. */
data class RuntimeToolWork(
    val action: RuntimeToolAction,
    val tools: List<RuntimeTool>,
    val progress: AptProgress = AptProgress(),
    /** The setup in hand, once apt is done; null while apt runs. */
    val setup: ToolSetupProgress? = null,
    /** apt's, or the setup's, last lines, for the Terminal Output Sheet. */
    val log: List<String> = emptyList(),
    /** Why it stopped, in apt's or the setup's words; null while it runs. */
    val failure: String? = null,
    /** The tool id currently being downloaded, unpacked, or configured in 1-by-1 order. */
    val activeToolId: String? = null,
    /** Tool ids in [tools] that have finished within this run. */
    val completedIds: Set<String> = emptySet(),
    /** Asked for with [tools], and here before this run began; or having their turn after it. */
    val before: Int = 0,
    val after: Int = 0,
    /** The licences the user accepted for it: Retry asks with the same, never with more. */
    val accepted: Set<String> = emptySet(),
) {
    private val all: Int get() = before + tools.size + after

    /** "4 of 5": where the active tool stands among all that were asked for; null for one alone. */
    val place: String? get() = "${before + activeIndex + 1} of $all".takeIf { all > 1 }

    private val verb: String get() = if (action == RuntimeToolAction.Install) "Installing" else "Removing"

    /** "Installing Git, SSH client" — full list summary. */
    val title: String get() = "$verb ${tools.joinToString { it.name }}"

    /** The active tool in this run, resolved from [activeToolId] or the first unfinished tool. */
    val activeTool: RuntimeTool?
        get() = tools.firstOrNull { it.id == activeToolId }
            ?: tools.firstOrNull { it.id !in completedIds }
            ?: tools.firstOrNull()

    /** 0-based position of [activeTool] in [tools]. */
    val activeIndex: Int
        get() = activeTool?.let { active -> tools.indexOfFirst { it.id == active.id }.coerceAtLeast(0) } ?: 0

    /**
     * Concise single-line 1-by-1 title for notifications and Downloads:
     * `"Installing SSH client"` for one tool, `"Installing Android SDK, 5 of 10"` for batches.
     */
    val headline: String
        get() = when {
            tools.isEmpty() -> verb
            else -> listOfNotNull("$verb ${activeTool?.name ?: tools.first().name}", place).joinToString(", ")
        }

    /**
     * Stopping apt while it reads the lists or downloads leaves nothing half done; once dpkg
     * unpacks, stopping leaves an interrupted package database, so there is no Cancel. A setup
     * says for itself.
     */
    val cancellable: Boolean
        get() = failure == null &&
            (setup?.cancellable ?: (progress.phase == AptPhase.Preparing || progress.phase == AptPhase.Downloading))

    /** The step in hand: apt's, or the setup's once apt is done. */
    val step: String get() = setup?.step ?: progress.step
    val item: String? get() = if (setup != null) setup.item else progress.item
    val fraction: Float? get() = if (setup != null) setup.fraction else progress.fraction
    /** "4 / 6" while dpkg works; a setup says its share by [fraction] alone. */
    val counts: String? get() = if (setup != null) null else progress.counts

    /** Combined progress across all that were asked for (`0f..1f`), or null while waiting for the first measure. */
    val overallFraction: Float?
        get() = when {
            all <= 1 -> fraction
            before == 0 && completedIds.isEmpty() && fraction == null -> null
            else -> ((before + completedIds.size + (fraction ?: 0f)) / all).coerceIn(0f, 1f)
        }

    fun includes(tool: RuntimeTool): Boolean = tools.any { it.id == tool.id }

    /** Finds the tool id in [tools] that owns apt package [pkg], if any. */
    fun toolForPackage(pkg: String?): String? {
        if (pkg.isNullOrBlank()) return null
        val clean = pkg.substringBefore(':').trim()
        return tools.firstOrNull { tool -> tool.packages.any { it == clean } }?.id
    }

    /** "Installing SSH client · Setting up 3 of 6": what a button waiting on it says. */
    val status: String get() = "$title · $step"
}
