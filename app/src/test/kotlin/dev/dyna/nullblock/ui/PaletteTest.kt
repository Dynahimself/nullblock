package dev.dyna.nullblock.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.ui.theme.palette
import org.junit.Assert.*
import org.junit.Test

class PaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + .05f) / (dark + .05f)
    }

    @Test fun everyThemeCarriesSixReadableCrystals() {
        for (theme in AppTheme.entries) with(theme.palette) {
            for (tones in listOf(crystals, crystalHighlights, crystalFacets, crystalShades)) {
                assertEquals("$theme", CrystalColor.entries.size, tones.toSet().size)
            }
            for (color in CrystalColor.entries) {
                val i = color.ordinal
                assertTrue("$theme $color", contrast(crystals[i], cell) >= 3f)
                // Shade, body, facet and highlight step up in light, so the cut reads as a solid.
                val steps = listOf(crystalShades, crystals, crystalFacets, crystalHighlights).map { it[i].luminance() }
                assertEquals("$theme $color", steps.sorted(), steps)
            }
        }
        assertEquals(listOf(0xFFF38BA8, 0xFFFAB387, 0xFFA6E3A1, 0xFF89B4FA, 0xFFCBA6F7, 0xFF94E2D5).map { Color(it) },
            AppTheme.CATPPUCCIN_MOCHA.palette.crystals)
    }
}
