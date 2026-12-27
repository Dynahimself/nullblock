package dev.dyna.nullblock.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.game.BlockArt
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.WordArt

/** Everything a skin can draw at one cell size. Previews use the games' own art, so they cannot lie. */
@Stable
private class SampleArt(val palette: Palette, s: AppSettings, val cell: Float, density: Float) {
    val word = WordArt(palette, cell, density, s.wordTiles, s.boardSurface)
    val floor: BoardFloor get() = word.floor
    val block = BlockArt(palette, s.blockStyle, cell)
    val gem = CrystalArt(palette, cell, s.crystalStyle, s.gemShapes)

    fun DrawScope.well(left: Float, top: Float, cols: Int, rows: Int, pad: Float, corner: Float) =
        with(floor) { well(left - pad, top - pad, cols * cell + 2 * pad, corner, height = rows * cell + 2 * pad) }
    fun DrawScope.block(left: Float, top: Float, col: Int, row: Int, hue: Int) =
        with(block) { drawTile(left + col * cell, top + row * cell, hue) }
    fun DrawScope.gem(left: Float, top: Float, col: Int, row: Int, hue: Int) {
        with(floor) { slot(left, top, col, row, cell) }
        with(gem) { drawGem(left + col * cell, top + row * cell, hue) }
    }
    fun DrawScope.letter(left: Float, top: Float, col: Int, row: Int, letter: Char) {
        if (word.tiles.style == WordTileStyle.CLEAN_INK) with(floor) { slot(left, top, col, row, cell) }
        else with(word.tiles) { tile(left + col * cell, top + row * cell, row * 5 + col, (row + col) % 2 == 1) }
        with(word.letters) { letter(letter, left + (col + .5f) * cell, top + (row + .5f) * cell, word.tiles.ink) }
    }
}

/** What an option changes, and nothing else, so an unrelated tap rebuilds no art. */
@Composable
private fun rememberSample(palette: Palette, s: AppSettings, cell: Float): SampleArt {
    val density = LocalDensity.current.density
    return remember(palette, s.blockStyle, s.crystalStyle, s.gemShapes, s.wordTiles, s.boardSurface, cell, density) {
        SampleArt(palette, s, cell, density)
    }
}

/** The whole current look at a glance: three blocks, three letters and all six gems on the chosen floor. It never scrolls away. */
@Composable
internal fun Showcase(s: AppSettings, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val side = 30.dp
    val sample = rememberSample(p, s, with(LocalDensity.current) { side.toPx() })
    Row(modifier.fillMaxWidth().background(p.card, RoundedCornerShape(18.dp)).border(1.dp, p.hairline, RoundedCornerShape(18.dp))
        .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text("Settings", style = Type.label, color = p.subtext, modifier = Modifier.semantics { heading() })
            Text(s.theme.label, style = Type.heading, color = p.text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Dots(p, Modifier.padding(top = 4.dp), 9.dp)
        }
        Canvas(Modifier.size(side * 6 + 8.dp, side * 2 + 8.dp).clearAndSetSemantics { }) {
            val pad = 4.dp.toPx()
            with(sample) {
                well(pad, pad, 6, 2, pad, 11.dp.toPx())
                for (i in 0..2) {
                    block(pad, pad, i, 0, SHOWN[i])
                    letter(pad, pad, 3 + i, 0, FUN[i])
                }
                for (i in 0..5) gem(pad, pad, i, 1, i)
            }
        }
    }
}

private val SHOWN = intArrayOf(3, 6, 0)
private const val FUN = "FUN"

/** The hues that give a theme its character. */
@Composable
private fun Dots(palette: Palette, modifier: Modifier = Modifier, side: Dp = 8.dp) {
    Canvas(modifier.size(side * 6.6f, side).clearAndSetSemantics { }) {
        val r = size.height / 2
        for (i in 0..4) drawCircle(if (i == 0) palette.accent else palette.blocks[DOTS[i]], r, Offset(r + i * size.height * 1.4f, r))
    }
}

private val DOTS = intArrayOf(7, 2, 6, 4, 5)

/** The chosen card wears a ring twice as heavy and its name in bold, so the choice never rests on colour alone. */
@Composable
internal fun PickCard(on: Boolean, onPick: () -> Unit, modifier: Modifier = Modifier, ground: Color = LocalPalette.current.card,
    ring: Color = LocalPalette.current.accent, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.clip(shape).background(ground).border(if (on) 2.5.dp else 1.dp, if (on) ring else p.hairline, shape)
        .selectable(on, role = Role.RadioButton, onClick = onPick).padding(8.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally, content)
}

@Composable
private fun Tick(fill: Color, modifier: Modifier = Modifier) {
    val ink = LocalPalette.current.ink
    Canvas(modifier.size(16.dp)) {
        val u = size.width / 16
        drawCircle(fill)
        drawLine(ink, Offset(4.6f * u, 8.3f * u), Offset(7.1f * u, 10.8f * u), 1.9f * u, StrokeCap.Round)
        drawLine(ink, Offset(7.1f * u, 10.8f * u), Offset(11.4f * u, 5.6f * u), 1.9f * u, StrokeCap.Round)
    }
}

