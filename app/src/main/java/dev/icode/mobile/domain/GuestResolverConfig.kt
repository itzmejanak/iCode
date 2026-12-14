package dev.icode.mobile.domain

/**
 * Pure formatting, sanitization, and ownership rules for the guest runtime's
 * `/etc/resolv.conf`.
 *
 * When iCode's local Android-backed DNS stub proxy is active, the guest always
 * queries [STUB_ADDRESS] (`127.0.0.53`) so network switches, Private DNS (DoT/DoH),
 * VPNs, and scoped IPv6 link-local servers work transparently without restarting
 * running guest processes. If the proxy is unavailable, iCode falls back to
 * sanitized live nameservers reported by Android, and only uses public DNS when
 * Android reports none.
 */
object GuestResolverConfig {
    /** Loopback address advertised in `/etc/resolv.conf` when the in-app DNS stub proxy runs. */
    const val STUB_ADDRESS = "127.0.0.53"

    /** First-line prefix marking a file owned by iCode (`RuntimeLayout.MANAGED`). */
    const val MANAGED_PREFIX = "# Managed by iCode:"

    /** glibc's `MAXNS` limit; entries beyond the third are ignored by the stub resolver. */
    const val MAX_NAMESERVERS = 3

    /** glibc's historical `MAXDNSRCH` limit for search-list entries. */
    const val MAX_SEARCH_DOMAINS = 6

    private const val MAX_SEARCH_LINE_CHARS = 256
    private const val MAX_DOMAIN_CHARS = 253

    private val FALLBACK_NAMESERVERS = listOf("1.1.1.1", "8.8.8.8")
    private val LEGACY_UNHEADERED_DEFAULT = listOf("nameserver 8.8.8.8", "nameserver 8.8.4.4")
    private val SEARCH_SPLITTER = Regex("[\\s,]+")

    /**
     * Whether iCode owns `/etc/resolv.conf` and may update it.
     *
     * Missing or blank files, legacy pre-header defaults (`nameserver 8.8.8.8` /
     * `nameserver 8.8.4.4`), v0.4.0 managed files (`# Managed by iCode: Android gives...`),
     * and files written by this class all return `true`. If a user removes the
     * [MANAGED_PREFIX] line and sets custom DNS entries, iCode leaves the file alone.
     */
    fun isManaged(existingContent: String?): Boolean {
        if (existingContent.isNullOrBlank()) return true
        val cleaned = existingContent.removePrefix("\uFEFF")
        val lines = cleaned.lineSequence().toList()
        if (lines.firstOrNull()?.startsWith(MANAGED_PREFIX) == true) return true
        val nonBlank = lines.map { it.trim() }.filter { it.isNotEmpty() }
        return nonBlank == LEGACY_UNHEADERED_DEFAULT
    }

    /**
     * Renders `/etc/resolv.conf` for the current runtime state.
     *
     * @param proxyActive true when the in-app DNS stub proxy is listening and PRoot
     *   is configured to redirect [STUB_ADDRESS]:53 to it.
     * @param hostDnsServers raw host address strings from Android's `LinkProperties.dnsServers`
     *   (may include scoped link-local IPv6 such as `fe80::1%wlan0`).
     * @param rawSearchDomains raw `LinkProperties.domains` string (space/comma-separated), if any.
     */
    fun render(
        proxyActive: Boolean,
        hostDnsServers: List<String>,
        rawSearchDomains: String? = null,
    ): String {
        val header = "$MANAGED_PREFIX tracks Android's active DNS. Delete this line to manage resolv.conf yourself."
        val nameservers = if (proxyActive) {
            listOf(STUB_ADDRESS)
        } else {
            sanitizeFallbackServers(hostDnsServers).ifEmpty { FALLBACK_NAMESERVERS }
        }
        val search = sanitizeSearchDomains(rawSearchDomains)

        return buildString {
            appendLine(header)
            if (search.isNotEmpty()) {
                append("search ")
                appendLine(search.joinToString(" "))
            }
            nameservers.forEach { server ->
                append("nameserver ")
                appendLine(server)
            }
        }
    }

    /**
     * Filters Android's `LinkProperties.dnsServers` to addresses glibc 2.39's
     * `/etc/resolv.conf` parser can reliably reach directly:
     * - drops scoped addresses containing `%` (e.g. `fe80::1%wlan0`),
     * - drops link-local IPv6 (`fe80::/10`), loopback, unspecified, and multicast addresses,
     * - deduplicates and caps at [MAX_NAMESERVERS], keeping at least one IPv4 address
     *   when Android reports both IPv6 and IPv4 servers.
     */
    fun sanitizeFallbackServers(rawServers: List<String>): List<String> {
        val cleaned = ArrayList<String>(rawServers.size)
        val seen = HashSet<String>()

        for (raw in rawServers) {
            val trimmed = raw.trim()
            val normalized = normalizeDirectNameserver(trimmed) ?: continue
            val key = normalized.lowercase()
            if (seen.add(key)) {
                cleaned.add(normalized)
            }
        }

        if (cleaned.size <= MAX_NAMESERVERS) return cleaned

        val top = cleaned.take(MAX_NAMESERVERS).toMutableList()
        val hasIpv4InTop = top.any { !it.contains(':') }
        if (!hasIpv4InTop) {
            val firstIpv4 = cleaned.drop(MAX_NAMESERVERS).firstOrNull { !it.contains(':') }
            if (firstIpv4 != null) {
                top[MAX_NAMESERVERS - 1] = firstIpv4
            }
        }
        return top
    }

