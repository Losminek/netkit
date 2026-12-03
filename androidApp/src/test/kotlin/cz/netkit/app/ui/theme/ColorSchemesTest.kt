package cz.netkit.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import cz.netkit.app.settings.schemeLabel
import cz.netkit.app.settings.schemeTag
import cz.netkit.app.wifi.chartContrast
import cz.netkit.app.wifi.wifiChartPalette
import cz.netkit.shared.settings.AppColorScheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ColorSchemesTest {
    private val static = AppColorScheme.entries - AppColorScheme.DYNAMIC
    private val modes = listOf(false, true)

    /** Tokens whose meaning must not change between schemes (docs/design.md §2.1). */
    private fun NetKitColors.semantic() = listOf(info, infoSoft, violet, violetSoft, ok, okSoft, warn, warnSoft, err, errSoft,
        terminalBackground, terminalText)

    @Test fun everyStaticSchemeHasBothModesAndNetKitIsUnchanged() {
        assertSame(DarkNetKitColors, staticNetKitColors(AppColorScheme.NETKIT, dark = true))
        assertSame(LightNetKitColors, staticNetKitColors(AppColorScheme.NETKIT, dark = false))
        assertNull(staticNetKitColors(AppColorScheme.DYNAMIC, dark = true))
        for (scheme in static) for (dark in modes) {
            val colors = checkNotNull(staticNetKitColors(scheme, dark)) { "$scheme dark=$dark" }
            assertEquals(dark, colors.isDark, "$scheme dark=$dark")
        }
        // Distinct palettes: no scheme is a renamed copy of another.
        for (dark in modes) assertEquals(static.size, static.map { staticNetKitColors(it, dark)!!.accent }.distinct().size)
    }

    @Test fun semanticColoursAndTerminalAreTheSameInEveryScheme() {
        for (scheme in static) for (dark in modes) {
            val netKit = if (dark) DarkNetKitColors else LightNetKitColors
            assertEquals(netKit.semantic(), staticNetKitColors(scheme, dark)!!.semantic(), "$scheme dark=$dark")
        }
    }

    @Test fun textAndChartsKeepWcagContrastInEverySchemeAndVariant() {
        fun check(name: String, colors: NetKitColors) {
            for (bg in listOf(colors.surface, colors.background, colors.surface2)) {
                assertTrue(chartContrast(colors.text.toArgb(), bg.toArgb()) >= 4.5, "$name text")
                assertTrue(chartContrast(colors.muted.toArgb(), bg.toArgb()) >= 4.5, "$name muted")
            }
            assertTrue(chartContrast(colors.accentInk.toArgb(), colors.accent.toArgb()) >= 4.5, "$name accentInk")
            val palette = wifiChartPalette(colors)
            for (series in palette.series + palette.axis) assertTrue(chartContrast(series, palette.background) >= 3.0, "$name chart")
        }
        for (scheme in static) for (dark in modes) {
            check("$scheme dark=$dark", staticNetKitColors(scheme, dark)!!)
            if (dark) check("$scheme black", staticNetKitColors(scheme, dark)!!.pureBlack())
        }
    }

    @Test fun pureBlackOnlyBlackensTheDarkScreenAndNavigation() {
        for (scheme in static) {
            val dark = staticNetKitColors(scheme, dark = true)!!
            val black = dark.pureBlack()
            assertEquals(Color.Black.toArgb(), black.background.toArgb())
            assertEquals(Color.Black.toArgb(), black.navBackground.toArgb())
            assertEquals(dark.copy(background = black.background, navBackground = black.navBackground), black)
            // Cards stay lifted above the black screen.
            assertNotEquals(black.background, black.surface)
            val light = staticNetKitColors(scheme, dark = false)!!
            assertSame(light, light.pureBlack())
        }
        assertSame(LightNetKitColors, netKitColors(AppColorScheme.NETKIT, dark = false, pureBlack = true))
        assertEquals(DarkNetKitColors.pureBlack(), netKitColors(AppColorScheme.NETKIT, dark = true, pureBlack = true))
        assertSame(DarkNetKitColors, netKitColors(AppColorScheme.NETKIT, dark = true, pureBlack = false))
    }

    @Test fun dynamicWithoutPlatformSchemeFallsBackToNetKit() {
        assertSame(DarkNetKitColors, netKitColors(AppColorScheme.DYNAMIC, dark = true, dynamic = null))
        assertSame(LightNetKitColors, netKitColors(AppColorScheme.DYNAMIC, dark = false, dynamic = null))
        // A static scheme ignores a dynamic one passed along.
        assertSame(OceanDarkNetKitColors, netKitColors(AppColorScheme.OCEAN, dark = true, dynamic = darkColorScheme()))
    }

    @Test fun dynamicTakesLayersAndAccentFromMaterialButKeepsSemanticColours() {
        val material = darkColorScheme(primary = Color(0xFFAACCFF), onPrimary = Color(0xFF002244), surface = Color(0xFF101114),
            surfaceContainer = Color(0xFF1D1E22), onSurface = Color(0xFFE2E2E6), onSurfaceVariant = Color(0xFFC4C6CF))
        val dark = netKitColors(AppColorScheme.DYNAMIC, dark = true, dynamic = material)
        assertEquals(material.primary, dark.accent)
        assertEquals(material.onPrimary, dark.accentInk)
        assertEquals(material.surface, dark.background)
        assertEquals(material.surfaceContainer, dark.surface)
        assertEquals(material.onSurface, dark.text)
        assertEquals(material.onSurfaceVariant, dark.muted)
        assertEquals(DarkNetKitColors.accentSoft.alpha, dark.accentSoft.alpha)
        assertEquals(DarkNetKitColors.semantic(), dark.semantic())
        assertTrue(dark.isDark)
        assertEquals(PureBlack, netKitColors(AppColorScheme.DYNAMIC, dark = true, pureBlack = true, dynamic = material).background)

        val lightMaterial = lightColorScheme(surfaceContainerLowest = Color.White, surfaceContainer = Color(0xFFEEEEF2))
        val light = netKitColors(AppColorScheme.DYNAMIC, dark = false, dynamic = lightMaterial)
        // Cards are the brightest container (white), as in NetKit, so the semantic colours keep their checked contrast.
        assertEquals(Color.White, light.surface)
        assertEquals(lightMaterial.surfaceContainer, light.background)
        assertEquals(LightNetKitColors.semantic(), light.semantic())
    }

    @Test fun materialSchemeOverloadsStayCompatible() {
        // Widgets (zadání 55 S1) build on the boolean overload; it must stay the NetKit palette.
        assertEquals(DarkNetKitColors.accent, netKitMaterialColorScheme(true).primary)
        assertEquals(LightNetKitColors.background, netKitMaterialColorScheme(false).background)
        assertEquals(OrchidLightNetKitColors.accent, netKitMaterialColorScheme(OrchidLightNetKitColors).primary)
    }

    @Test fun pickerHasALabelAndUniqueTagForEveryScheme() {
        val labels = AppColorScheme.entries.map(::schemeLabel)
        assertEquals(labels.size, labels.map { it.title }.distinct().size)
        assertEquals(labels.size, labels.map { it.detail }.distinct().size)
        assertEquals(listOf("settings_scheme_netkit", "settings_scheme_dynamic", "settings_scheme_ocean", "settings_scheme_orchid",
            "settings_scheme_graphite"), AppColorScheme.entries.map(::schemeTag))
    }
}
