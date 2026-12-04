package dev.icode.mobile.ui

import androidx.compose.ui.graphics.toArgb
import dev.icode.mobile.designsystem.IcodePalette
import dev.icode.mobile.designsystem.everyPalette
import dev.icode.mobile.domain.AccentColorRules
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every bundled AI brand SVG reads cleanly (>= 3:1 contrast) on every iCode palette. */
class AiIconColoursTest {
    private val manifest = JSONObject(File("src/main/assets/ai-icons/manifest.json").readText())
    private val monochrome: Set<String> = manifest.getJSONArray("monochrome").let { arr ->
        (0 until arr.length()).mapTo(hashSetOf()) { arr.getString(it) }
    }
    private val icons: Map<String, String> = File("src/main/assets/ai-icons/icons")
        .listFiles()!!
        .associate { it.name.removeSuffix(".svg") to it.readText() }

    private fun reads(rgb: Int, palette: IcodePalette): Boolean =
        listOf(palette.background, palette.surface, palette.surfaceElevated)
            .all { AccentColorRules.contrastRatio(rgb or 0xFF000000.toInt(), it.toArgb()) >= FileIconColours.MIN_CONTRAST }

    @Test
    fun `every bundled AI SVG is normalized for AndroidSVG and has no leftover currentColor once prepared`() {
        icons.forEach { (id, svg) ->
            assertTrue("$id missing viewBox", svg.contains("viewBox="))
            assertFalse("$id still has 1em sizing", svg.contains("\"1em\""))
            everyPalette.forEach { palette ->
                val prepared = AiIcons.prepareSvg(svg, palette, palette.textPrimary, id in monochrome)
                assertFalse("$id unresolved currentColor on ${palette.kind}", prepared.contains("currentColor"))
                val colours = FileIconColours.colours(prepared)
                assertTrue("$id has no painted colours on ${palette.kind}", colours.isNotEmpty())
                assertTrue("${palette.kind} $id failed 3:1 contrast", colours.any { reads(it, palette) })
            }
        }
    }

    @Test
    fun `monochrome marks take requested accent tint while mixed icons preserve brand accent and readable text`() {
        val openai = icons.getValue("openai")
        val accentHex = "#%06x".format(IcodePalette.Dark.accent.toArgb() and 0xFFFFFF)
        val tinted = AiIcons.prepareSvg(openai, IcodePalette.Dark, IcodePalette.Dark.accent, isMonochromeOnly = true)
        assertTrue("openai should take accent tint", tinted.contains(accentHex))

        val kimi = icons.getValue("kimi")
        val textHex = "#%06x".format(IcodePalette.Light.textPrimary.toArgb() and 0xFFFFFF)
        val kimiPrepared = AiIcons.prepareSvg(kimi, IcodePalette.Light, IcodePalette.Light.accent, isMonochromeOnly = false)
        assertTrue("mixed icon should resolve currentColor to palette textPrimary", kimiPrepared.contains(textHex))
        assertFalse("mixed icon should leave no currentColor", kimiPrepared.contains("currentColor"))
    }
}
