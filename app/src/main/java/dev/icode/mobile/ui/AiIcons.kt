package dev.icode.mobile.ui

import android.content.Context
import android.graphics.Picture
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.caverock.androidsvg.SVG
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodePalette
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.LocalIcodePalette
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * Draws an AI provider, model family, or speech provider brand SVG bundled under `assets/ai-icons/`,
 * tinted for the active palette (monochrome marks take [tint]; multicolor marks preserve brand hues
 * with WCAG 3:1 contrast adjustment via [FileIconColours]). Falls back cleanly to [fallback] when
 * [iconId] is null or unknown.
 */
@Composable
internal fun AiIcon(
    iconId: String?,
    size: Dp = IcodeSizes.IconMd,
    modifier: Modifier = Modifier,
    tint: Color = IcodeColors.TextPrimary,
    fallback: ImageVector = Icons.Outlined.AutoAwesome,
    fallbackTint: Color = IcodeColors.TextSecondary,
) {
    val context = LocalContext.current.applicationContext
    val palette = LocalIcodePalette.current
    val painter = remember(iconId, palette, tint) {
        iconId?.let { AiIcons.painter(context, it, palette, tint) }
    }
    if (painter != null) {
        Image(painter, contentDescription = null, modifier = modifier.size(size))
    } else {
        Icon(fallback, contentDescription = null, tint = fallbackTint, modifier = modifier.size(size))
    }
}

/**
 * Badge holding an AI brand icon inside a theme surface container (replaces 2-letter monograms
 * and solid color dots across Settings, pickers, and the floating assistant).
 */
@Composable
internal fun AiIconBadge(
    iconId: String?,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    size: Dp = IcodeSizes.BadgeSm,
    iconSize: Dp = IcodeSizes.IconMd,
    shape: Shape = IcodeShapes.Small,
    background: Color = IcodeColors.SurfaceElevated,
    fallback: ImageVector = Icons.Outlined.Hub,
) {
    Box(
        modifier = modifier.size(size).background(background, shape),
        contentAlignment = Alignment.Center,
    ) {
        AiIcon(
            iconId = iconId,
            size = iconSize,
            tint = if (highlighted) IcodeColors.Accent else IcodeColors.TextPrimary,
            fallback = fallback,
            fallbackTint = if (highlighted) IcodeColors.Accent else IcodeColors.TextSecondary,
        )
    }
}

/**
 * Bundled AI brand SVGs (Lobe Icons MIT + Simple Icons CC0) loaded from `assets/ai-icons/`,
 * adjusted for palette contrast and cached as recorded [Picture] painters per `(palette, tint)`.
 */
internal object AiIcons {
    @Volatile
    private var monochromeIds: Set<String>? = null
    private val sources = ConcurrentHashMap<String, String>()
    private val drawn = ConcurrentHashMap<CacheKey, Painter>()

    private data class CacheKey(val icon: String, val palette: IcodePalette, val monoTintRgb: Int?)

    fun warm(context: Context) {
        val mono = runCatching { monochrome(context) }.getOrNull() ?: return
        WARM_ICONS.forEach { id -> runCatching { source(context, id) } }
        if (mono.isEmpty()) return
    }

    fun painter(context: Context, icon: String, palette: IcodePalette, monoTint: Color = palette.textPrimary): Painter? {
        val isMono = icon in monochrome(context)
        val tintRgb = if (isMono) monoTint.toArgb() and RGB else null
        val key = CacheKey(icon, palette, tintRgb)
        drawn[key]?.let { return it }
        val raw = runCatching { source(context, icon) }.getOrNull() ?: return null
        val prepared = prepareSvg(raw, palette, monoTint, isMono)
        val painter = runCatching {
            val svg = SVG.getFromString(prepared)
            svg.setDocumentWidth("100%")
            svg.setDocumentHeight("100%")
            AiPicturePainter(svg.renderToPicture(PICTURE_SIDE, PICTURE_SIDE))
        }.getOrNull() ?: return null
        if (drawn.size >= MAX_DRAWN) drawn.clear()
        drawn[key] = painter
        return painter
    }

    /**
     * Prepares [svg] for [palette]:
     * - Monochrome-only SVGs replace `currentColor` with [monoTint].
     * - Multicolor (and mixed color + `currentColor`) SVGs adjust explicit brand hex colors for
     *   WCAG 3:1 readability on [palette] first, then resolve `currentColor` to `palette.textPrimary`.
     */
    internal fun prepareSvg(svg: String, palette: IcodePalette, monoTint: Color = palette.textPrimary, isMonochromeOnly: Boolean): String {
        if (isMonochromeOnly) {
            return svg.replace(CURRENT_COLOR, hexOf(monoTint))
        }
        val readable = FileIconColours.drawn(svg, palette)
        return if (CURRENT_COLOR in readable) {
            readable.replace(CURRENT_COLOR, hexOf(palette.textPrimary))
        } else {
            readable
        }
    }

    private fun monochrome(context: Context): Set<String> = monochromeIds ?: synchronized(this) {
        monochromeIds ?: runCatching {
            val json = JSONObject(context.assets.open(MANIFEST).bufferedReader().use { it.readText() })
            val arr = json.optJSONArray("monochrome")
            buildSet {
                if (arr != null) {
                    for (i in 0 until arr.length()) add(arr.getString(i))
                }
            }
        }.getOrDefault(emptySet()).also { monochromeIds = it }
    }

    private fun source(context: Context, icon: String): String =
        sources.getOrPut(icon) { context.assets.open("$ICONS/$icon.svg").bufferedReader().use { it.readText() } }

    private fun hexOf(color: Color): String = "#%06x".format(color.toArgb() and RGB)

    private const val MANIFEST = "ai-icons/manifest.json"
    private const val ICONS = "ai-icons/icons"
    private const val CURRENT_COLOR = "currentColor"
    private const val RGB = 0xFFFFFF
    private const val PICTURE_SIDE = 96
    private const val MAX_DRAWN = 256
    private val WARM_ICONS = listOf("openai", "anthropic", "claude", "gemini", "openrouter", "ollama", "deepseek")
}

private class AiPicturePainter(private val picture: Picture) : Painter() {
    override val intrinsicSize: Size = Size(picture.width.toFloat(), picture.height.toFloat())

    override fun DrawScope.onDraw() {
        drawIntoCanvas { it.nativeCanvas.drawPicture(picture, RectF(0f, 0f, size.width, size.height)) }
    }
}
