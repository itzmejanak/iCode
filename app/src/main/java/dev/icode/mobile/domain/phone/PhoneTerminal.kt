package dev.icode.mobile.domain.phone

/**
 * Pure terminal-emulator detection, tail-transcript formatting, and multiline text splitting
 * for phone control (docs/voice-and-phone-control.md).
 *
 * Terminal views (Termux, MT Manager, ConnectBot, JuiceSSH, etc.) are custom canvas `View`s that
 * do not advertise `isEditable` or `ACTION_SET_TEXT`, put their viewport transcript in
 * `contentDescription`, and treat `Ctrl+A` as beginning-of-line rather than select-all.
 */
object PhoneTerminal {
    /** Packages whose primary interactive canvas is a terminal emulator. */
    val TERMINAL_PACKAGES = setOf(
        "com.termux",
        "org.connectbot",
        "com.sonelli.juicessh",
        "jackpal.androidterm",
        "com.termoneplus",
        "com.offsec.nethunter",
    )

    const val MAX_TERMINAL_TAIL = 280
    private const val MIN_WIDTH_PX = 200
    private const val MIN_HEIGHT_PX = 100

    /** True when [node] represents a custom canvas terminal-emulator view rather than an EditText. */
    fun isTerminalNode(node: PhoneNode, app: String, windowTitle: String? = null): Boolean {
        if (!node.enabled || !node.visible) return false
        if (node.editable || node.supportsSetText) return false
        val cls = node.className
        if (cls.contains("EditText", ignoreCase = true) || cls.contains("WebView", ignoreCase = true)) return false
        if (node.children.isNotEmpty()) return false
        if (cls.contains("TerminalView", ignoreCase = true) ||
            cls.contains("EmulatorView", ignoreCase = true) ||
            cls.contains("TermView", ignoreCase = true)
        ) {
            return true
        }
        val id = node.viewId.orEmpty()
        if (id.contains("terminal_view", ignoreCase = true) ||
            id.contains("terminalview", ignoreCase = true) ||
            id.contains("emulator_view", ignoreCase = true)
        ) {
            return true
        }
        val largeCanvas = node.bounds.width >= MIN_WIDTH_PX && node.bounds.height >= MIN_HEIGHT_PX
        if (!largeCanvas || !node.focusable) return false
        if (app.lowercase() in TERMINAL_PACKAGES) return true
        val titleMentionsTerminal = windowTitle?.contains("terminal", ignoreCase = true) == true
        if (titleMentionsTerminal && cls.endsWith(".View")) return true
        return cls.endsWith(".View") && hasPromptTail(node.description)
    }

    /** True when the last non-blank line of [raw] ends like an interactive shell prompt (`$`, `#`, `%`, `❯`, `➜`, `>`). */
    fun hasPromptTail(raw: String?): Boolean {
        if (raw.isNullOrBlank() || '\n' !in raw) return false
        val last = raw.lineSequence().map(String::trimEnd).lastOrNull { it.isNotBlank() } ?: return false
        if (last.length > 160) return false
        return PROMPT_TAIL.containsMatchIn(last)
    }

    /** True when the active terminal line looks like a hidden-echo password or passphrase prompt. */
    fun looksLikeSecretPrompt(raw: String?): Boolean {
        val last = raw?.lineSequence()?.map(String::trim)?.lastOrNull { it.isNotBlank() } ?: return false
        return SECRET_PROMPT.containsMatchIn(last)
    }

    /**
     * Keeps the **end** of a terminal transcript (active prompt & latest output) rather than the top
     * banner, collapsing trailing blank rows so both the model and screen-change detection see live output.
     */
    fun tailPreview(raw: String?, maxChars: Int = MAX_TERMINAL_TAIL): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw.lineSequence()
            .map(String::trimEnd)
            .filter { it.isNotBlank() }
            .joinToString(" | ")
            .replace(MULTI_SPACE, " ")
            .trim()
        if (cleaned.length <= maxChars) return cleaned
        return "…" + cleaned.takeLast((maxChars - 1).coerceAtLeast(1)).trimStart()
    }

    /** Normalizes `\r\n` / `\r` to `\n` and splits into lines for line-by-line input delivery. */
    fun splitLines(text: String): List<String> = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    private val PROMPT_TAIL = Regex("""(?:^|[\s/:~@\]|])[$#%❯➜>]$""")
    private val SECRET_PROMPT = Regex("""\b(password|passphrase|pin|passcode)\b[^:\n?]*[:?]\s*$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE = Regex("""\s{2,}""")
}