/** [options] as pictures, [columns] to a row. */
@Composable
internal fun <T> PickGrid(options: List<T>, columns: Int, modifier: Modifier = Modifier, card: @Composable (T, Modifier) -> Unit) {
    Column(modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for (row in options.chunked(columns)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (option in row) card(option, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CardName(text: String, on: Boolean, modifier: Modifier = Modifier, palette: Palette = LocalPalette.current) =
    Text(text, style = if (on) chosenName else Type.body, color = if (on) palette.text else palette.subtext, maxLines = 1,
        softWrap = false, overflow = TextOverflow.Ellipsis, modifier = modifier)

/** Heavier, but not one pixel taller, so picking a card moves nothing. */
private val chosenName = Type.body.copy(fontWeight = FontWeight.SemiBold)

/** A theme, painted in itself: its own floor, block, gem and letter, over its own name. */
@Composable
internal fun ThemeCard(theme: AppTheme, palette: Palette, s: AppSettings, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val side = 28.dp
    val sample = rememberSample(palette, s, with(LocalDensity.current) { side.toPx() })
    PickCard(on, onPick, modifier, palette.base, palette.accent) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Canvas(Modifier.size(side * 3 + 6.dp, side + 6.dp).clearAndSetSemantics { }) {
                val pad = 3.dp.toPx()
                with(sample) {
                    well(pad, pad, 3, 1, pad, 9.dp.toPx())
                    block(pad, pad, 0, 0, 7)
                    gem(pad, pad, 1, 0, 0)
                    letter(pad, pad, 2, 0, 'A')
                }
            }
            if (on) Tick(palette.accent, Modifier.padding(end = 2.dp))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            CardName(theme.label, on, Modifier.weight(1f), palette)
            Dots(palette, side = 6.dp)
        }
    }
}

/** A patch of floor with one block on it. */
@Composable
internal fun SurfaceCard(surface: BoardSurface, s: AppSettings, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val side = 19.dp
    val sample = rememberSample(p, s.copy(boardSurface = surface), with(LocalDensity.current) { side.toPx() })
    PickCard(on, onPick, modifier) {
        Canvas(Modifier.size(side * 4 + 6.dp, side * 3 + 6.dp).clearAndSetSemantics { }) {
            val pad = 3.dp.toPx()
            with(sample) {
                well(pad, pad, 4, 3, pad, 9.dp.toPx())
                with(floor) {
                    lines(pad, pad, 4, cell, 3)
                    for (i in 0..11) if (i != 8 && i != 9) slot(pad, pad, i % 4, i / 4, cell)
                }
                block(pad, pad, 0, 2, 7)
                block(pad, pad, 1, 2, 7)
            }
        }
        CardName(surface.label, on)
    }
}

@Composable
internal fun BlockCard(style: BlockStyle, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val side = 27.dp
    val px = with(LocalDensity.current) { side.toPx() }
    val art = remember(p, style, px) { BlockArt(p, style, px) }
    PickCard(on, onPick, modifier) {
        Canvas(Modifier.size(side * 2).clearAndSetSemantics { }) {
            with(art) { for (i in 0..3) drawTile(i % 2 * px, i / 2 * px, QUAD[i]) }
        }
        CardName(style.label, on)
    }
}

private val QUAD = intArrayOf(3, 5, 6, 0)

/** Three of the player's own gems in one finish. */
@Composable
internal fun FinishCard(style: CrystalStyle, shapes: List<GemShape>, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val side = 30.dp
    val px = with(LocalDensity.current) { side.toPx() }
    val art = remember(p, style, shapes, px) { CrystalArt(p, px, style, shapes) }
    PickCard(on, onPick, modifier) {
        Canvas(Modifier.size(side * 2.9f, side * 1.7f).clearAndSetSemantics { }) {
            with(art) {
                drawGem(0f, 0f, 0)
                drawGem(px * 1.9f, 0f, 3)
                drawGem(px * .95f, px * .7f, 1)
            }
        }
        CardName(style.label, on)
    }
}

@Composable
internal fun LetterCard(style: WordTileStyle, s: AppSettings, on: Boolean, onPick: () -> Unit, modifier: Modifier) {
    val p = LocalPalette.current
    val side = 34.dp
    val sample = rememberSample(p, s.copy(wordTiles = style), with(LocalDensity.current) { side.toPx() })
    PickCard(on, onPick, modifier) {
        Canvas(Modifier.size(side * 3 + 6.dp, side + 6.dp).clearAndSetSemantics { }) {
            val pad = 3.dp.toPx()
            with(sample) {
                well(pad, pad, 3, 1, pad, 10.dp.toPx())
                for (i in 0..2) letter(pad, pad, i, 0, ABC[i])
            }
        }
        CardName(style.label, on)
    }
}

private const val ABC = "ABC"
