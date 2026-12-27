package dev.dyna.nullblock.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.drawscope.withTransform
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
import dev.dyna.nullblock.engine.SpecialTileType
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.crystal.CrystalArt
import dev.dyna.nullblock.ui.crystal.CrystalFxController
import dev.dyna.nullblock.ui.crystal.swapped
import dev.dyna.nullblock.ui.game.BlockArt
import dev.dyna.nullblock.ui.game.BlockJuice
import dev.dyna.nullblock.ui.game.TileToss
import dev.dyna.nullblock.ui.game.backOut
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.WordArt
import dev.dyna.nullblock.ui.words.WordFxController
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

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
    fun DrawScope.ground(left: Float, top: Float, col: Int, row: Int) {
        if (word.tiles.style == WordTileStyle.CLEAN_INK) with(floor) { slot(left, top, col, row, cell) }
        else with(word.tiles) { tile(left + col * cell, top + row * cell, row * 5 + col, (row + col) % 2 == 1) }
    }
    fun DrawScope.letter(left: Float, top: Float, col: Int, row: Int, letter: Char) {
        ground(left, top, col, row)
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

/** The four dials that decide how things move. */
@Immutable
private data class Dials(val juice: JuiceLevel, val block: FxIntensity, val crystal: CrystalFxDensity, val words: WordFxDensity)

/**
 * The motion just chosen, on the samples of the showcase, for the games that it changes: three tiles land and are cleared,
 * three pairs of gems trade places and trade back, three letters are found. Its numbers are the games' own. It begins
 * and ends with everything in its place, and its clock runs from 0 to [REEL_MS].
 */
@Stable
private class Reel(from: Dials, to: Dials) {
    private val blocks = BlockJuice.of(to.juice, to.block).let { new ->
        // Where the effect level already holds the game back, more juice changes nothing, and nothing pretends it does.
        if (new !== BlockJuice.of(from.juice, from.block) || from.block != to.block) new else null
    }
    private val plain = to.block == FxIntensity.MINIMAL
    private val gems = if (from.crystal != to.crystal || from.juice != to.juice && to.crystal != CrystalFxDensity.OFF) gemsOf(to) else null
    private val swapMs = CrystalFxController.tiers[to.crystal.ordinal].swap * gemsOf(to).swap
    private val words = if (from.words != to.words || from.juice != to.juice && to.words != WordFxDensity.OFF) wordsOf(to) else null
    private val toss = TileToss().apply { for (i in 0..2) add(i, 0, SpecialTileType.NONE, 0, 1, 0, 0f, THROW) }

    fun DrawScope.play(sample: SampleArt, left: Float, top: Float, now: Float) {
        // The whole floor first: nothing on it may cover what has left its own cell.
        with(sample) {
            for (i in 0..5) with(floor) { slot(left, top, i, 1, cell) }
            for (i in 0..2) ground(left, top, 3 + i, 0)
        }
        for (i in 0..5) gem(sample, i, left, top, now)
        for (i in 0..2) letter(sample, i, left, top, now)
        for (i in 0..2) block(sample, i, left, top, now)
    }

    private fun DrawScope.block(sample: SampleArt, i: Int, left: Float, top: Float, now: Float) {
        val juice = blocks
        val cell = sample.cell
        val x = left + (i + .5f) * cell
        val y = top + .5f * cell
        if (juice == null) return tile(sample, i, x, y, 0f, 1f, 1f)
        val gone = now - CLEAR_AT - if (plain) 0f else i * 70f
        if (gone <= 0f) return tile(sample, i, x, y, 0f, juice.settle(now), 1f)
        val flies = juice.toss > 0f
        val t = gone / if (flies) TileToss.FLIGHT_MS else 200f
        if (t >= 1f) {
            val back = ((now - BACK_AT - i * 60f) / 240f).coerceIn(0f, 1f)
            if (back > 0f) tile(sample, i, x, y, 0f, if (juice.landMs > 0f) backOut(back).coerceAtLeast(.02f) else 1f, min(1f, back * 2))
        } else if (flies) {
            tile(sample, i, x + toss.x(i, gone) * cell, y + toss.y(i, gone) * cell, toss.turn(i, gone), 1.2f - .5f * t, min(1f, 3 * (1 - t)))
        } else {
            tile(sample, i, x, y, 0f, if (plain) 1f else if (t < .25f) 1 + (.36f + 4 * juice.swell) * t else (1.09f + juice.swell) * (1 - t) / .75f, 1 - t)
        }
    }

    private fun DrawScope.tile(sample: SampleArt, i: Int, x: Float, y: Float, turn: Float, scale: Float, alpha: Float) = withTransform({
        translate(x, y)
        rotate(turn, Offset.Zero)
    }) { with(sample.block) { drawTile(-cell / 2, -cell / 2, SHOWN[i], scale = scale, alpha = alpha) } }

    private fun DrawScope.letter(sample: SampleArt, i: Int, left: Float, top: Float, now: Float) {
        val juice = words
        val cell = sample.cell
        val swing = if (juice == null || juice.hopMs <= 0f) 0f else juice.swing((now - FIND_AT - i * 90f) / juice.hopMs)
        val x = left + (3.5f + i) * cell
        val y = top + .5f * cell
        val rise = if (juice == null) 0f else if (juice.leap > 0f) juice.leap * max(0f, swing) else .7f * juice.hop * swing
        withTransform({
            translate(x, y - rise * cell)
            rotate(if (juice == null) 0f else juice.tumble * swing * if (i % 2 == 0) 1f else -1f, Offset.Zero)
        }) { with(sample.word.letters) { letter(FUN[i], 0f, 0f, sample.word.tiles.ink, scale = 1 + (juice?.hop ?: 0f) * swing) } }
    }

    private fun DrawScope.gem(sample: SampleArt, i: Int, left: Float, top: Float, now: Float) {
        val juice = gems
        val cell = sample.cell
        var x = 0f
        var bow = 0f
        if (juice != null) {
            val way = if (i % 2 == 0) 1f else -1f
            val start = i / 2 * 130f
            val home = now >= RETURN_AT + start
            val t = ((now - start - if (home) RETURN_AT else SWAP_AT) / swapMs).coerceIn(0f, 1f)
            val along = swapped(t, juice.spring, true)
            x = way * if (home) 1 - along else along
            bow = juice.arc * way * (if (home) -1 else 1) * sin(t * PI.toFloat())
        }
        with(sample.gem) { drawGem(left + (i + x) * cell, top + (1 - bow) * cell, i, scale = 1 + .8f * bow) }
    }

    companion object {
        const val REEL_MS = 1560
        private const val THROW = .62f
        private const val SWAP_AT = 80f
        private const val CLEAR_AT = 300f
        private const val FIND_AT = 420f
        private const val RETURN_AT = 900f
        private const val BACK_AT = 1180f

        private fun gemsOf(d: Dials) = CrystalFxController.juices[if (d.crystal == CrystalFxDensity.OFF) 0 else d.juice.ordinal]
        private fun wordsOf(d: Dials) = WordFxController.juices[if (d.words == WordFxDensity.OFF) 0 else d.juice.ordinal]
    }
}

/** The one reel of a settings screen. At rest it holds nothing, so the showcase draws no frame it does not need. */
@Stable
private class Demo(var shown: Dials) {
    var reel by mutableStateOf<Reel?>(null)
    val clock = Animatable(0f)
}

/**
 * The whole current look at a glance: three blocks, three letters and all six gems on the chosen floor. It never scrolls
 * away, so a new choice of motion is played on it, once.
 */
@Composable
internal fun Showcase(s: AppSettings, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val side = 30.dp
    val sample = rememberSample(p, s, with(LocalDensity.current) { side.toPx() })
    val dials = Dials(s.juice, s.fxIntensity, s.crystalFx, s.wordFx)
    val demo = remember { Demo(dials) }
    LaunchedEffect(dials) {
        if (demo.shown == dials) return@LaunchedEffect
        val reel = Reel(demo.shown, dials)
        demo.shown = dials
        demo.clock.snapTo(0f)
        demo.reel = reel
        try {
            demo.clock.animateTo(Reel.REEL_MS.toFloat(), tween(Reel.REEL_MS, easing = LinearEasing))
        } finally {
            demo.reel = null
        }
    }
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
                demo.reel?.let { reel -> return@Canvas with(reel) { play(sample, pad, pad, demo.clock.value) } }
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
