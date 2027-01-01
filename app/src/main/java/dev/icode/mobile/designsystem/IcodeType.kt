package dev.icode.mobile.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.icode.mobile.R

/** Bundled display face used for product chrome. */
val ChakraPetch = FontFamily(
    Font(R.font.chakra_petch_regular, FontWeight.Normal),
    Font(R.font.chakra_petch_medium, FontWeight.Medium),
    Font(R.font.chakra_petch_semibold, FontWeight.SemiBold),
    Font(R.font.chakra_petch_bold, FontWeight.Bold),
)

/** Bundled monospace face used for paths, code and technical metadata. */
val PlexMono = FontFamily(
    Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_mono_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_mono_semibold, FontWeight.SemiBold),
)

/**
 * Type scale for the iCode design system.
 *
 * Screens pick a named style instead of overriding `fontSize` so the design
 * scale stays consistent across all 40 frames.
 */
internal val LocalIcodeUiTextScale = staticCompositionLocalOf { 1f }

@Composable
private fun scaled(size: Float) = (size * LocalIcodeUiTextScale.current).sp

object IcodeType {
    val Display: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(32f), color = IcodeColors.TextPrimary)
    val Heading: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(22f), color = IcodeColors.TextPrimary)
    val PageTitle: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(20f), color = IcodeColors.TextPrimary)
    val Title: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(16f), color = IcodeColors.TextPrimary)
    val Body: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(14f), color = IcodeColors.TextPrimary)
    val Label: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(12f), color = IcodeColors.TextSecondary)
    val Caption: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(11f), color = IcodeColors.TextSecondary)

    /** The kit's own (design/v2/entry/First Start and Setup.html): a state's title, a row's name, a small button, and the words under a name. */
    val StateTitle: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(21f), color = IcodeColors.TextPrimary)
    val Name: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(15f), color = IcodeColors.TextPrimary)
    val Action: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(14f), color = IcodeColors.TextPrimary)
    val SmallAction: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(13f), color = IcodeColors.TextPrimary)
    val Small: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(12.5f), color = IcodeColors.TextSecondary)

    /**
     * The kit's lines and bars (design/v2/kit/iCode Design Kit.html): Home's name, a sheet's title, a page's second line, the
     * name over some rows, a line without a card, a tab, a tile, and what stands in a bar.
     */
    val Hero: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(30f), color = IcodeColors.TextPrimary)
    val SheetTitle: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(17f), color = IcodeColors.TextPrimary)
    val PageWords: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(11.5f), color = IcodeColors.TextSecondary)
    val Group: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.SemiBold, fontSize = scaled(11.5f), color = IcodeColors.TextSecondary)
    val Line: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Medium, fontSize = scaled(14.5f), color = IcodeColors.TextPrimary)
    val FileName: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Medium, fontSize = scaled(15f), color = IcodeColors.TextPrimary)
    val Tab: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Medium, fontSize = scaled(13.5f), color = IcodeColors.TextPrimary)
    val Tile: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Medium, fontSize = scaled(13f), color = IcodeColors.TextPrimary)
    val Bar: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Medium, fontSize = scaled(12.5f), color = IcodeColors.TextSecondary)

    /** Counts drawn inside a pill, such as the rail's pending-change badge. */
    val Badge: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Bold, fontSize = scaled(10f), color = IcodeColors.TextPrimary)
    val Micro: TextStyle @Composable get() = TextStyle(fontFamily = ChakraPetch, fontWeight = FontWeight.Normal, fontSize = scaled(10f), color = IcodeColors.TextSecondary)
    val Mono: TextStyle @Composable get() = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Normal, fontSize = scaled(13f), color = IcodeColors.TextPrimary)
    val MonoSmall: TextStyle @Composable get() = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Normal, fontSize = scaled(11f), color = IcodeColors.TextSecondary)
    val MonoMicro: TextStyle @Composable get() = TextStyle(fontFamily = PlexMono, fontWeight = FontWeight.Normal, fontSize = scaled(10f), color = IcodeColors.TextSecondary)
    /** Terminal transcript has its own pinch zoom and does not inherit UI chrome scaling. */
    val TerminalBase: TextStyle @Composable get() = TextStyle(fontFamily = PlexMono, fontSize = 13.sp, color = IcodeColors.TextPrimary)
}
