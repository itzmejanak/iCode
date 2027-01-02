package dev.icode.mobile.capture

import dev.icode.mobile.domain.AccentColorRules
import dev.icode.mobile.domain.AppEnvironment
import dev.icode.mobile.domain.AppTheme
import dev.icode.mobile.domain.AppearanceSettings
import dev.icode.mobile.domain.AutoSaveMode
import dev.icode.mobile.domain.EditorFontFamily
import dev.icode.mobile.domain.EditorKey
import dev.icode.mobile.domain.IndentType
import dev.icode.mobile.domain.PillPlace
import dev.icode.mobile.domain.TerminalCursorStyle
import dev.icode.mobile.domain.TerminalExtraKey
import dev.icode.mobile.domain.WorkspacePreferences
import dev.icode.mobile.domain.WorkspacePreferencesRepository
import dev.icode.mobile.domain.ZoomSurface
import dev.icode.mobile.domain.files.ExplorerView
import dev.icode.mobile.domain.files.FilesLook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Default settings in one [theme], and one workspace with its own overrides so Workspace Settings has some to show.
 * The look the owner chose for the pictures: dark and AMOLED are Graphite with the accent Lime, light has the release's
 * accent and not this debug build's own, and there are no border lines.
 */
class CapturePreferences(theme: AppTheme = AppTheme.Dark, look: String? = null) : WorkspacePreferencesRepository {
    internal val appearance = AppearanceSettings(
        theme = theme,
        uiTextScalePercent = if (look == "large") LARGE_TEXT else 100,
        borderLines = false,
        accentColor = if (theme == AppTheme.Light) AccentColorRules.themeAccent(theme, AppEnvironment.Stable) else AccentColorRules.presets.first { it.name == "Lime" }.argb,
        variants = mapOf(AppTheme.Dark to GRAPHITE, AppTheme.Amoled to GRAPHITE),
    )

    override fun values(workspaceLocation: String?): Flow<WorkspacePreferences> = flowOf(
        if (workspaceLocation == null) {
            WorkspacePreferences(appearance = appearance)
        } else {
            WorkspacePreferences(
                workspaceLocation = workspaceLocation,
                appearance = appearance,
                indentSizeOverride = 2,
                autoFetch = true,
            )
        },
    )

    // A capture shows fixed values; nothing is stored.
    override suspend fun setTheme(theme: AppTheme) = Unit
    override suspend fun setUiTextScalePercent(percent: Int) = Unit
    override suspend fun setCompactLayout(compact: Boolean) = Unit
    override suspend fun setBorderLines(shown: Boolean) = Unit
    override suspend fun setAccentColor(argb: Int?) = Unit
    override suspend fun setThemeVariant(theme: AppTheme, id: String?) = Unit
    override suspend fun setFollowSystem(theme: AppTheme, follow: Boolean) = Unit
    override suspend fun setNightTheme(theme: AppTheme) = Unit
    override suspend fun setHubPlace(place: PillPlace?) = Unit
    override suspend fun setEditorFontSize(sizeSp: Int) = Unit
    override suspend fun setEditorFontFamily(family: EditorFontFamily) = Unit
    override suspend fun setWordWrap(enabled: Boolean) = Unit
    override suspend fun setAutoSave(mode: AutoSaveMode) = Unit
    override suspend fun setLineNumbers(enabled: Boolean) = Unit
    override suspend fun setMinimap(enabled: Boolean) = Unit
    override suspend fun setBracketMatching(enabled: Boolean) = Unit
    override suspend fun setEditorKeys(keys: List<EditorKey>) = Unit
    override suspend fun setKeyboardSuggestions(enabled: Boolean) = Unit
    override suspend fun setChangeMarkers(enabled: Boolean) = Unit
    override suspend fun setAutoCloseBrackets(enabled: Boolean) = Unit
    override suspend fun setSemanticHighlighting(enabled: Boolean) = Unit
    override suspend fun setTerminalFontSize(sizeSp: Int) = Unit
    override suspend fun setTerminalFontFamily(family: EditorFontFamily) = Unit
    override suspend fun setTerminalScrollbackLimit(lines: Int) = Unit
    override suspend fun setTerminalExtraKeys(keys: List<TerminalExtraKey>) = Unit
    override suspend fun setTerminalCursorStyle(style: TerminalCursorStyle) = Unit
    override suspend fun setTerminalBellAlerts(enabled: Boolean) = Unit
    override suspend fun setTerminalFinishAlerts(enabled: Boolean) = Unit
    override suspend fun setShowHidden(shown: Boolean) = Unit
    override suspend fun setFilesLook(view: ExplorerView?, look: FilesLook) = Unit
    override suspend fun setContentZoom(surface: ZoomSurface, scale: Float) = Unit
    override suspend fun setGlobalIndentSize(size: Int) = Unit
    override suspend fun setIndentSizeOverride(workspaceLocation: String, size: Int?) = Unit
    override suspend fun setIndentTypeOverride(workspaceLocation: String, type: IndentType?) = Unit
    override suspend fun setGlobalLayout(layout: dev.icode.mobile.domain.WorkspaceLayout) = Unit
    override suspend fun setLayoutOverride(workspaceLocation: String, layout: dev.icode.mobile.domain.WorkspaceLayout?) = Unit
    override suspend fun setAutoFetch(workspaceLocation: String, enabled: Boolean) = Unit

    private companion object {
        const val LARGE_TEXT = 130
        private const val GRAPHITE = "graphite"
    }
}
