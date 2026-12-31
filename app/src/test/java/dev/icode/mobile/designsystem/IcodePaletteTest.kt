package dev.icode.mobile.designsystem

import androidx.compose.ui.graphics.Color
import dev.icode.mobile.domain.AccentColorRules
import dev.icode.mobile.domain.AppEnvironment
import dev.icode.mobile.domain.AppTheme
import dev.icode.mobile.domain.ThemeVariantRules
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IcodePaletteTest {
    @Test fun `a chosen accent replaces only the accent and what reads on it`() {
        val indigo = 0xFF1A237E.toInt()
        val custom = IcodePalette.Light.withAccent(indigo)
        assertEquals(PaletteKind.Light, custom.kind)
        assertEquals(Color(indigo), custom.accent)
        assertEquals(Color.White, custom.onAccent)
        assertEquals(IcodePalette.Light.copy(accent = custom.accent, onAccent = custom.onAccent), custom)
    }

    @Test fun `no choice keeps the theme's own accent`() {
        assertSame(IcodePalette.Dark, IcodePalette.Dark.withAccent(null))
    }

    @Test fun `a translucent choice is drawn opaque`() {
        assertEquals(Color(0xFF4FB3FF), IcodePalette.Dark.withAccent(0x404FB3FF).accent)
    }

    @Test fun `each palette draws its theme's own accent, this build's environment's`() {
        assertEquals(Color(AccentColorRules.themeAccent(AppTheme.Dark, BuildEnvironment)), IcodePalette.Dark.accent)
        assertEquals(Color(AccentColorRules.themeAccent(AppTheme.Light, BuildEnvironment)), IcodePalette.Light.accent)
        assertEquals(Color(AccentColorRules.themeAccent(AppTheme.Amoled, BuildEnvironment)), IcodePalette.Amoled.accent)
    }

    @Test fun `every environment's accent reads on every theme, and so does what is drawn on it`() {
        AppEnvironment.entries.forEach { environment ->
            AppTheme.entries.forEach { theme ->
                val palette = IcodePalette.of(theme, null, borderLines = true)
                val accent = AccentColorRules.themeAccent(theme, environment)
                assertTrue("$environment on $theme", AccentColorRules.contrastRatio(accent, palette.background.toArgb()) >= AccentColorRules.MIN_CONTRAST)
                assertTrue("on $environment's $theme accent", AccentColorRules.contrastRatio(palette.onAccent.toArgb(), accent) >= 4.5)
            }
        }
    }

    @Test fun `the accent as text reads in every theme, whichever is chosen, and the chosen one stays`() {
        val chosen = listOf(null) + AccentColorRules.presets.map { it.argb } + listOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt())
        listOf(true, false).forEach { lines ->
            AppTheme.entries.forEach { theme ->
                ThemeVariants.of(theme).forEach { variant ->
                    val own = IcodePalette.of(theme, variant.id, borderLines = lines)
                    chosen.forEach { argb ->
                        val palette = own.withAccent(argb)
                        val what = "${argb?.let(AccentColorRules::nameOf)} on $theme ${variant.id}, lines $lines"
                        fun on(behind: Color) = AccentColorRules.contrastRatio(palette.accentInk.toArgb(), behind.toArgb())
                        listOf(palette.background, palette.surface).forEach { assertTrue(what, on(it) >= 4.5) }
                        listOf(palette.surfaceElevated, palette.backgroundDeep).forEach { assertTrue("$what, ${on(it)}", on(it) >= AccentColorRules.MIN_CONTRAST) }
                        assertEquals(what, argb?.let(::Color) ?: own.accent, palette.accent)
                    }
                }
            }
        }
    }

    @Test fun `an accent that reads is drawn as it is, a pale one darker in its own hue`() {
        val lime = 0xFF9BD447.toInt()
        assertEquals(Color(lime), IcodePalette.Dark.withAccent(lime).accentInk)
        val ink = IcodePalette.Light.withAccent(lime).accentInk.toArgb() and 0xFFFFFF
        assertTrue(Oklch.lch(ink)[0] < Oklch.lch(lime and 0xFFFFFF)[0])
        assertEquals(Oklch.hue(lime and 0xFFFFFF), Oklch.hue(ink), 3.0)
    }

    @Test fun `with border lines each theme's iCode variant is its own palette, however it is named`() {
        // No variant, iCode's id, and an id no variant has (one a later version removed): today's look.
        listOf(null, ThemeVariantRules.ICODE, "removed_variant").forEach { id ->
            assertSame("$id", IcodePalette.Dark, IcodePalette.of(AppTheme.Dark, id, borderLines = true))
            assertSame("$id", IcodePalette.Light, IcodePalette.of(AppTheme.Light, id, borderLines = true))
            assertSame("$id", IcodePalette.Amoled, IcodePalette.of(AppTheme.Amoled, id, borderLines = true))
        }
    }

    @Test fun `each theme lists iCode's own first, then variants the settings can keep, each of its theme`() {
        AppTheme.entries.forEach { theme ->
            val variants = ThemeVariants.of(theme)
            assertEquals("$theme", ThemeVariantRules.ICODE, variants.first().id)
            assertEquals("$theme", variants.size, variants.map { it.id }.toSet().size)
            variants.forEach { variant ->
                assertTrue("$theme ${variant.id}", ThemeVariantRules.isId(variant.id))
                assertFalse("$theme ${variant.id}", variant.name.isBlank())
                assertEquals("$theme ${variant.id}", theme, variant.theme)
                assertEquals("$theme ${variant.id}", theme.name, variant.palette.kind.name)
                assertSame("$theme ${variant.id}", variant, ThemeVariants.find(theme, variant.id))
            }
        }
    }

    @Test fun `without border lines a card stands at least 1_12 to 1 from its page, in every theme`() {
        everyVariant { theme ->
            val drawn = IcodePalette.of(theme.first, theme.second, borderLines = false)
            assertTrue("$theme", contrast(drawn.surface, drawn.background) >= 1.12)
        }
    }

    @Test fun `without border lines every other surface keeps its own step from what it sits on`() {
        everyVariant { theme ->
            val before = IcodePalette.of(theme.first, theme.second, borderLines = true)
            val drawn = IcodePalette.of(theme.first, theme.second, borderLines = false)
            fun keeps(what: String, step: (IcodePalette) -> Double) =
                assertTrue("$theme $what", step(drawn) >= step(before) - EPSILON)
            keeps("chip on card") { contrast(it.surfaceElevated, it.surface) }
            keeps("chip on page") { contrast(it.surfaceElevated, it.background) }
            keeps("track on chip") { contrast(it.surfaceTrack, it.surfaceElevated) }
            keeps("track on card") { contrast(it.surfaceTrack, it.surface) }
            keeps("deep page") { contrast(it.backgroundDeep, it.background) }
        }
    }

    @Test fun `without border lines nothing drawn on a surface reads worse, unless it meets WCAG AA`() {
        everyVariant { theme ->
            val before = IcodePalette.of(theme.first, theme.second, borderLines = true)
            val drawn = IcodePalette.of(theme.first, theme.second, borderLines = false)
            val surfaces = listOf<(IcodePalette) -> Color>({ it.background }, { it.backgroundDeep }, { it.surface }, { it.surfaceElevated })
            val colours = mapOf<String, Pair<(IcodePalette) -> Color, Double>>(
                "text" to ({ p: IcodePalette -> p.textPrimary } to 4.5), "secondary" to ({ p: IcodePalette -> p.textSecondary } to 4.5),
                "muted" to ({ p: IcodePalette -> p.textMuted } to 4.5), "amber" to ({ p: IcodePalette -> p.amber } to 4.5),
                "green" to ({ p: IcodePalette -> p.green } to 4.5), "blue" to ({ p: IcodePalette -> p.blue } to 4.5),
                "error" to ({ p: IcodePalette -> p.error } to 4.5), "outline" to ({ p: IcodePalette -> p.outline } to 3.0),
            )
            colours.forEach { (name, rule) ->
                val (colour, enough) = rule
                surfaces.forEachIndexed { index, surface ->
                    val wanted = minOf(contrast(colour(before), surface(before)), enough)
                    assertTrue("$theme $name on surface $index", contrast(colour(drawn), surface(drawn)) >= wanted - EPSILON)
                }
            }
            before.terminalAnsi.indices.forEach { index ->
                val wanted = minOf(contrast(before.terminalAnsi[index], before.backgroundDeep), 4.5)
                assertTrue("$theme terminal colour $index", contrast(drawn.terminalAnsi[index], drawn.backgroundDeep) >= wanted - EPSILON)
            }
        }
    }

    @Test fun `without border lines the accent and what is drawn on it are the theme's`() {
        everyVariant { theme ->
            val before = IcodePalette.of(theme.first, theme.second, borderLines = true)
            val drawn = IcodePalette.of(theme.first, theme.second, borderLines = false)
            assertEquals(before.accent, drawn.accent)
            assertEquals(before.onAccent, drawn.onAccent)
            assertEquals(before.kind, drawn.kind)
            assertEquals(before.diffAddedSurface, drawn.diffAddedSurface)
        }
    }

    /** Each variant of each theme, as (theme, variant id). */
    private fun everyVariant(check: (Pair<AppTheme, String>) -> Unit) =
        AppTheme.entries.forEach { theme -> ThemeVariants.of(theme).forEach { check(theme to it.id) } }

    private fun contrast(first: Color, second: Color) = AccentColorRules.contrastRatio(first.toArgb(), second.toArgb())

    private companion object {
        const val EPSILON = 1e-9
    }
}
