package dev.icode.mobile.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.icode.mobile.BuildConfig
import dev.icode.mobile.domain.AccentColorRules
import dev.icode.mobile.domain.AppEnvironment
import dev.icode.mobile.domain.AppTheme

/** This build's environment (docs/build-and-release.md): its accent is each theme's own. */
val BuildEnvironment: AppEnvironment = AppEnvironment.valueOf(BuildConfig.ENVIRONMENT)

/** Which theme a palette is, however its accent was changed. */
enum class PaletteKind { Dark, Light, Amoled }

/** One complete semantic palette: a theme as iCode draws it, or one of its variants (ThemeVariants). */
@Immutable
data class IcodePalette(
    val kind: PaletteKind,
    val background: Color,
    val backgroundDeep: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceTrack: Color,
    val outline: Color,
    val accent: Color,
    val amber: Color,
    val green: Color,
    val blue: Color,
    val error: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val onAccent: Color,
    val diffAddedSurface: Color,
    val diffRemovedSurface: Color,
    val conflictCurrentSurface: Color,
    val conflictIncomingSurface: Color,
    /**
     * The sixteen ANSI colors terminal programs choose from: normal 0–7, then bright 8–15.
     * Background, text and cursor come from the palette itself. On Light, "white" is a grey, as
     * light terminal themes do, so white text stays readable on the light background.
     */
    val terminalAnsi: List<Color>,
    /** A variant's own code colours (docs/design-and-navigation.md); null: iCode's one hue per role. */
    val syntax: SyntaxSeeds? = null,
) {
    /**
     * [accent] as text, an icon or a line (docs/design-and-navigation.md): as it is where it reads 4.5 : 1 on a page, a
     * card and its own tint on one; else moved in lightness until it does. A filled area keeps the accent itself.
     */
    val accentInk: Color by lazy {
        val tinted = accent.copy(alpha = ACCENT_TINT).compositeOver(surface)
        Oklch.readable(accent.toArgb() and 0xFFFFFF, listOf(background, surface, tinted), INK_CONTRAST, darker = kind == PaletteKind.Light)
    }

    /** Behind a sheet: the screen it opened over stays in sight, dimmed. */
    val sheetScrim: Color get() = backgroundDeep.copy(alpha = 0.5f)

    /**
     * The editor's current line: halfway between the editor and the surfaces
     * around it, so a highlighted first line never reads as part of the tab bar
     * (which is [surface]).
     */
    val editorLineHighlight: Color get() = lerp(backgroundDeep, surface, 0.5f)

    companion object {
        val Dark = IcodePalette(
            kind = PaletteKind.Dark,
            background = Color(0xFF0A0D0B), backgroundDeep = Color(0xFF060807),
            surface = Color(0xFF131812), surfaceElevated = Color(0xFF1C231B),
            surfaceTrack = Color(0xFF232B22), outline = Color(0xFF2A332A),
            accent = Color(AccentColorRules.themeAccent(AppTheme.Dark, BuildEnvironment)), amber = Color(0xFFFFC24B),
            green = Color(0xFF43D9A3), blue = Color(0xFF6AA9FF), error = Color(0xFFFF5449),
            textPrimary = Color(0xFFE9EFE7), textSecondary = Color(0xFF9AA69A),
            textMuted = Color(0xFF5F6C60), onAccent = Color.Black,
            diffAddedSurface = Color(0xFF182E22), diffRemovedSurface = Color(0xFF3F1E1B),
            conflictCurrentSurface = Color(0xFF3F1E1B), conflictIncomingSurface = Color(0xFF172738),
            terminalAnsi = DarkTerminalAnsi,
        )

        /** Proposed light palette; user review remains pending. */
        val Light = IcodePalette(
            kind = PaletteKind.Light,
            background = Color(0xFFF5F7F3), backgroundDeep = Color(0xFFECEFE9),
            surface = Color.White, surfaceElevated = Color(0xFFE7EBE5),
            surfaceTrack = Color(0xFFDCE3DA), outline = Color(0xFF758575),
            accent = Color(AccentColorRules.themeAccent(AppTheme.Light, BuildEnvironment)), amber = Color(0xFF7A5100),
            green = Color(0xFF106B4B), blue = Color(0xFF235B9B), error = Color(0xFFB42318),
            textPrimary = Color(0xFF172018), textSecondary = Color(0xFF425247),
            textMuted = Color(0xFF647467), onAccent = Color.White,
            diffAddedSurface = Color(0xFFE7F4EB), diffRemovedSurface = Color(0xFFFBEAE7),
            conflictCurrentSurface = Color(0xFFFBEAE7), conflictIncomingSurface = Color(0xFFE7F0FB),
            terminalAnsi = LightTerminalAnsi,
        )

        /** Proposed OLED-black palette; user review remains pending. */
        val Amoled = IcodePalette(
            kind = PaletteKind.Amoled,
            background = Color.Black, backgroundDeep = Color.Black,
            surface = Color(0xFF0B0B0B), surfaceElevated = Color(0xFF151915),
            surfaceTrack = Color(0xFF1E241D), outline = Color(0xFF647264),
            accent = Color(AccentColorRules.themeAccent(AppTheme.Amoled, BuildEnvironment)), amber = Color(0xFFFFC24B),
            green = Color(0xFF43D9A3), blue = Color(0xFF6AA9FF), error = Color(0xFFFF5449),
            textPrimary = Color(0xFFF2F6F0), textSecondary = Color(0xFFAAB5A8),
            textMuted = Color(0xFF8B9B8B), onAccent = Color.Black,
            diffAddedSurface = Color(0xFF102318), diffRemovedSurface = Color(0xFF2B1110),
            conflictCurrentSurface = Color(0xFF2B1110), conflictIncomingSurface = Color(0xFF101D2E),
            terminalAnsi = DarkTerminalAnsi,
        )

        /**
         * [theme]'s palette as the app draws it: in its [variant] ([ThemeVariants.find]; null is
         * iCode's own), with its card outlines, or apart by tone without ([borderless]).
         */
        fun of(theme: AppTheme, variant: String?, borderLines: Boolean): IcodePalette {
            val palette = ThemeVariants.find(theme, variant).palette
            return if (borderLines) palette else palette.borderless()
        }
    }
}

