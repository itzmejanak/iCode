package dev.icode.mobile.data.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.icode.mobile.data.io.Sha256
import dev.icode.mobile.domain.WorkspaceLayout

/**
 * Per-workspace override keys and app-wide/per-workspace [WorkspaceLayout] storage inside `workspace_settings`.
 * Stored key names must not be renamed.
 */
internal object LayoutStore {
    val globalKey = stringPreferencesKey("workspace_layout")

    fun readGlobal(prefs: Preferences): WorkspaceLayout =
        WorkspaceLayout.decode(prefs[globalKey]) ?: WorkspaceLayout()

    fun readOverride(prefs: Preferences, location: String): WorkspaceLayout? =
        WorkspaceLayout.decode(prefs[overrideKey(location)])

    fun writeGlobal(prefs: MutablePreferences, layout: WorkspaceLayout) {
        prefs[globalKey] = layout.encode()
    }

    fun writeOverride(prefs: MutablePreferences, location: String, layout: WorkspaceLayout?) {
        val key = overrideKey(location)
        if (layout == null) prefs.remove(key) else prefs[key] = layout.encode()
    }

    fun moveWorkspaceOverrides(prefs: MutablePreferences, from: String, to: String) {
        prefs.move(indentSizeKey(from), indentSizeKey(to))
        prefs.move(indentTypeKey(from), indentTypeKey(to))
        prefs.move(autoFetchKey(from), autoFetchKey(to))
        prefs.move(overrideKey(from), overrideKey(to))
    }

    fun forgetWorkspaceOverrides(prefs: MutablePreferences, location: String) {
        prefs.remove(indentSizeKey(location))
        prefs.remove(indentTypeKey(location))
        prefs.remove(autoFetchKey(location))
        prefs.remove(overrideKey(location))
    }

    fun indentSizeKey(location: String) = intPreferencesKey("${workspaceKeyPrefix(location)}_indent_size")
    fun indentTypeKey(location: String) = stringPreferencesKey("${workspaceKeyPrefix(location)}_indent_type")
    fun autoFetchKey(location: String) = booleanPreferencesKey("${workspaceKeyPrefix(location)}_auto_fetch")
    fun overrideKey(location: String) = stringPreferencesKey("${workspaceKeyPrefix(location)}_layout")

    private fun workspaceKeyPrefix(location: String): String {
        require(location.isNotBlank())
        return "workspace_" + Sha256.hex(location)
    }

    private fun <T> MutablePreferences.move(from: Preferences.Key<T>, to: Preferences.Key<T>) {
        val value = this[from] ?: return
        this[to] = value
        remove(from)
    }
}
