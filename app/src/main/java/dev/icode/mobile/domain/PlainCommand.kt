package dev.icode.mobile.domain

/**
 * [command] as the user would type it: an agent may hand it to a shell whole, as in `/bin/bash -lc 'make test'`,
 * and the shell says nothing about what it does.
 */
fun plainCommand(command: String): String {
    val shell = SHELL.find(command) ?: return command
    val script = command.substring(shell.range.last + 1).trim()
    return if (script.startsWith('\'') || script.startsWith('"')) quoted(script) ?: command else script.ifEmpty { command }
}

private val SHELL = Regex("""^\s*(?:/usr)?(?:/bin/)?(?:ba|z|da)?sh -l?c\s+""")

/** What a shell reads [text] as, when all of it is one word; else null. */
private fun quoted(text: String): String? {
    val word = StringBuilder()
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        when {
            c == '\'' -> {
                val close = text.indexOf('\'', i)
                if (close < 0) return null
                word.append(text, i, close)
                i = close + 1
            }
            c == '"' -> {
                while (text.getOrNull(i) != '"') {
                    if (text.getOrNull(i) == '\\' && text.getOrNull(i + 1)?.let { it in "\"\\$`" } == true) i++
                    word.append(text.getOrNull(i++) ?: return null)
                }
                i++
            }
            c == '\\' -> word.append(text.getOrNull(i++) ?: return null)
            c.isWhitespace() || c in ";&|()<>" -> return null
            else -> word.append(c)
        }
    }
    return word.toString()
}
