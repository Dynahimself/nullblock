package dev.dyna.nullblock.ui.crystal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.crystal.CrystalCut
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.ui.theme.LocalCrystalGlyphs
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** How a facet meets the light, which always falls from the upper left. */
private enum class Tone { HIGH, LIT, BODY, DIM, DARK }

/**
 * One cut as flat paths, one per tone, so a gem costs a handful of fills however many facets it
 * has. Coordinates run from -0.5 to 0.5 about the gem's centre, y down.
 */
private class Cut(private val art: CrystalArt) {
    val outline = Path()
    val tones = Array(Tone.entries.size) { Path() }
    /** The arrises between facets. */
    val ridges = Path()

    fun outline(p: FloatArray) = outline.poly(p)
    fun facet(tone: Tone, vararg p: Float) {
        if (tone != Tone.BODY) tones[tone.ordinal].poly(p)
        ridges.poly(p)
    }

    private fun Path.poly(p: FloatArray) {
        moveTo(art.at(p[0]), art.at(p[1]))
        for (i in 2 until p.size step 2) lineTo(art.at(p[i]), art.at(p[i + 1]))
        close()
    }

    /** The ring of facets between [outer] and [inner], shaded by the way each edge faces. */
    fun ring(outer: FloatArray, inner: FloatArray, softer: Boolean = false) {
        for (i in outer.indices step 2) {
            val j = (i + 2) % outer.size
            val nx = outer[j + 1] - outer[i + 1]
            val ny = outer[i] - outer[j]
            val lit = (nx * -.5f + ny * -.866f) / hypot(nx, ny)
            val tone = when {
                lit > .7f -> Tone.HIGH
                lit > .1f -> Tone.LIT
                lit > -.4f -> Tone.BODY
                lit > -.8f -> Tone.DIM
                else -> Tone.DARK
            }
            facet(if (!softer) tone else if (tone == Tone.HIGH) Tone.LIT else if (tone == Tone.DARK) Tone.DIM else tone,
                outer[i], outer[i + 1], outer[j], outer[j + 1], inner[j], inner[j + 1], inner[i], inner[i + 1])
        }
    }

    /** The flat top of the stone. Its upper left half mirrors the light. */
    fun table(p: FloatArray) {
        facet(Tone.LIT, *p)
        val n = p.size / 2
        // The lit half starts at the vertex furthest up and left.
        val first = (0 until n).minBy { p[it * 2] + p[it * 2 + 1] * 1.2f }
        val half = FloatArray((n / 2 + 1) * 2)
        for (k in 0..n / 2) {
            val v = (first - n / 4 + k + n) % n
            half[k * 2] = p[v * 2]
            half[k * 2 + 1] = p[v * 2 + 1]
        }
        tones[Tone.HIGH.ordinal].poly(half)
    }
}

private fun FloatArray.scaled(by: Float, cy: Float = 0f) = FloatArray(size) { if (it % 2 == 0) this[it] * by else cy + (this[it] - cy) * by }

private fun radial(n: Int, radius: Float, start: Double, cy: Float = 0f) = FloatArray(n * 2) {
    val a = start + it / 2 * 2 * PI / n
    if (it % 2 == 0) (radius * cos(a)).toFloat() else cy + (radius * sin(a)).toFloat()
}

/**
 * Every path and stroke for one skin at one cell size. All of it is laid out for a cell of [cell]
 * pixels at the origin and moved or scaled by the canvas, so drawing a board allocates nothing.
 * Six silhouettes carry the hue on their own. Colour only confirms it.
 */
@Stable
class CrystalArt(val palette: Palette, val cell: Float) {
    private val b = cell * .88f
    private val mid = cell / 2
    // Not "center": inside a DrawScope that name means the middle of the whole canvas.
    private val pivot = Offset(mid, mid)
    internal fun at(v: Float) = mid + b * v
    private fun spot(x: Float, y: Float) = Offset(at(x), at(y))

