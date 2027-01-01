package dev.icode.mobile.domain

/** A new remote's name and address, checked the same way by the form and the backend. */
object GitRemoteRules {
    private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    private val HOST = Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?$")
    /** `scheme://account@` — on a web address, where Git would keep a token in plain text. */
    private val WEB_ACCOUNT = Regex("^https?://[^/@]*@", RegexOption.IGNORE_CASE)

    fun nameError(name: String): String? = when {
        name.isBlank() -> "Enter a name for the remote"
        !NAME.matches(name) || ".." in name || name.endsWith(".lock") ->
            "Use letters, digits, dots, dashes and underscores"
        else -> null
    }

    /** A branch name Git accepts (`git check-ref-format --branch`), in the forms people type. */
    fun branchError(branch: String): String? = when {
        branch.isBlank() -> "Enter a branch name"
        branch.startsWith("-") || branch.startsWith("/") || branch.endsWith("/") || branch.endsWith(".") ||
            branch.endsWith(".lock") || ".." in branch || "//" in branch || "@{" in branch ||
            branch.any { it.isWhitespace() || it.isISOControl() || it in "~^:?*[\\" } ->
            "That is not a branch name Git accepts"
        else -> null
    }

    /** A server name, with a port if it has one: `git.example.com` or `git.example.com:8443`. */
    fun hostError(host: String): String? = when {
        host.isBlank() -> "Enter the host, for example github.com"
        !HOST.matches(host) -> "Enter only the host, for example github.com"
        else -> null
    }

    fun urlError(url: String): String? = when {
        url.isBlank() -> "Enter the repository address"
        url.any { it.isWhitespace() || it.isISOControl() } -> "An address has no spaces"
        // Git would read it as an option, such as --upload-pack, which runs a command.
        url.startsWith("-") -> "An address cannot start with a dash"
        WEB_ACCOUNT.containsMatchIn(url) ->
            "Leave the account out of the address; save a token in Git credentials instead"
        else -> null
    }

    /** A repository address parsed once for Clone and inline account recovery: host, folder name, and normalized URL. */
    data class ParsedGitUrl(val host: String, val name: String, val normalizedUrl: String)

    /**
     * Reads HTTPS, SSH (`ssh://...`), SCP (`git@host:owner/repo`), or bare `host/owner/repo`
     * addresses; returns null when the host or repository path is incomplete or invalid.
     */
    fun parseAddress(input: String): ParsedGitUrl? {
        val raw = input.trim().trimEnd('/')
        if (raw.isEmpty() || urlError(raw) != null) return null
        val match = ADDRESS.matchEntire(raw) ?: return null
        val scheme = match.groupValues[1]
        val host = match.groupValues[2]
        val path = match.groupValues[3].removeSuffix(".git").trimEnd('/')
        if (path.isEmpty() || (scheme.isEmpty() && '/' !in path)) return null
        val name = path.substringAfterLast('/')
        if (name.isEmpty()) return null
        val normalized = if (scheme.isEmpty()) "https://$raw" else raw
        return ParsedGitUrl(host, name, normalized)
    }

    /** Extracts Git's proposed folder name from any repository URL (including single-segment SCP paths). */
    fun directoryName(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return parseAddress(trimmed)?.name
            ?: trimmed.substringAfterLast('/').substringAfterLast(':').removeSuffix(".git")
    }

    private val ADDRESS = Regex("^(https?://|ssh://(?:[^/@]+@)?|git@)?([A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+(?::\\d{1,5})?)[:/](.+)$")
}
