package dev.icode.mobile.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.floatPreferencesKey
import dev.icode.mobile.domain.ZoomSettings
import dev.icode.mobile.domain.ZoomSurface

/** Persisted pinch-zoom keys in the workspace_settings store (#74). Keys are stored: do not rename. */
internal object ZoomStore {
    fun key(surface: ZoomSurface) = floatPreferencesKey(surface.key)

    fun read(prefs: Preferences): ZoomSettings = ZoomSettings(
        chat = readSurface(prefs, ZoomSurface.Chat),
        diff = readSurface(prefs, ZoomSurface.Diff),
        markdown = readSurface(prefs, ZoomSurface.Markdown),
        floatingChat = readSurface(prefs, ZoomSurface.FloatingChat),
    )

    private fun readSurface(prefs: Preferences, surface: ZoomSurface): Float =
        prefs[key(surface)]?.let { ZoomSettings.clamp(surface, it) } ?: 1f
}
