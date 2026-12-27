package dev.dyna.nullblock.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.ui.game.gold
import dev.dyna.nullblock.ui.theme.palette
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.hypot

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

    @Test fun tenThemesFourOfThemBright() {
        assertEquals(10, AppTheme.entries.size)
        assertEquals(setOf(AppTheme.SAKURA_CREAM, AppTheme.CATPPUCCIN_LATTE, AppTheme.MATCHA_GARDEN, AppTheme.OCEAN_BREEZE),
            AppTheme.entries.filter { it.palette.isLight }.toSet())
        assertEquals("no two themes are the same", 10, AppTheme.entries.map { it.palette.base to it.palette.accent }.toSet().size)
    }

    @Test fun everyThemeMeetsTheContrastFloor() {
        for (theme in AppTheme.entries) with(theme.palette) {
            fun atLeast(floor: Float, what: String, a: Color, b: Color) {
                val found = contrast(a, b)
                assertTrue("$theme $what is $found, needs $floor", found >= floor)
            }
            atLeast(7f, "text on base", text, base)
            atLeast(7f, "text on card", text, card)
            atLeast(4.5f, "subtext on card", subtext, card)
            atLeast(4.5f, "subtext on base", subtext, base)
            atLeast(4.5f, "ink on accent", ink, accent)
            atLeast(4.5f, "ink on danger", ink, danger)
            for (i in blocks.indices) atLeast(3f, "block $i on its cell", blocks[i], cell)
            for (i in crystals.indices) atLeast(3f, "crystal $i on its cell", crystals[i], cell)
            // Marks on the plate, as they are drawn, and hues that turn into words.
            for (mark in listOf(novaMark, prismMark, ampMark, steelMark)) atLeast(4.5f, "mark on plate", mark, plate)
            for (hue in blocks + listOf(accent, warning, prism, ember, nova, steel)) if (isLight) atLeast(4.5f, "words in a hue", legible(hue), card)
            for (fill in listOf(prism, ember, nova)) atLeast(4.5f, "label on an ability key", ink, legible(fill))
            // Whatever a label lands on between an empty and a full cell of the heatmap, one of the two inks reads.
            for (i in 0..10) lerp(surface, data, i / 10f).let { atLeast(3.9f, "heat label at $i", on(it), it) }
        }
    }

    /** Every hue that is ever set as words, on the very ground it is set on, in all ten themes. */
    @Test fun colouredWordsReadOnWhatLiesBehindThem() {
        for (theme in AppTheme.entries) with(theme.palette) {
            fun reads(what: String, hue: Color, ground: Color) {
                val found = contrast(legible(hue, ground), ground)
                assertTrue("$theme $what is $found", found >= 4.5f)
            }
            fun atLeast(floor: Float, what: String, ink: Color, ground: Color) {
                val found = contrast(ink, ground)
                assertTrue("$theme $what is $found, needs $floor", found >= floor)
            }
            // Over the board, each tone on its rim.
            for ((name, tone) in listOf("plain" to text, "gold" to warning, "zen" to zen, "PRISM" to prism, "detail" to accent)) reads("callout $name", tone, crust)
            reads("BLITZ badge", accent, wash(accent, .18f))
            reads("seed in the telemetry strip", accent, surface)
            reads("New best", warning, base)
            // Points gild the score and let it go again. "New best" catches a glint that is white by night and the accent by day.
            val gilt = legible(warning, base)
            for (i in 0..20) atLeast(4.5f, "gilded score at $i", lerp(text, gilt, i / 20f), base)
            for (i in 0..20) atLeast(4.5f, "glint on New best at $i", lerp(gilt, if (isLight) legible(accent, base) else specular, i / 20f), base)
            for ((name, tone) in listOf("rim" to accent, "warm rim" to warning, "gleam" to core(ember))) atLeast(3f, "streak $name", tone, base)
            atLeast(3f, "gold star", gold, cell)
            atLeast(3f, "gold frame", warning, base)
            reads("the end of a run, on a sheet", warning, base)
            reads("Ready to play", success, base)
            reads("seed placeholder", faint, crust)
            reads("High score and top run", warning, card)
            reads("sorted column", accent, card)
            reads("wave badge", zen, card)
            reads("emblem title", subtext, well)
            reads("well faint", faint, well)
            reads("perfect, in the drop forecast", warning, crust)
            reads("streak, in the drop forecast", accent, crust)
            // The clock, all the way through its blend from accent to warning to danger.
            for (left in 0L..21_000L step 500L) reads("BLITZ clock at $left", blitzTint(this, left), base)
            for ((name, tone) in listOf("accent" to accent, "warning" to warning, "danger" to danger)) reads("live $name badge", tone, wash(tone, .2f))
            for ((i, hue) in blocks.withIndex()) {
                for (amount in listOf(.24f, .34f)) reads("gold find $i", warning, wash(hue, amount))
                reads("find $i", hue, wash(hue, .24f))
                atLeast(4.5f, "big find $i", text, wash(hue, .34f))
            }
            for (hue in listOf(accent, prism, ember, nova)) for (ground in listOf(card, wash(accent, .2f))) reads("clue", hue, ground)
            for (hue in listOf(steel, ember, nova)) reads("tag", hue, wash(hue, .16f))
            for (hue in listOf(success, danger)) accent.copy(alpha = .22f).compositeOver(card).let {
                reads("compass", hue, it)
                atLeast(4.5f, "compass off the marker", legible(hue, it), card)
            }
            for (face in listOf(cell, softTile, woodTile, capTile)) reads("rune worth", nova, face)
            atLeast(7f, "snackbar", onNotice, notice)
            atLeast(1.3f, "snackbar off the page", notice, base)
            // Never deepened, so they must read as they are.
            atLeast(4.5f, "faint words on card", faint, card)
            atLeast(4.5f, "subtext on crust", subtext, crust)
            atLeast(4.5f, "subtext on surface", subtext, surface)
            // Keys are filled with a legible hue and lettered in ink (full ink for light-theme detail labels).
            val detailAlpha = if (isLight) 1f else .78f
            for (hue in blocks + listOf(accent, danger, prism, ember, nova)) {
                val face = legible(hue)
                atLeast(4.5f, "key in $hue", ink, face)
                atLeast(4.5f, "key detail in $hue", ink.copy(alpha = detailAlpha).compositeOver(face), face)
            }
        }
    }

    /** A hue that already reads is left alone, and one that does not moves no further than it must. */
    @Test fun legibleChangesOnlyWhatDoesNotRead() {
        for (theme in AppTheme.entries) with(theme.palette) {
            for (hue in blocks + crystals + listOf(accent, warning, zen, prism, danger)) for (ground in listOf(card, base, crust, surface, well)) {
                val tone = legible(hue, ground)
                if (contrast(hue, ground) >= 5f) assertEquals("$theme", hue, tone)
                else assertTrue("$theme goes too far: ${contrast(tone, ground)}", contrast(tone, ground) in 5f..<6f)
            }
        }
    }

    /** The pairings above only hold while screens ask for them. No text takes a hue straight from the palette. */
    @Test fun noTextIsSetInARawHue() {
        val raw = Regex("""\bp\.(accent|warning|zen|danger|success|data|prism|amp|nova|ember|steel)\b""")
        val text = Regex("""\b(Text|OutlinedText|drawText)\(|\bstyle = Type\.""")
        val solved = Regex("""p\.legible\((?:[^()]|\([^()]*\))*\)""")
        val found = sources().flatMap { file ->
            val lines = file.readLines()
            lines.indices.filter { i ->
                val colour = lines[i].replace(solved, "").substringAfter("color = ", "").substringBefore(", modifier").substringBefore(", maxLines")
                raw.containsMatchIn(colour) && (text.containsMatchIn(lines[i]) || i > 0 && text.containsMatchIn(lines[i - 1]))
            }.map { "${file.name}:${it + 1}: ${lines[it].trim()}" }
        }
        assertEquals(emptyList<String>(), found)
    }

    /** Holo foil on paper: each band as deep as the stone, as vivid, and nearer to its own gem than to any other. */
    @Test fun holoBandsKeepTheirGemOnPaper() {
        fun lab(c: Color) = c.convert(ColorSpaces.Oklab)
        fun far(a: Color, b: Color) = hypot(hypot(lab(a).red - lab(b).red, lab(a).green - lab(b).green), lab(a).blue - lab(b).blue)
        fun chroma(c: Color) = hypot(lab(c).green, lab(c).blue)
        for (theme in AppTheme.entries.filter { it.palette.isLight }) with(theme.palette) {
            for (i in crystals.indices) for ((name, band) in listOf("cold" to crystalCold[i], "warm" to crystalWarm[i])) {
                val what = "$theme ${CrystalColor.entries[i]} $name"
                assertTrue("$what ${contrast(band, cell)}", contrast(band, cell) >= 3.3f)
                assertTrue("$what has gone grey", chroma(band) >= chroma(crystals[i]) * .7f)
                assertEquals("$what looks like another gem", i, crystals.indices.minBy { far(band, crystals[it]) })
            }
            for (i in crystals.indices) assertTrue("$theme foil $i does not shimmer", far(crystalCold[i], crystalWarm[i]) >= .06f)
        }
    }

    /** Every step from the floor to a raised key is a step in light, one way in the dark skins and the other on paper. */
    @Test fun surfacesKeepTheirOrderAndTheirDistance() {
        for (theme in AppTheme.entries) with(theme.palette) {
            val steps = if (isLight) listOf(raised, surface, crust, base, card) else listOf(crust, card, surface, raised)
            val light = steps.map { it.luminance() }
            assertEquals("$theme", light.sorted(), light)
            for ((a, b) in steps.zipWithNext()) assertTrue("$theme has two surfaces too close: ${contrast(a, b)}", contrast(a, b) >= 1.05f)
            // True black skins set the page level with the floor. Paper is already a step of its own above.
            if (!isLight) assertTrue("$theme page", base.luminance() >= crust.luminance() && base.luminance() < surface.luminance())
            assertTrue("$theme keys stand off the card: ${contrast(raised, card)}", contrast(raised, card) >= 1.3f)
            assertTrue("$theme cells stand off the well: ${contrast(cell, well)}", contrast(cell, well) >= 1.07f)
            assertTrue("$theme hairline: ${contrast(hairline, card)}", contrast(hairline, card) >= 1.15f)
            val quieter = listOf(text, subtext, faint).map { contrast(it, card) }
            assertEquals("$theme text steps back", quieter.sortedDescending(), quieter)
        }
    }
}