    /** Sanitizes Android's `LinkProperties.domains` into glibc-safe `search` entries. */
    fun sanitizeSearchDomains(rawDomains: String?): List<String> {
        if (rawDomains.isNullOrBlank()) return emptyList()
        val result = ArrayList<String>(MAX_SEARCH_DOMAINS)
        val seen = HashSet<String>()
        var totalChars = 0

        for (token in rawDomains.trim().split(SEARCH_SPLITTER)) {
            if (result.size >= MAX_SEARCH_DOMAINS) break
            val domain = token.trim().trimEnd('.')
            if (!isValidDomainName(domain)) continue
            val key = domain.lowercase()
            if (!seen.add(key)) continue
            val nextLen = totalChars + (if (result.isEmpty()) 0 else 1) + domain.length
            if (nextLen > MAX_SEARCH_LINE_CHARS) break
            result.add(domain)
            totalChars = nextLen
        }
        return result
    }

    private fun normalizeDirectNameserver(candidate: String): String? {
        if (candidate.isEmpty() || candidate.contains('%')) return null
        if (candidate.any { it.isWhitespace() }) return null

        val ipv4 = parseIpv4(candidate)
        if (ipv4 != null) {
            if (isUnusableIpv4(ipv4)) return null
            return "${ipv4[0]}.${ipv4[1]}.${ipv4[2]}.${ipv4[3]}"
        }

        val ipv6 = parseIpv6(candidate) ?: return null
        if (isUnusableIpv6(ipv6)) return null
        // Unwrap IPv4-mapped IPv6 (::ffff:a.b.c.d) to plain IPv4 for broad compatibility.
        if (isIpv4MappedIpv6(ipv6)) {
            val mapped = intArrayOf(
                (ipv6[6] ushr 8) and 0xFF,
                ipv6[6] and 0xFF,
                (ipv6[7] ushr 8) and 0xFF,
                ipv6[7] and 0xFF,
            )
            if (isUnusableIpv4(mapped)) return null
            return "${mapped[0]}.${mapped[1]}.${mapped[2]}.${mapped[3]}"
        }
        return candidate.lowercase()
    }

    private fun parseIpv4(text: String): IntArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    private fun isUnusableIpv4(octets: IntArray): Boolean {
        val first = octets[0]
        // 0.0.0.0/8 (unspecified), 127.0.0.0/8 (loopback), 224.0.0.0/4+ (multicast/reserved)
        return first == 0 || first == 127 || first >= 224
    }

    /** Parses a literal IPv6 address (with optional :: compression and embedded IPv4 tail) into 8 16-bit groups. */
    private fun parseIpv6(text: String): IntArray? {
        if (!text.contains(':') || text.length < 2 || text.length > 45) return null
        val doubleColonIndex = text.indexOf("::")
        if (doubleColonIndex != -1 && text.indexOf("::", doubleColonIndex + 2) != -1) return null

        val headGroups = ArrayList<Int>(8)
        val tailGroups = ArrayList<Int>(8)

        fun parseSegment(segment: String, target: MutableList<Int>): Boolean {
            if (segment.isEmpty()) return true
            val parts = segment.split(':')
            for ((index, part) in parts.withIndex()) {
                if (part.isEmpty()) return false
                if (part.contains('.')) {
                    if (index != parts.lastIndex) return false
                    val v4 = parseIpv4(part) ?: return false
                    target.add((v4[0] shl 8) or v4[1])
                    target.add((v4[2] shl 8) or v4[3])
                } else {
                    if (part.length > 4) return false
                    val value = part.toIntOrNull(16) ?: return false
                    if (value !in 0..0xFFFF) return false
                    target.add(value)
                }
            }
            return true
        }

        if (doubleColonIndex == -1) {
            if (!parseSegment(text, headGroups) || headGroups.size != 8) return null
            return IntArray(8) { headGroups[it] }
        }

        val left = text.substring(0, doubleColonIndex)
        val right = text.substring(doubleColonIndex + 2)
        if (!parseSegment(left, headGroups) || !parseSegment(right, tailGroups)) return null
        val zeroCount = 8 - headGroups.size - tailGroups.size
        if (zeroCount < 1) return null

        val groups = IntArray(8)
        for (i in headGroups.indices) groups[i] = headGroups[i]
        val tailStart = headGroups.size + zeroCount
        for (i in tailGroups.indices) groups[tailStart + i] = tailGroups[i]
        return groups
    }

    private fun isUnusableIpv6(groups: IntArray): Boolean {
        val allZero = groups.all { it == 0 }
        if (allZero) return true // :: unspecified
        val isLoopback = (0..6).all { groups[it] == 0 } && groups[7] == 1
        if (isLoopback) return true // ::1
        val first = groups[0]
        if ((first and 0xFFC0) == 0xFE80) return true // fe80::/10 link-local
        if ((first and 0xFF00) == 0xFF00) return true // ff00::/8 multicast
        return false
    }

    private fun isIpv4MappedIpv6(groups: IntArray): Boolean =
        groups[0] == 0 && groups[1] == 0 && groups[2] == 0 &&
            groups[3] == 0 && groups[4] == 0 && groups[5] == 0xFFFF

    private fun isValidDomainName(domain: String): Boolean {
        if (domain.isEmpty() || domain.length > MAX_DOMAIN_CHARS) return false
        val labels = domain.split('.')
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.first() == '-' || label.last() == '-') return false
            for (ch in label) {
                val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_'
                if (!ok) return false
            }
        }
        return true
    }
}
