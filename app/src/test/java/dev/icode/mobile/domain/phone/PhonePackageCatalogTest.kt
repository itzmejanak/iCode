package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for the general Android package catalog rules and visibility honesty (#84). */
class PhonePackageCatalogTest {
    private val sample = listOf(
        PackageEntry("com.example.notes.pro", "Notes", "2.4.0", 240L, enabled = true, launcherActivity = "com.example.notes.MainActivity", installerPackage = "com.android.vending"),
        PackageEntry("com.other.notes", "Notes", "1.0.2", 12L, enabled = true, launcherActivity = "com.other.notes.LaunchActivity", installerPackage = "com.google.android.packageinstaller"),
        PackageEntry("com.example.notes.helper", "Notes Helper", "0.9.0", 9L, enabled = false, launcherActivity = null, isSystem = false),
        PackageEntry("com.android.settings", "Settings", "14", 34L, enabled = true, launcherActivity = "com.android.settings.Settings", isSystem = true),
        PackageEntry("com.android.providers.downloads", "Download Manager", "14", 34L, enabled = true, launcherActivity = null, isSystem = true),
        PackageEntry("com.example.mycalc", "My Notes Calc", "1.0.0", 1L, enabled = true, launcherActivity = "com.example.mycalc.Main"),
    )

    @Test fun `duplicate labels expose every canonical package ID in formatted output`() {
        val result = PhonePackageQueryRules.filterAndRank(
            rawEntries = sample,
            query = PackageCatalogQuery(query = "notes"),
            source = PackageVisibilitySource.PackageManagerQueries,
            cacheVersion = 3L,
        )
        assertFalse(result.visibilityComplete)
        assertEquals(PackageVisibilitySource.PackageManagerQueries, result.source)
        assertEquals(listOf("com.example.notes.pro", "com.other.notes"), result.duplicateLabels["Notes"])
        // Exact label match ranks before prefix and substring matches.
        assertEquals(
            listOf("com.example.notes.pro", "com.other.notes", "com.example.notes.helper", "com.example.mycalc"),
            result.entries.map { it.packageName },
        )
        val text = result.format()
        assertTrue(text.contains("visibility_complete: false"))
        assertTrue(text.contains("no QUERY_ALL_PACKAGES"))
        assertTrue(text.contains("duplicates:"))
        assertTrue(text.contains("\"Notes\": com.example.notes.pro, com.other.notes"))
        assertTrue(text.contains("disabled"))
        assertTrue(text.contains("no-launcher"))
    }

    @Test fun `exact package lookup returns metadata even for system non-launcher packages`() {
        val result = PhonePackageQueryRules.filterAndRank(
            rawEntries = sample,
            query = PackageCatalogQuery(packageName = "com.android.providers.downloads", includeNonLauncher = false, includeSystem = false),
            source = PackageVisibilitySource.PackageManagerWithShizuku,
        )
        assertTrue(result.visibilityComplete)
        assertEquals(1, result.totalMatched)
        val entry = result.entries.single()
        assertEquals("com.android.providers.downloads", entry.packageName)
        assertEquals("14", entry.versionName)
        assertEquals(34L, entry.versionCode)
        assertTrue(entry.isSystem)
        assertFalse(entry.hasLauncher)
    }

    @Test fun `includeNonLauncher and includeSystem filters exclude non-matching entries and deduplicate`() {
        val duplicated = sample + PackageEntry("com.example.notes.pro", "Notes", "2.4.0", 240L, launcherActivity = null)
        val result = PhonePackageQueryRules.filterAndRank(
            rawEntries = duplicated,
            query = PackageCatalogQuery(includeNonLauncher = false, includeSystem = false),
            source = PackageVisibilitySource.PackageManagerQueries,
        )
        // Launchable system apps (Settings) stay visible by default; non-launcher apps and system services stay excluded.
        assertEquals(4, result.totalMatched)
        assertEquals(
            setOf("com.example.notes.pro", "com.other.notes", "com.example.mycalc", "com.android.settings"),
            result.entries.map { it.packageName }.toSet(),
        )
        assertEquals(1, result.entries.count { it.packageName == "com.example.notes.pro" })
    }

    @Test fun `duplicates remain visible even when limit truncates rows`() {
        val result = PhonePackageQueryRules.filterAndRank(
            rawEntries = sample,
            query = PackageCatalogQuery(query = "notes", limit = 1),
            source = PackageVisibilitySource.PackageManagerQueries,
        )
        assertEquals(1, result.entries.size)
        assertEquals(4, result.totalMatched)
        assertEquals(listOf("com.example.notes.pro", "com.other.notes"), result.duplicateLabels["Notes"])
    }

    @Test fun `parsePmListPackages handles clean lines, blank lines, and ignores noise`() {
        val parsed = PhonePackageQueryRules.parsePmListPackages(
            """
            package:com.android.settings
              package:com.example.notes.pro
            WARNING: something
            package:
            package:bad name with spaces
            """.trimIndent(),
        )
        assertEquals(setOf("com.android.settings", "com.example.notes.pro"), parsed)
    }

    @Test fun `launchable system apps like Chrome appear by default while non-launcher OEM packages stay hidden`() {
        val entries = listOf(
            PackageEntry("com.android.chrome", "Chrome", "159.0", 815411204L, launcherActivity = "com.google.android.apps.chrome.Main", isSystem = true),
            PackageEntry("com.transsion.chromecustomization", "Chrome Customization", "3.2", 32L, launcherActivity = null, isSystem = true),
            PackageEntry("com.example.mychrome", "My Chrome Helper", "1.0", 1L, launcherActivity = "com.example.mychrome.Main", isSystem = false),
        )
        val defaultQuery = PhonePackageQueryRules.filterAndRank(
            rawEntries = entries,
            query = PackageCatalogQuery(query = "Chrome", includeSystem = false),
            source = PackageVisibilitySource.PackageManagerQueries,
        )
        // Exact launchable system Chrome matches first; non-launcher OEM customization stays excluded.
        assertEquals(listOf("com.android.chrome", "com.example.mychrome"), defaultQuery.entries.map { it.packageName })

        val withSystem = PhonePackageQueryRules.filterAndRank(
            rawEntries = entries,
            query = PackageCatalogQuery(query = "Chrome", includeSystem = true),
            source = PackageVisibilitySource.PackageManagerQueries,
        )
        assertEquals(listOf("com.android.chrome", "com.transsion.chromecustomization", "com.example.mychrome"), withSystem.entries.map { it.packageName })
    }
}
