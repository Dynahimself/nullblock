package dev.dyna.nullblock.ui.crystal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.data.CrystalStyle
import dev.dyna.nullblock.data.GemPreset
import dev.dyna.nullblock.data.GemShape
import dev.dyna.nullblock.ui.theme.LocalCrystalGlyphs
import dev.dyna.nullblock.ui.theme.LocalCrystalStyle
import dev.dyna.nullblock.ui.theme.LocalGemShapes
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin

/** The side of a pixel gem, in pixels. */
private const val GRID = 12
/** The gilt wall of a pin. */
private const val WALL = .052f

/** One fill or line of a finished stone, already placed and coloured. */
private class Layer(val path: Path, val color: Color, val alpha: Float = 1f, val stroke: Stroke? = null, val brush: Brush? = null, val drop: Float = 0f)

/**
 * Every path and stroke for one skin at one cell size. All of it is laid out for a cell of [cell]
 * pixels at the origin and moved or scaled by the canvas, so drawing a board allocates nothing.
 * Six silhouettes, one per colour and all of the player's choosing, carry the hue on their own.
 */
@Stable
class CrystalArt(val palette: Palette, val cell: Float, val style: CrystalStyle = CrystalStyle.FACETED,
    val shapes: List<GemShape> = GemPreset.CLASSIC.shapes) {
    private val b = cell * .88f
    private val mid = cell / 2
    // Not "center": inside a DrawScope that name means the middle of the whole canvas.
    private val pivot = Offset(mid, mid)
    private val foot = Offset(mid, mid + b / 2)
    internal fun at(v: Float) = mid + b * v
    private fun spot(x: Float, y: Float) = Offset(at(x), at(y))

    private val arris = Stroke((b * .016f).coerceAtLeast(.75f), join = StrokeJoin.Round)
    private val hem = Stroke((b * .03f).coerceAtLeast(1f), join = StrokeJoin.Round)
    private val rim = Stroke((b * .045f).coerceAtLeast(1f), join = StrokeJoin.Round)
    private val groove = Stroke((b * .032f).coerceAtLeast(1f), cap = StrokeCap.Round)
    private val band = Stroke(b * .075f)
    private val seat = Stroke(b * .1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val tick = Stroke(b * .06f, cap = StrokeCap.Round)
    private val tickSeat = Stroke(b * .13f, cap = StrokeCap.Round)

    // Pixels are whole device pixels wherever one is big enough to see.
    private val dot = (cell * .92f / GRID).let { if (it >= 3f) floor(it) else it }
    private val margin = ((cell - dot * GRID) / 2).let { if (dot >= 3f) floor(it) else it }

    /** Each cut on its first appearance and kept from then on. A lone glyph never pays for the other five. */
    private val stones = Array(CrystalColor.entries.size) {
        lazy(LazyThreadSafetyMode.NONE) {
            when (style) {
                CrystalStyle.FACETED -> faceted(it)
                CrystalStyle.GLOSSY_CANDY -> candy(it)
                CrystalStyle.ENAMEL_PIN -> enamel(it)
                CrystalStyle.HOLO_PRISM -> holo(it)
                CrystalStyle.PIXEL_GEM -> pixel(it)
                CrystalStyle.MINIMAL_SILK -> silk(it)
            }
        }
    }
    private val hollow = BooleanArray(stones.size) { shapes[it].hollow }

    private fun trace(loops: List<FloatArray>) = Path().apply { loops.forEach { poly(it, ::at) } }

    /**
     * The side of each part that faces [lx], [ly], up to [width] thick: what is left when a copy of the
     * part slides away from there. It tapers wherever the outline turns, and can never leave the stone.
     */
    private fun wrap(loops: List<FloatArray>, width: Float, lx: Float, ly: Float) = Path().apply {
        for (loop in loops) if (loop.size >= 6) {
            val part = trace(listOf(loop))
            val away = Path().apply { addPath(part, Offset(-lx * width * b, -ly * width * b)) }
            val rest = Path()
            if (rest.op(part, away, PathOperation.Difference)) addPath(rest)
        }
    }

    /** The dark edge a stone shows underneath, and its own hue on top. */
    private fun MutableList<Layer>.ground(i: Int, outline: Path) {
        add(Layer(outline, palette.crystalShades[i], drop = b * .05f))
        add(Layer(outline, palette.crystals[i]))
    }
    private fun MutableList<Layer>.cue(outline: Path) {
        if (palette.patternCues) add(Layer(outline, palette.specular, stroke = arris))
    }
    /** The ribs of a shell, the band of a crown and the [veins] of petals and leaves, on a surface without facets. */
    private fun MutableList<Layer>.fold(i: Int, line: Color, alpha: Float, veins: Boolean) {
        val shape = shapes[i]
        val lines = if (veins || shape == GemShape.SHELL || shape == GemShape.CROWN) shape.grooves() else emptyList()
        if (lines.isNotEmpty()) add(Layer(Path().apply {
            for (from in lines) {
                moveTo(at(from[0]), at(from[1]))
                lineTo(at(from[2]), at(from[3]))
            }
        }, line, alpha, groove))
        // Where light already runs along every petal, more lines would only crowd it. A golden eye says flower at any size.
        if (!veins && shape == GemShape.BLOSSOM) {
            add(Layer(Path().apply { addOval(Rect(pivot, b * .105f)) }, palette.crystalShades[i]))
            add(Layer(Path().apply { addOval(Rect(pivot, b * .078f)) }, palette.novaMark))
        }
    }

    private fun faceted(i: Int) = buildList {
        val p = palette
        val cut = Cut(shapes[i], ::at)
        ground(i, cut.outline)
        add(Layer(cut.tones[Tone.DIM.ordinal], p.crystalShades[i], .42f))
        add(Layer(cut.tones[Tone.DARK.ordinal], p.crystalShades[i], .84f))
        add(Layer(cut.tones[Tone.LIT.ordinal], p.crystalFacets[i]))
        add(Layer(cut.tones[Tone.HIGH.ordinal], p.crystalHighlights[i]))
        add(Layer(cut.ridges, p.crystalHighlights[i], .5f, arris))
        cue(cut.outline)
    }.toTypedArray()

    /** Boiled sugar: light pools low inside it, and wraps round the shoulder it falls on. */
    private fun candy(i: Int) = buildList {
        val p = palette
        val hue = p.crystals[i]
        val loops = shapes[i].softLoops()
        val outline = trace(loops)
        val reach = if (shapes[i].slender) .62f else 1f
        add(Layer(outline, p.crystalShades[i], drop = b * .055f))
        add(Layer(outline, hue, brush = Brush.radialGradient(0f to p.lit(hue, .42f), .5f to hue, 1f to p.shaded(hue, .3f),
            center = spot(.08f, .16f), radius = b * .66f)))
        add(Layer(wrap(loops.map { it.inset(.035f) }, .06f, .5f, .866f), p.lit(hue, .55f), .55f))
        val shoulder = loops.map { it.inset(.055f) }
        add(Layer(wrap(shoulder, .13f * reach, -.6f, -.8f), p.crystalHighlights[i], .5f))
        add(Layer(wrap(shoulder, .06f * reach, -.6f, -.8f), p.specular, .92f))
        fold(i, p.crystalShades[i], .6f, veins = false)
        cue(outline)
    }.toTypedArray()

    /** A lapel pin: a raised gilt wall around one flat pool of glaze. */
    private fun enamel(i: Int) = buildList {
        val p = palette
        val loops = shapes[i].softLoops()
        val outline = trace(loops)
        val glaze = loops.map { it.inset(WALL) }
        val field = trace(glaze)
        add(Layer(outline, p.shaded(p.gilt, .5f), drop = b * .045f))
        add(Layer(outline, p.gilt))
        add(Layer(wrap(loops, WALL, -.6f, -.8f), p.lit(p.gilt, .6f)))
        add(Layer(wrap(loops, WALL, .6f, .8f), p.shaded(p.gilt, .26f)))
        add(Layer(field, p.crystals[i]))
        add(Layer(wrap(glaze, if (shapes[i].slender) .05f else .1f, .5f, .866f), p.crystalShades[i], .5f))
        // The slash rides across the whole badge, so every part of a paw or crown catches the same light.
        add(Layer(trace(glaze.map { it.band(-.3f, -.16f, .74f, .67f) } + glaze.map { it.band(-.11f, -.07f, .74f, .67f) }), p.specular, .62f))
        // Cloisons: the same gold that walls the badge also parts its colours.
        fold(i, p.gilt, 1f, veins = false)
        add(Layer(field, p.shaded(p.gilt, .55f), .6f, arris))
        cue(outline)
    }.toTypedArray()

    /**
     * Foil under glass. One sheen runs cold and one warm, and the cut's own arrises break them up. In the
     * dark the foil shines. On paper it is ink, its hue drifting inside a dark edge, and light is kept to a glint.
     */
    private fun holo(i: Int) = buildList {
        val p = palette
        val cut = Cut(shapes[i], ::at)
        val loops = shapes[i].loops()
        val cold = p.crystalCold[i]
        val warm = p.crystalWarm[i]
        ground(i, cut.outline)
        fun sheen(tone: Color, alpha: Float, vararg edges: Float) =
            add(Layer(trace(edges.toList().chunked(2).flatMap { (from, to) -> loops.map { it.band(from, to, .6f, .8f) } }), tone, alpha))
        if (p.isLight) {
            val body = p.crystalFoil[i]
            add(Layer(cut.outline, body, brush = Brush.linearGradient(0f to cold, .2f to body, .42f to warm, .58f to body, .8f to cold,
                1f to p.crystalShades[i], start = spot(-.33f, -.44f), end = spot(.33f, .44f))))
            add(Layer(cut.tones[Tone.HIGH.ordinal], p.specular, .1f))
            add(Layer(cut.tones[Tone.DIM.ordinal], p.crystalShades[i], .22f))
            add(Layer(cut.tones[Tone.DARK.ordinal], p.crystalShades[i], .5f))
            // One glint and its echo. As through any prism, white light leaves it with a cold edge and a warm one.
            sheen(p.lit(p.prism, .4f), 1f, -.26f, -.236f, .118f, .13f)
            sheen(p.specular, .92f, -.236f, -.208f, .13f, .141f)
            sheen(p.lit(p.amp, .4f), 1f, -.208f, -.184f, .141f, .153f)
            add(Layer(cut.ridges, p.crystalHighlights[i], .5f, arris))
            add(Layer(cut.outline, p.crystalShades[i], stroke = hem))
            cue(cut.outline)
            return@buildList
        }
        sheen(cold, 1f, -.6f, -.3f, .07f, .19f)
        sheen(p.lit(cold, .55f), 1f, -.3f, -.24f, .19f, .215f)
        sheen(warm, 1f, -.24f, -.1f, .215f, .33f)
        sheen(p.lit(warm, .55f), 1f, -.1f, -.07f)
        sheen(p.crystalShades[i], .5f, .33f, .7f)
        add(Layer(cut.tones[Tone.HIGH.ordinal], p.specular, .34f))
        add(Layer(cut.tones[Tone.DARK.ordinal], p.crystalShades[i], .4f))
        add(Layer(cut.ridges, p.specular, .5f, arris))
        cue(cut.outline)
    }.toTypedArray()

    /** Twelve by twelve. Edges that face the light are bright, edges that face away are dark, and nothing is smooth. */
    private fun pixel(i: Int) = buildList {
        val p = palette
        val rows = shapes[i].pixels
        fun stone(x: Int, y: Int) = y in rows.indices && x in rows[y].indices && rows[y][x] != '.'
        fun mosaic(pick: (Int, Int) -> Boolean) = Path().apply {
            for (y in rows.indices) {
                var x = 0
                while (x < GRID) {
                    if (!stone(x, y) || !pick(x, y)) { x++; continue }
                    val from = x
                    while (x < GRID && stone(x, y) && pick(x, y)) x++
                    addRect(Rect(margin + from * dot, margin + y * dot, margin + x * dot, margin + (y + 1) * dot))
                }
            }
        }
        fun bright(x: Int, y: Int) = !stone(x, y - 1) || !stone(x - 1, y) && stone(x + 1, y)
        fun dark(x: Int, y: Int) = !stone(x, y + 1) || !stone(x + 1, y) && stone(x - 1, y)
        val all = mosaic { _, _ -> true }
        add(Layer(all, p.crystalShades[i], drop = if (dot >= 3f) floor(dot * .7f) else dot * .7f))
        add(Layer(all, p.crystals[i]))
        add(Layer(mosaic { x, y -> dark(x, y) && !bright(x, y) }, p.crystalShades[i], .62f))
        add(Layer(mosaic { x, y -> rows[y][x] == 'o' }, p.crystalShades[i], .62f))
        add(Layer(mosaic { x, y -> bright(x, y) }, p.crystalHighlights[i]))
        // White in the middle of a blossom would be a hole on a pale board.
        add(Layer(mosaic { x, y -> rows[y][x] == '*' }, if (shapes[i] == GemShape.BLOSSOM) p.novaMark else p.specular))
        val spark = spark(::stone)
        add(Layer(mosaic { x, y -> y * GRID + x == spark }, p.specular))
        if (p.patternCues) add(Layer(all, p.specular, stroke = arris))
    }.toTypedArray()

    /** The one bright pixel just inside the upper left shoulder, counted from the top left. */
    private fun spark(stone: (Int, Int) -> Boolean): Int {
        for (d in 0 until GRID * 2) for (y in 0..d) if (inside(d - y, y, stone)) return y * GRID + d - y
        return -1
    }
    private fun inside(x: Int, y: Int, stone: (Int, Int) -> Boolean) = stone(x, y) && stone(x - 1, y) && stone(x, y - 1) && stone(x + 1, y) && stone(x, y + 1)

    /** Satin: one slow fall of light and a soft edge. */
    private fun silk(i: Int) = buildList {
        val p = palette
        val hue = p.crystals[i]
        val loops = shapes[i].softLoops()
        val outline = trace(loops)
        add(Layer(outline, p.crystalShades[i], .7f, drop = b * .04f))
        add(Layer(outline, hue, brush = Brush.linearGradient(0f to p.lit(hue, .34f), .5f to hue, 1f to p.shaded(hue, .22f),
            start = spot(-.3f, -.45f), end = spot(.3f, .45f))))
        fold(i, p.crystalShades[i], .6f, veins = true)
        add(Layer(wrap(loops, .07f, -.5f, -.866f), p.crystalHighlights[i], .4f))
        add(Layer(wrap(loops, .028f, -.5f, -.866f), p.crystalHighlights[i], .75f))
        cue(outline)
    }.toTypedArray()

    private val chevrons = Path().apply {
        for (s in intArrayOf(-1, 1)) {
            moveTo(at(.555f * s), at(0f))
            lineTo(at(.37f * s), at(-.17f))
            lineTo(at(.43f * s), at(0f))
            lineTo(at(.37f * s), at(.17f))
            close()
        }
    }

    private fun flare(points: Int, outer: Float, inner: Float, turn: Double) = Path().apply {
        for (i in 0 until points * 2) {
            val r = if (i % 2 == 0) outer else inner
            val a = turn + i * PI / points
            val x = at((r * cos(a)).toFloat())
            val y = at((r * sin(a)).toFloat())
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    private val flare = flare(4, .235f, .06f, -PI / 2)
    private val glint = flare(4, .165f, .06f, -PI / 4)
    private val ticks = Path().apply {
        for (i in 0..3) {
            val a = PI / 4 + i * PI / 2
            moveTo(at((.41 * cos(a)).toFloat()), at((.41 * sin(a)).toFloat()))
            lineTo(at((.51 * cos(a)).toFloat()), at((.51 * sin(a)).toFloat()))
        }
    }

    // The prism orb: twelve crown facets in six hues, and a star of light where they meet.
    private fun crown(from: Float, to: Float, steps: Int) = Array(12) { i ->
        Path().apply {
            val a = -PI / 2 + i * PI / 6
            val z = a + PI / 6 * steps
            moveTo(at((from * cos(a)).toFloat()), at((from * sin(a)).toFloat()))
            lineTo(at((from * cos(z)).toFloat()), at((from * sin(z)).toFloat()))
            lineTo(at((to * cos((a + z) / 2)).toFloat()), at((to * sin((a + z) / 2)).toFloat()))
            close()
        }
    }
    private val orb = trace(listOf(radial(12, .475f, -PI / 2)))
    private val petals = Array(12) { i ->
        Path().apply {
            val a = -PI / 2 + i * PI / 6
            val z = a + PI / 6
            moveTo(at((.475 * cos(a)).toFloat()), at((.475 * sin(a)).toFloat()))
            lineTo(at((.475 * cos(z)).toFloat()), at((.475 * sin(z)).toFloat()))
            lineTo(at((.12 * cos(z)).toFloat()), at((.12 * sin(z)).toFloat()))
            lineTo(at((.12 * cos(a)).toFloat()), at((.12 * sin(a)).toFloat()))
            close()
        }
    }
    private val bevels = crown(.475f, .3f, 1)
    private val heart = flare(6, .24f, .12f, -PI / 2)

    /** A thrown splinter, one cell across, drawn about its own centre. */
    internal val shard = Path().apply {
        moveTo(0f, -cell / 2)
        lineTo(cell * .24f, -cell * .06f)
        lineTo(0f, cell / 2)
        lineTo(-cell * .2f, cell * .04f)
        close()
    }
    internal val shardLight = Path().apply {
        moveTo(0f, -cell / 2)
        lineTo(0f, cell / 2)
        lineTo(-cell * .2f, cell * .04f)
        close()
    }
    /** A four-point twinkle, one cell across. */
    internal val sparkle = Path().apply {
        for (i in 0 until 8) {
            val r = cell * if (i % 2 == 0) .5f else .1f
            val a = i * PI / 4 - PI / 2
            val x = (r * cos(a)).toFloat()
            val y = (r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    /**
     * Draws at [x], [y] scaled about the cell's own centre. [color] is a CrystalColor ordinal. [squash]
     * flattens the gem against the floor of its cell, or with [across] against its side, and keeps its
     * bulk. Below zero it stretches. A [gleam] from 0 to 1 is a glint on its way across the stone.
     */
    fun DrawScope.drawGem(x: Float, y: Float, color: Int, special: CrystalSpecial = CrystalSpecial.NONE,
        scale: Float = 1f, alpha: Float = 1f, squash: Float = 0f, across: Boolean = false, gleam: Float = -1f) {
        // Pixel art may only ever stand on whole pixels, even while it falls. Only a jolt bends that.
        val snap = style == CrystalStyle.PIXEL_GEM && scale == 1f && squash == 0f && dot >= 3f
        withTransform({
            if (snap) translate(round(x), round(y)) else translate(x, y)
            if (scale != 1f) scale(scale, scale, pivot)
            if (squash != 0f) {
                if (across) scale(1 - squash, 1 + .7f * squash, pivot) else scale(1 + .7f * squash, 1 - squash, foot)
            }
        }) {
            if (special == CrystalSpecial.PRISM) prism(color, alpha) else {
                stone(color, alpha)
                when (special) {
                    CrystalSpecial.BEAM_H -> beam(color, alpha)
                    CrystalSpecial.BEAM_V -> withTransform({ rotate(90f, pivot) }) { beam(color, alpha) }
                    CrystalSpecial.NOVA -> nova(color, alpha)
                    else -> Unit
                }
            }
            if (gleam > 0f && gleam < 1f) gleam(if (special == CrystalSpecial.PRISM) orb else stones[color].value[0].path, gleam, alpha)
        }
    }

    /** One broad ray and its echo cross the stone from the left, and never leave its outline. */
    private fun DrawScope.gleam(outline: Path, t: Float, alpha: Float) {
        val x = at(-.95f + 1.9f * t)
        withTransform({
            clipPath(outline)
            rotate(24f, pivot)
        }) {
            drawRect(palette.specular, Offset(x - b * .15f, -cell), Size(b * .26f, cell * 3), alpha * .62f)
            drawRect(palette.specular, Offset(x + b * .17f, -cell), Size(b * .07f, cell * 3), alpha * .5f)
        }
    }

    private fun DrawScope.stone(color: Int, alpha: Float) {
        val layers = stones[color].value
        for (i in layers.indices) {
            val layer = layers[i]
            if (layer.drop == 0f) layer(layer, alpha) else withTransform({ translate(0f, layer.drop) }) { layer(layer, alpha) }
        }
    }

    private fun DrawScope.layer(layer: Layer, alpha: Float) {
        val style = layer.stroke ?: Fill
        if (layer.brush == null) drawPath(layer.path, layer.color, alpha * layer.alpha, style)
        else drawPath(layer.path, layer.brush, alpha * layer.alpha, style)
    }

    /** A cleavage plane of light through the stone, open at the ends it will fire from. */
    private fun DrawScope.beam(color: Int, alpha: Float) {
        val p = palette
        drawRoundRect(p.plate, spot(-.5f, -.155f), Size(b, b * .31f), CornerRadius(b * .1f), alpha = alpha * .86f)
        drawPath(chevrons, p.plate, alpha, seat)
        drawRoundRect(p.crystals[color], spot(-.45f, -.095f), Size(b * .9f, b * .19f), CornerRadius(b * .095f), alpha = alpha)
        drawRoundRect(p.specular, spot(-.42f, -.042f), Size(b * .84f, b * .084f), CornerRadius(b * .042f), alpha = alpha)
        drawPath(chevrons, p.specular, alpha)
    }

    /** A core of the stone's own hue under pressure: ring, flare, and a tick at every corner it will reach. */
    private fun DrawScope.nova(color: Int, alpha: Float) {
        val p = palette
        // A crescent or a paw has nothing in the middle, so the core brings a collar of stone along.
        if (hollow[color]) {
            drawCircle(p.crystalShades[color], b * .39f, pivot, alpha)
            drawCircle(p.crystals[color], b * .37f, pivot, alpha)
        }
        drawPath(ticks, p.plate, alpha, tickSeat)
        drawPath(ticks, p.novaMark, alpha, tick)
        drawCircle(p.plate, b * .32f, pivot, alpha * .92f)
        drawCircle(p.crystalShades[color], b * .23f, pivot, alpha)
        drawCircle(p.novaMark, b * .262f, pivot, alpha, band)
        drawPath(glint, p.ember, alpha)
        drawPath(flare, p.specular, alpha)
    }

    /** Six hues around one light. The rim keeps the hue that forged it, which it fires when struck. */
    private fun DrawScope.prism(color: Int, alpha: Float) {
        val p = palette
        withTransform({ translate(0f, b * .05f) }) { drawPath(orb, p.crystalShades[color], alpha) }
        drawPath(orb, p.plate, alpha)
        for (i in petals.indices) {
            drawPath(petals[i], if (i % 2 == 0) p.crystals[i / 2] else p.crystalFacets[i / 2], alpha)
            drawPath(bevels[i], if (i in 3..7) p.crystalShades[i / 2] else p.crystalHighlights[i / 2], alpha * .85f)
        }
        drawPath(orb, p.crystalHighlights[color], alpha, rim)
        drawCircle(p.plate, b * .2f, pivot, alpha * .55f)
        drawPath(heart, p.specular, alpha)
    }
}

/** The player's own gems at any size, each size cut once per theme and shared by everything that shows it. */
@Composable
fun rememberCrystalArt(cell: Float): CrystalArt {
    val palette = LocalPalette.current
    val style = LocalCrystalStyle.current
    val shapes = LocalGemShapes.current
    return remember(palette, style, shapes, cell) { CrystalArt(palette, cell, style, shapes) }
}

/** One gem in a fixed square, for lists, rules and summaries. */
@Composable
fun CrystalGlyph(color: CrystalColor, side: Dp, modifier: Modifier = Modifier, special: CrystalSpecial = CrystalSpecial.NONE) {
    val px = with(LocalDensity.current) { side.toPx() }
    val glyphs = LocalCrystalGlyphs.current
    val art = remember(glyphs, px) { glyphs?.get(px) } ?: rememberCrystalArt(px)
    Canvas(modifier.size(side)) {
        with(art) { drawGem(0f, 0f, color.ordinal, special) }
    }
}
