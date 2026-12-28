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
    const val MAX_TERMINAL_OUTPUT = 1_600
    const val MAX_TERMINAL_LINES = 32
    private const val MIN_WIDTH_PX = 200
    private const val MIN_HEIGHT_PX = 100
    private const val CUE_MAX_DEPTH = 14

    /** Raw transcript exposed by a terminal node in either `contentDescription` or `text`. */
    fun rawText(node: PhoneNode): String? =
        node.description?.takeIf { it.isNotBlank() } ?: node.text?.takeIf { it.isNotBlank() }

    /**
     * True when the window title or a visible header/tab label names a terminal surface, allowing
     * detection of custom canvas terminals running full-screen TUIs or long commands with no `$` prompt.
     */
    fun windowHasTerminalCue(root: PhoneNode, windowTitle: String?): Boolean {
        if (windowTitle?.contains("terminal", ignoreCase = true) == true) return true
        return containsTerminalHeader(root, 0)
    }

    /** True when [node] represents a custom canvas terminal-emulator view rather than an EditText. */
    fun isTerminalNode(
        node: PhoneNode,
        app: String,
        windowTitle: String? = null,
        screenHasTerminalCue: Boolean = false,
        imeNullInputType: Boolean = false,
    ): Boolean {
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
        val isCanvasView = cls.endsWith(".View") || cls.endsWith(".SurfaceView") || cls.endsWith(".TextureView")
        val titleMentionsTerminal = windowTitle?.contains("terminal", ignoreCase = true) == true
        if (titleMentionsTerminal && isCanvasView) return true
        if (screenHasTerminalCue && isCanvasView && !node.clickable && !node.supportsClick) return true
        if (imeNullInputType && isCanvasView && !node.clickable && !node.supportsClick) return true
        return isCanvasView && hasPromptTail(rawText(node))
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

    /**
     * Preserves line breaks for the most recent visible terminal lines (up to [maxLines] and [maxChars])
     * so full-screen TUIs, installers, and build logs stay readable in `phone_screen`.
     */
    fun viewportTranscript(
        raw: String?,
        maxChars: Int = MAX_TERMINAL_OUTPUT,
        maxLines: Int = MAX_TERMINAL_LINES,
    ): String {
        if (raw.isNullOrBlank()) return ""
        val nonBlank = raw.replace("\r\n", "\n").replace('\r', '\n')
            .lineSequence()
            .map(String::trimEnd)
            .filter { it.isNotBlank() }
            .toList()
        if (nonBlank.isEmpty()) return ""
        val kept = ArrayDeque<String>()
        var chars = 0
        var truncated = false
        for (index in nonBlank.indices.reversed()) {
            if (kept.size >= maxLines) {
                truncated = true
                break
            }
            val line = nonBlank[index]
            val added = line.length + if (kept.isEmpty()) 0 else 1
            if (chars + added > maxChars) {
                if (kept.isEmpty()) kept.addFirst("…" + line.takeLast((maxChars - 1).coerceAtLeast(1)))
                truncated = true
                break
            }
            kept.addFirst(line)
            chars += added
        }
        val body = kept.joinToString("\n")
        return if (truncated && !body.startsWith("…")) "…\n$body" else body
    }

    private fun containsTerminalHeader(node: PhoneNode, depth: Int): Boolean {
        if (depth > CUE_MAX_DEPTH || !node.visible) return false
        val name = node.className.substringAfterLast('.')
        if (!node.editable && (name.contains("TextView") || name == "Text")) {
            val txt = node.text?.trim().orEmpty()
            if (txt.equals("Terminal", ignoreCase = true) || txt.equals("Terminal Simulator", ignoreCase = true)) {
                return true
            }
        }
        return node.children.any { containsTerminalHeader(it, depth + 1) }
    }

    /** Normalizes `\r\n` / `\r` to `\n` and splits into lines for line-by-line input delivery. */
    fun splitLines(text: String): List<String> = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    private val PROMPT_TAIL = Regex("""(?:^|[\s/:~@\]|])[$#%❯➜>]$""")
    private val SECRET_PROMPT = Regex("""\b(password|passphrase|pin|passcode)\b[^:\n?]*[:?]\s*$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE = Regex("""\s{2,}""")
}