    private val arris = Stroke((b * .016f).coerceAtLeast(.75f), join = StrokeJoin.Round)
    private val rim = Stroke((b * .045f).coerceAtLeast(1f), join = StrokeJoin.Round)
    private val band = Stroke(b * .075f)
    private val seat = Stroke(b * .1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val tick = Stroke(b * .06f, cap = StrokeCap.Round)
    private val tickSeat = Stroke(b * .13f, cap = StrokeCap.Round)

    private val cuts = Array(CrystalColor.entries.size) { cut(CrystalColor.entries[it].cut) }

    private fun cut(kind: CrystalCut) = Cut(this).apply {
        when (kind) {
            // Brilliant, seen from the side: crown, girdle and a deep pavilion.
            CrystalCut.DIAMOND -> {
                outline(floatArrayOf(-.28f, -.4f, .28f, -.4f, .5f, -.13f, 0f, .47f, -.5f, -.13f))
                facet(Tone.LIT, -.5f, -.13f, -.28f, -.4f, -.2f, -.13f)
                facet(Tone.HIGH, -.28f, -.4f, 0f, -.4f, -.2f, -.13f)
                facet(Tone.LIT, 0f, -.4f, .2f, -.13f, -.2f, -.13f)
                facet(Tone.BODY, 0f, -.4f, .28f, -.4f, .2f, -.13f)
                facet(Tone.DIM, .28f, -.4f, .5f, -.13f, .2f, -.13f)
                facet(Tone.BODY, -.5f, -.13f, -.2f, -.13f, 0f, .47f)
                facet(Tone.LIT, -.2f, -.13f, .2f, -.13f, 0f, .47f)
                facet(Tone.DARK, .2f, -.13f, .5f, -.13f, 0f, .47f)
            }
            CrystalCut.HEX -> {
                val edge = radial(6, .495f, -PI / 2)
                outline(edge)
                ring(edge, edge.scaled(.6f))
                table(edge.scaled(.6f))
            }
            // A pear: one sharp tip over a round belly.
            CrystalCut.TEARDROP -> {
                val edge = FloatArray(20)
                edge[1] = -.5f
                for (i in 0..8) {
                    val a = Math.toRadians(-33.0 + 246.0 * i / 8)
                    edge[2 + i * 2] = (.355 * cos(a)).toFloat()
                    edge[3 + i * 2] = .125f + (.355 * sin(a)).toFloat()
                }
                outline(edge)
                ring(edge, edge.scaled(.55f, .1f))
                table(edge.scaled(.55f, .1f))
            }
            // Step cut: a square stone with cropped corners and concentric terraces.
            CrystalCut.OCTAGON -> {
                val edge = floatArrayOf(-.25f, -.45f, .25f, -.45f, .45f, -.25f, .45f, .25f, .25f, .45f, -.25f, .45f,
                    -.45f, .25f, -.45f, -.25f)
                outline(edge)
                ring(edge, edge.scaled(.74f))
                ring(edge.scaled(.74f), edge.scaled(.46f), softer = true)
                table(edge.scaled(.46f))
            }
            // A natural prism standing on its point, three faces towards the viewer.
            CrystalCut.PRISM_BAR -> {
                outline(floatArrayOf(-.02f, -.5f, .29f, -.27f, .29f, .24f, .02f, .5f, -.29f, .24f, -.29f, -.27f))
                facet(Tone.HIGH, -.29f, -.27f, -.02f, -.5f, -.12f, -.18f)
                facet(Tone.LIT, -.02f, -.5f, .13f, -.18f, -.12f, -.18f)
                facet(Tone.DIM, -.02f, -.5f, .29f, -.27f, .13f, -.18f)
                facet(Tone.LIT, -.29f, -.27f, -.12f, -.18f, -.12f, .3f, -.29f, .24f)
                facet(Tone.HIGH, -.12f, -.18f, -.03f, -.18f, -.12f, .12f)
                facet(Tone.BODY, -.12f, -.18f, .13f, -.18f, .13f, .3f, -.12f, .3f)
                facet(Tone.DARK, .13f, -.18f, .29f, -.27f, .29f, .24f, .13f, .3f)
                facet(Tone.BODY, -.29f, .24f, -.12f, .3f, .02f, .5f)
                facet(Tone.DIM, -.12f, .3f, .13f, .3f, .02f, .5f)
                facet(Tone.DARK, .13f, .3f, .29f, .24f, .02f, .5f)
            }
            CrystalCut.STAR -> {
                val cy = .035f
                val tips = radial(5, .53f, -PI / 2, cy)
                val dents = radial(5, .285f, -PI / 2 + PI / 5, cy)
                val edge = FloatArray(20)
                for (i in 0..4) {
                    tips.copyInto(edge, i * 4, i * 2, i * 2 + 2)
                    dents.copyInto(edge, i * 4 + 2, i * 2, i * 2 + 2)
                }
                outline(edge)
                val heart = radial(5, .15f, -PI / 2 + PI / 5, cy)
                val spokes = radial(5, .15f, -PI / 2, cy)
                val core = FloatArray(20)
                for (i in 0..4) {
                    spokes.copyInto(core, i * 4, i * 2, i * 2 + 2)
                    heart.copyInto(core, i * 4 + 2, i * 2, i * 2 + 2)
                }
                ring(edge, core)
                table(core)
            }
        }
    }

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
    private val orb = Path().apply {
        val p = radial(12, .475f, -PI / 2)
        moveTo(at(p[0]), at(p[1]))
        for (i in 2 until p.size step 2) lineTo(at(p[i]), at(p[i + 1]))
        close()
    }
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

    /** Draws at [x], [y] scaled about the cell's own centre. [color] is a CrystalColor ordinal. */
    fun DrawScope.drawGem(x: Float, y: Float, color: Int, special: CrystalSpecial = CrystalSpecial.NONE,
        scale: Float = 1f, alpha: Float = 1f) {
        withTransform({
            translate(x, y)
            if (scale != 1f) scale(scale, scale, pivot)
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
        }
    }

    private fun DrawScope.stone(color: Int, alpha: Float) {
        val p = palette
        val cut = cuts[color]
        val shade = p.crystalShades[color]
        // The pavilion shows as a darker edge under the stone.
        withTransform({ translate(0f, b * .05f) }) { drawPath(cut.outline, shade, alpha) }
        drawPath(cut.outline, p.crystals[color], alpha)
        drawPath(cut.tones[Tone.DIM.ordinal], shade, alpha * .42f)
        drawPath(cut.tones[Tone.DARK.ordinal], shade, alpha * .84f)
        drawPath(cut.tones[Tone.LIT.ordinal], p.crystalFacets[color], alpha)
        drawPath(cut.tones[Tone.HIGH.ordinal], p.crystalHighlights[color], alpha)
        drawPath(cut.ridges, p.crystalHighlights[color], alpha * .5f, arris)
        if (p.patternCues) drawPath(cut.outline, p.specular, alpha, arris)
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
        drawPath(ticks, p.plate, alpha, tickSeat)
        drawPath(ticks, p.nova, alpha, tick)
        drawCircle(p.plate, b * .32f, pivot, alpha * .92f)
        drawCircle(p.crystalShades[color], b * .23f, pivot, alpha)
        drawCircle(p.nova, b * .262f, pivot, alpha, band)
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

@Composable
fun rememberCrystalArt(cell: Float): CrystalArt {
    val palette = LocalPalette.current
    return remember(palette, cell) { CrystalArt(palette, cell) }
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