/**
 * This palette with the user's accent instead of its own; text and icons on
 * the accent take black or white, whichever reads better. Null keeps it as is.
 */
fun IcodePalette.withAccent(argb: Int?): IcodePalette = if (argb == null) this else copy(
    accent = Color(AccentColorRules.opaque(argb)),
    onAccent = Color(AccentColorRules.onColor(argb)),
)

internal val LocalIcodePalette = staticCompositionLocalOf { IcodePalette.Dark }

/** Semantic color access for Compose kit and screens; raw literals remain in this file only. */
object IcodeColors {
    val Background: Color @Composable get() = LocalIcodePalette.current.background
    val BackgroundDeep: Color @Composable get() = LocalIcodePalette.current.backgroundDeep
    val Surface: Color @Composable get() = LocalIcodePalette.current.surface
    val SurfaceElevated: Color @Composable get() = LocalIcodePalette.current.surfaceElevated
    val SurfaceTrack: Color @Composable get() = LocalIcodePalette.current.surfaceTrack
    val Outline: Color @Composable get() = LocalIcodePalette.current.outline
    /** The accent as text, an icon or a line: always readable ([IcodePalette.accentInk]). */
    val Accent: Color @Composable get() = LocalIcodePalette.current.accentInk
    /** The accent exactly as chosen, for a filled area or a tint; [OnAccent] reads on it. */
    val AccentFill: Color @Composable get() = LocalIcodePalette.current.accent
    val Amber: Color @Composable get() = LocalIcodePalette.current.amber
    val Green: Color @Composable get() = LocalIcodePalette.current.green
    val Blue: Color @Composable get() = LocalIcodePalette.current.blue
    val Error: Color @Composable get() = LocalIcodePalette.current.error
    val TextPrimary: Color @Composable get() = LocalIcodePalette.current.textPrimary
    val TextSecondary: Color @Composable get() = LocalIcodePalette.current.textSecondary
    val TextMuted: Color @Composable get() = LocalIcodePalette.current.textMuted
    val OnAccent: Color @Composable get() = LocalIcodePalette.current.onAccent
    val DiffAddedSurface: Color @Composable get() = LocalIcodePalette.current.diffAddedSurface
    val DiffRemovedSurface: Color @Composable get() = LocalIcodePalette.current.diffRemovedSurface
    val ConflictCurrentSurface: Color @Composable get() = LocalIcodePalette.current.conflictCurrentSurface
    val ConflictIncomingSurface: Color @Composable get() = LocalIcodePalette.current.conflictIncomingSurface
    val SheetScrim: Color @Composable get() = LocalIcodePalette.current.sheetScrim
}

/** WCAG AA for text. */
private const val INK_CONTRAST = 4.5
/** How strong the accent's tint behind its own words is, as on the reasoning level. */
private const val ACCENT_TINT = 0.14f

private val DarkTerminalAnsi = listOf(
    Color(0xFF1C231B), Color(0xFFFF5449), Color(0xFF43D9A3), Color(0xFFFFC24B),
    Color(0xFF6AA9FF), Color(0xFFD68CFF), Color(0xFF4FD6E0), Color(0xFFC9D2C7),
    Color(0xFF5F6C60), Color(0xFFFF7A70), Color(0xFF6FE8BC), Color(0xFFFFD27A),
    Color(0xFF93C1FF), Color(0xFFE4AEFF), Color(0xFF7FE6EE), Color(0xFFF2F6F0),
)

private val LightTerminalAnsi = listOf(
    Color(0xFF172018), Color(0xFFB42318), Color(0xFF106B4B), Color(0xFF7A5100),
    Color(0xFF235B9B), Color(0xFF8A3FA8), Color(0xFF0B6E7A), Color(0xFF5A675C),
    Color(0xFF425247), Color(0xFFD1402F), Color(0xFF1B8A62), Color(0xFF9A6A00),
    Color(0xFF2F72BF), Color(0xFFA457C4), Color(0xFF168A98), Color(0xFF8E9A8F),
)
