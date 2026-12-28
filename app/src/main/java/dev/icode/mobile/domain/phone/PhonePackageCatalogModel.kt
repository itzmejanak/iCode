package dev.icode.mobile.domain.phone

/** Canonical metadata record for an installed Android package (#84). */
data class PackageEntry(
    val packageName: String,
    val label: String,
    val versionName: String? = null,
    val versionCode: Long = 0L,
    val enabled: Boolean = true,
    val launcherActivity: String? = null,
    val installerPackage: String? = null,
    val isSystem: Boolean = false,
) {
    val hasLauncher: Boolean get() = !launcherActivity.isNullOrBlank()

    fun toCandidate(): PhoneCandidate = PhoneCandidate(
        packageName = packageName,
        label = label,
        activity = launcherActivity,
        versionName = versionName,
    )
}

/** Honest enumeration source and Android package-visibility completeness (#84). */
enum class PackageVisibilitySource(val id: String, val complete: Boolean, val note: String) {
    PackageManagerQueries(
        id = "package_manager_queries",
        complete = false,
        note = "Filtered by Android 11+ <queries> visibility (no QUERY_ALL_PACKAGES); non-launcher packages may be hidden.",
    ),
    PackageManagerWithShizuku(
        id = "package_manager_shizuku",
        complete = true,
        note = "Augmented with Shizuku pm list packages.",
    ),
}

/** Structured query input shared by [dev.icode.mobile.data.phone.PhonePackageCatalog] and `phone_packages`. */
data class PackageCatalogQuery(
    val query: String? = null,
    val packageName: String? = null,
    val includeNonLauncher: Boolean = true,
    val includeSystem: Boolean = false,
    val useShizuku: Boolean = false,
    val forceRefresh: Boolean = false,
    val limit: Int = DEFAULT_LIMIT,
) {
    companion object {
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 200
    }
}

/** Result returned by `PhonePackageCatalog.query`, carrying honest visibility metadata and duplicates. */
data class PackageCatalogResult(
    val entries: List<PackageEntry>,
    val totalMatched: Int,
    val visibilityComplete: Boolean,
    val source: PackageVisibilitySource,
    val duplicateLabels: Map<String, List<String>> = emptyMap(),
    val cacheVersion: Long = 0L,
) {
    fun format(): String = buildString {
        appendLine("source: ${source.id}")
        appendLine("visibility_complete: $visibilityComplete")
        appendLine("note: ${source.note}")
        appendLine("matched: $totalMatched (showing ${entries.size})")
        if (duplicateLabels.isNotEmpty()) {
            appendLine("duplicates:")
            duplicateLabels.toSortedMap().forEach { (label, pkgs) ->
                appendLine("- \"$label\": ${pkgs.joinToString(", ")}")
            }
        }
        if (entries.isEmpty()) {
            append("No matching packages.")
        } else {
            entries.forEach { pkg ->
                append("- ").append(pkg.label).append(" (").append(pkg.packageName).append(')')
                if (!pkg.versionName.isNullOrBlank()) {
                    append(" v").append(pkg.versionName).append(" (").append(pkg.versionCode).append(')')
                } else if (pkg.versionCode > 0L) {
                    append(" code=").append(pkg.versionCode)
                }
                append(" · ").append(if (pkg.enabled) "enabled" else "disabled")
                if (pkg.isSystem) append(" · system")
                if (pkg.hasLauncher) append(" · launcher=").append(pkg.launcherActivity) else append(" · no-launcher")
                if (!pkg.installerPackage.isNullOrBlank()) append(" · installer=").append(pkg.installerPackage)
                appendLine()
            }
        }
    }.trimEnd()
}

/** Pure JVM filtering, ranking, duplicate disambiguation, and Shizuku `pm` output parsing (#84). */
object PhonePackageQueryRules {
    fun filterAndRank(
        rawEntries: List<PackageEntry>,
        query: PackageCatalogQuery,
        source: PackageVisibilitySource,
        cacheVersion: Long = 0L,
    ): PackageCatalogResult {
        val deduped = LinkedHashMap<String, PackageEntry>()
        rawEntries.forEach { entry ->
            val pkg = entry.packageName.trim()
            if (pkg.isEmpty()) return@forEach
            val normalized = entry.copy(
                packageName = pkg,
                label = entry.label.trim().ifEmpty { pkg },
            )
            val prev = deduped[pkg]
            if (prev == null || preferCandidate(normalized, prev)) {
                deduped[pkg] = normalized
            }
        }

        val exactPkg = query.packageName?.trim()?.takeIf { it.isNotEmpty() }
        val search = query.query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        val matched = if (exactPkg != null) {
            listOfNotNull(deduped[exactPkg])
        } else {
            deduped.values
                .asSequence()
                .filter { query.includeNonLauncher || it.hasLauncher }
                // Keep launchable preinstalled apps (Chrome, Settings, YouTube, etc.) visible by default;
                // hide non-launcher background OS services unless includeSystem=true.
                .filter { query.includeSystem || !it.isSystem || it.hasLauncher }
                .mapNotNull { entry ->
                    val rank = matchRank(entry, search) ?: return@mapNotNull null
                    rank to entry
                }
                .sortedWith(
                    compareBy<Pair<Int, PackageEntry>> { it.first }
                        .thenByDescending { it.second.hasLauncher }
                        .thenBy { it.second.isSystem }
                        .thenBy { it.second.label.lowercase() }
                        .thenBy { it.second.packageName },
                )
                .map { it.second }
                .toList()
        }

        val duplicates = matched
            .groupBy { it.label.trim() }
            .filterValues { list -> list.size > 1 }
            .mapValues { (_, list) -> list.map { it.packageName }.sorted() }

        val capped = matched.take(query.limit.coerceIn(1, PackageCatalogQuery.MAX_LIMIT))
        return PackageCatalogResult(
            entries = capped,
            totalMatched = matched.size,
            visibilityComplete = source.complete,
            source = source,
            duplicateLabels = duplicates,
            cacheVersion = cacheVersion,
        )
    }

    /** Parses `pm list packages` output lines (`package:com.example.app`). */
    fun parsePmListPackages(output: String): Set<String> = buildSet {
        output.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith(PM_PREFIX)) {
                val pkg = trimmed.removePrefix(PM_PREFIX).trim()
                if (pkg.isNotEmpty() && !pkg.contains(' ')) add(pkg)
            }
        }
    }

    private fun matchRank(entry: PackageEntry, searchLower: String?): Int? {
        if (searchLower == null) return 0
        val label = entry.label.lowercase()
        val pkg = entry.packageName.lowercase()
        return when {
            label == searchLower || pkg == searchLower -> 0
            label.startsWith(searchLower) || pkg.startsWith(searchLower) -> 1
            label.contains(searchLower) -> 2
            pkg.contains(searchLower) -> 3
            else -> null
        }
    }

    private fun preferCandidate(candidate: PackageEntry, existing: PackageEntry): Boolean = when {
        candidate.hasLauncher && !existing.hasLauncher -> true
        !candidate.hasLauncher && existing.hasLauncher -> false
        candidate.versionCode > existing.versionCode -> true
        candidate.versionName != null && existing.versionName == null -> true
        else -> false
    }

    private const val PM_PREFIX = "package:"
}
