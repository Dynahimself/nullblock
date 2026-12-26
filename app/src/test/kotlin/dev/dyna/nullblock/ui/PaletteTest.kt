package dev.dyna.nullblock.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.ui.theme.palette
import org.junit.Assert.*
import org.junit.Test
import java.io.File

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

    private fun sources(): List<File> {
        // Gradle runs unit tests in the module directory.
        val root = File("src/main/kotlin")
        val files = root.walk().filter { it.extension == "kt" }.toList()
        assertTrue("Only ${files.size} sources under ${root.absolutePath}", files.size > 60)
        return files
    }

    private fun offenders(pattern: Regex, except: String? = null) = sources().filter { it.name != except }.flatMap { file ->
        file.readLines().mapIndexedNotNull { i, line -> if (pattern.containsMatchIn(line)) "${file.name}:${i + 1}: ${line.trim()}" else null }
    }

    @Test fun onlyThePaletteNamesARawColour() {
        assertEquals(emptyList<String>(), offenders(Regex("""Color\(0x"""), except = "Palette.kt"))
        // Named constants are hardcoded colours too. Transparent is the absence of one.
        assertEquals(emptyList<String>(), offenders(
            Regex("""Color\.(White|Black|Gray|LightGray|DarkGray|Red|Green|Blue|Yellow|Cyan|Magenta)\b"""), except = "Palette.kt"))
        assertEquals(1, sources().count { it.name == "Palette.kt" })
    }

    @Test fun mochaIsTheDefaultTheme() {
        assertEquals(AppTheme.CATPPUCCIN_MOCHA, AppSettings().theme)
        assertEquals(Color(0xFF1E1E2E), AppSettings().theme.palette.base)
    }

    @Test fun nothingLoopsForeverAndNothingSlides() {
        assertEquals(emptyList<String>(), offenders(Regex("rememberInfiniteTransition|infiniteRepeatable")))
        assertEquals(emptyList<String>(), offenders(Regex("""\b(Range)?Slider\(|SeekBar""")))
    }

    /** What stands on a saturated fill, and what a special mark is drawn on, in every theme. */
    @Test fun marksAndLabelsStayReadableInEveryTheme() {
        for (theme in AppTheme.entries) with(theme.palette) {
            for ((name, fill) in listOf("accent" to accent, "danger" to danger, "warning" to warning, "success" to success, "zen" to zen)) {
                assertTrue("$theme ink on $name", contrast(ink, fill) >= 4.5f)
            }
            for ((name, tone) in listOf("nova" to nova, "prism" to prism, "zen" to zen, "steel" to steel, "specular" to specular)) {
                assertTrue("$theme $name on the plate", contrast(tone, plate) >= 4.5f)
            }
            assertTrue("$theme text", contrast(text, base) >= 7f)
            assertTrue("$theme subtext", contrast(subtext, card) >= 4.5f)
            assertTrue("$theme scrim", scrim.alpha in .4f..<.9f)
        }
    }
}
