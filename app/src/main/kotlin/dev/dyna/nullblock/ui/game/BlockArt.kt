package dev.dyna.nullblock.ui.game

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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import dev.dyna.nullblock.data.BlockStyle
import dev.dyna.nullblock.engine.PieceDef
import dev.dyna.nullblock.engine.SpecialTileType
import dev.dyna.nullblock.engine.TrayPiece
import dev.dyna.nullblock.ui.theme.LocalBlockStyle
import dev.dyna.nullblock.ui.theme.LocalGlyphArt
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Strokes and paths for one skin at one tile size. Everything is laid out for a tile of
 * [cell] pixels at the origin and moved or scaled by the canvas, so drawing allocates nothing.
 */
@Stable
class BlockArt(val palette: Palette, val style: BlockStyle, val cell: Float) {
    private val gap = (cell * .035f).coerceAtLeast(.5f)
    private val b = cell - 2 * gap
    private val origin = Offset(gap, gap)
    private val full = Size(b, b)
    private val radius = CornerRadius(b * .2f)
    /** How round this texture's outline is, as a share of the tile, for light that falls on a whole tile. */
    val roundness = when (style) {
        BlockStyle.GLOSSY_JELLY -> .34f
        BlockStyle.MINIMAL_FLAT -> .15f
        BlockStyle.WOOD_GRAIN, BlockStyle.MARBLE_STONE -> .12f
        BlockStyle.QUILT_SOFT -> .1f
        BlockStyle.BEVEL_TACTILE, BlockStyle.CRYSTAL_GLASS, BlockStyle.NEON_WIRE -> .2f
    }
    private val edge = b * .065f
    private val lip = b * .085f
    private val hairline = Stroke((b * .035f).coerceAtLeast(1f))
    private val wire = Stroke(b * .065f)
    private val accentLine = Stroke(b * .055f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val cue = Stroke(b * .1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val glyph = Stroke(b * .085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val fine = Stroke(b * .045f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val thread = Stroke(b * .03f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val armorBand = Stroke(b * .13f, join = StrokeJoin.Miter)
    private val armorLine = Stroke(b * .035f, join = StrokeJoin.Miter)
    private val fractureDark = Stroke(b * .1f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
    private val fractureLight = Stroke(b * .03f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)

    private val plate = palette.plate

    // What this texture makes of each hue: the body, the light on it, the shadow under it and its grain.
    private val bodies = when (style) {
        BlockStyle.WOOD_GRAIN -> palette.blocks.map { palette.wooden(it) }
        BlockStyle.MARBLE_STONE -> palette.blocks.map(palette::stony)
        else -> palette.blocks
    }
    private val worked = style == BlockStyle.WOOD_GRAIN || style == BlockStyle.MARBLE_STONE
    private val lights = if (worked) bodies.map { palette.lit(it, .36f) } else palette.highlights
    private val darks = when (style) {
        BlockStyle.WOOD_GRAIN -> palette.blocks.map { palette.shaded(palette.wooden(it, .55f), .38f) }
        BlockStyle.MARBLE_STONE -> bodies.map { palette.shaded(it, .42f) }
        else -> palette.shades
    }
    private val grains = when (style) {
        // Paint wears thin along the grain, and the oak comes through.
        BlockStyle.WOOD_GRAIN -> palette.blocks.map { palette.shaded(palette.wooden(it, .5f), .2f) }
        BlockStyle.MARBLE_STONE -> bodies.map { palette.lit(it, .62f) }
        BlockStyle.QUILT_SOFT -> bodies.map { palette.shaded(it, .22f) }
        else -> emptyList()
    }
    /** One gradient per hue, sized once, so its shader is built once. */
    private val glows = when (style) {
        // Light falling inward from the wire.
        BlockStyle.NEON_WIRE -> palette.blocks.map {
            Brush.radialGradient(.3f to it.copy(alpha = 0f), .7f to it.copy(alpha = .16f), 1f to it.copy(alpha = .46f),
                center = Offset(gap + b / 2, gap + b / 2), radius = b * .68f)
        }
        // Light that went in at the top and pools in the jelly's foot.
        BlockStyle.GLOSSY_JELLY -> palette.blocks.map {
            Brush.verticalGradient(0f to palette.lit(it, .16f), .5f to it, .72f to it, 1f to palette.lit(it, .42f),
                startY = gap, endY = gap + b)
        }
        // Frost gathers in the middle of the glass and leaves its rim clear.
        BlockStyle.CRYSTAL_GLASS -> palette.blocks.map {
            Brush.radialGradient(0f to palette.lit(it, .3f).copy(alpha = if (palette.isLight) .9f else .78f),
                .6f to it.copy(alpha = if (palette.isLight) .82f else .56f), 1f to it.copy(alpha = if (palette.isLight) .66f else .3f),
                center = Offset(gap + b * .46f, gap + b * .44f), radius = b * .74f)
        }
        // A cushion is fullest in the middle.
        BlockStyle.QUILT_SOFT -> palette.blocks.map {
            Brush.radialGradient(0f to palette.lit(it, .26f), .62f to it, 1f to palette.shaded(it, .14f),
                center = Offset(gap + b * .42f, gap + b * .38f), radius = b * .78f)
        }
        else -> emptyList()
    }

    private fun at(x: Float, y: Float) = Offset(gap + b * x, gap + b * y)
    private fun Path.poly(vararg p: Float) {
        moveTo(gap + b * p[0], gap + b * p[1])
        for (i in 2 until p.size step 2) lineTo(gap + b * p[i], gap + b * p[i + 1])
    }

    private val corners = Path().apply {
        poly(.25f, .37f, .25f, .25f, .37f, .25f)
        poly(.75f, .63f, .75f, .75f, .63f, .75f)
    }
    private val star = Path().apply {
        for (i in 0 until 16) {
            val r = when {
                i % 2 == 1 -> .115f
                i % 4 == 0 -> .345f
                else -> .235f
            }
            val a = i * PI / 8 - PI / 2
            val p = at(.5f + r * cos(a).toFloat(), .5f + r * sin(a).toFloat())
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    private val diamond = Path().apply {
        poly(.5f, .27f, .73f, .5f, .5f, .73f, .27f, .5f)
        close()
    }
    private val beams = Path().apply {
        poly(.5f, .02f, .5f, .2f)
        poly(.5f, .8f, .5f, .98f)
        poly(.02f, .5f, .2f, .5f)
        poly(.8f, .5f, .98f, .5f)
    }
    private val crystal = Path().apply {
        poly(.3f, .14f, .7f, .14f, .92f, .4f, .7f, .86f, .3f, .86f, .08f, .4f)
        close()
    }
    private val timesTwo = Path().apply {
        poly(.24f, .42f, .42f, .62f)
        poly(.42f, .42f, .24f, .62f)
        moveTo(gap + b * .55f, gap + b * .42f)
        cubicTo(gap + b * .56f, gap + b * .27f, gap + b * .78f, gap + b * .29f, gap + b * .74f, gap + b * .45f)
        cubicTo(gap + b * .72f, gap + b * .53f, gap + b * .6f, gap + b * .59f, gap + b * .55f, gap + b * .67f)
        lineTo(gap + b * .77f, gap + b * .67f)
    }
    private val chamfer = Path().apply {
        poly(.25f, .065f, .75f, .065f, .935f, .25f, .935f, .75f, .75f, .935f, .25f, .935f, .065f, .75f, .065f, .25f)
        close()
    }
    private val fracture = Path().apply {
        poly(.86f, .04f, .62f, .27f, .7f, .39f, .4f, .53f, .5f, .66f, .12f, .97f)
        poly(.7f, .39f, .97f, .52f)
        poly(.4f, .53f, .05f, .44f)
    }

    // Shapes of the textures. Each is laid out only for the style that draws it.

    private fun shape(vararg of: BlockStyle, draw: Path.() -> Unit) = Path().apply { if (style in of) draw() }
    private fun Path.move(x: Float, y: Float) = moveTo(gap + b * x, gap + b * y)
    private fun Path.quad(cx: Float, cy: Float, x: Float, y: Float) =
        quadraticTo(gap + b * cx, gap + b * cy, gap + b * x, gap + b * y)
    private fun Path.cubic(ax: Float, ay: Float, bx: Float, by: Float, x: Float, y: Float) =
        cubicTo(gap + b * ax, gap + b * ay, gap + b * bx, gap + b * by, gap + b * x, gap + b * y)

    /** The window's reflection on a jelly: it follows the top edge and sags in the middle. */
    private val gloss = shape(BlockStyle.GLOSSY_JELLY) {
        move(.13f, .33f)
        cubic(.13f, .19f, .2f, .125f, .34f, .125f)
        cubic(.44f, .12f, .56f, .12f, .66f, .125f)
        cubic(.8f, .125f, .87f, .19f, .87f, .33f)
        cubic(.87f, .39f, .8f, .4f, .74f, .365f)
        cubic(.6f, .3f, .4f, .3f, .26f, .365f)
        cubic(.2f, .4f, .13f, .39f, .13f, .33f)
        close()
    }
    /** Light caught under the belly. */
    private val bounce = shape(BlockStyle.GLOSSY_JELLY) {
        move(.23f, .8f)
        quad(.5f, .885f, .77f, .8f)
    }

    /** Year rings parting around a knot. Four boards, so neighbouring colours are never sawn alike. */
    private val planks = Array(4) { board ->
        shape(BlockStyle.WOOD_GRAIN) {
            val kx = floatArrayOf(.66f, .3f, .4f, .72f)[board]
            val ky = floatArrayOf(.36f, .6f, .3f, .66f)[board]
            val lean = floatArrayOf(.12f, -.13f, -.08f, .1f)[board]
            for (line in 0 until 6) {
                val rest = .16f + line * .135f
                val side = if (rest < ky) -1f else 1f
                val push = .1f * max(0f, 1f - abs(rest - ky) / .34f)
                var px = 0f
                var py = 0f
                for (k in 0..12) {
                    val x = .1f + .8f * k / 12
                    val near = (x - kx) / .17f
                    val y = (rest + lean * (x - .5f) + side * push * exp(-near * near)).coerceIn(.105f, .85f)
                    if (k == 0) move(x, y) else quad(px, py, (px + x) / 2, (py + y) / 2)
                    px = x
                    py = y
                }
            }
            for (r in floatArrayOf(.035f, .085f)) addOval(Rect(gap + b * (kx - r * 1.25f), gap + b * (ky + lean * (kx - .5f) - r * .8f),
                gap + b * (kx + r * 1.25f), gap + b * (ky + lean * (kx - .5f) + r * .8f)))
        }
    }

    /** Mineral veins, and the finer cracks that run off them. */
    private val veins = Array(4) { block ->
        shape(BlockStyle.MARBLE_STONE) {
            when (block) {
                0 -> {
                    move(.13f, .62f)
                    cubic(.3f, .58f, .3f, .4f, .47f, .42f)
                    cubic(.62f, .44f, .66f, .26f, .87f, .24f)
                }
                1 -> {
                    move(.3f, .13f)
                    cubic(.32f, .3f, .5f, .32f, .5f, .5f)
                    cubic(.5f, .66f, .7f, .68f, .74f, .87f)
                }
                2 -> {
                    move(.13f, .32f)
                    cubic(.32f, .3f, .42f, .46f, .56f, .52f)
                    cubic(.7f, .58f, .72f, .72f, .87f, .74f)
                }
                else -> {
                    move(.7f, .13f)
                    cubic(.66f, .3f, .5f, .32f, .46f, .5f)
                    cubic(.42f, .66f, .28f, .68f, .22f, .87f)
                }
            }
        }
    }
    private val cracks = Array(4) { block ->
        shape(BlockStyle.MARBLE_STONE) {
            when (block) {
                0 -> {
                    move(.47f, .42f)
                    cubic(.52f, .56f, .66f, .6f, .7f, .87f)
                    move(.28f, .5f)
                    quad(.24f, .32f, .3f, .13f)
                }
                1 -> {
                    move(.5f, .5f)
                    cubic(.36f, .56f, .28f, .7f, .13f, .72f)
                    move(.48f, .4f)
                    quad(.68f, .36f, .87f, .4f)
                }
                2 -> {
                    move(.42f, .44f)
                    cubic(.44f, .3f, .6f, .26f, .64f, .13f)
                    move(.58f, .54f)
                    quad(.42f, .7f, .36f, .87f)
                }
                else -> {
                    move(.46f, .5f)
                    cubic(.62f, .54f, .7f, .68f, .87f, .7f)
                    move(.5f, .38f)
                    quad(.3f, .36f, .13f, .4f)
                }
            }
        }
    }
    /** A block cut with a chisel: four sloped faces around a flat one, each turned to the light its own way. */
    private fun slope(vararg p: Float) = shape(BlockStyle.MARBLE_STONE) {
        poly(*p)
        close()
    }
    private val stone = slope(.08f, 0f, .92f, 0f, 1f, .08f, 1f, .92f, .92f, 1f, .08f, 1f, 0f, .92f, 0f, .08f)
    private val slopeTop = slope(.08f, 0f, .92f, 0f, .87f, .115f, .13f, .115f)
    private val slopeLeft = slope(0f, .08f, .115f, .13f, .115f, .85f, 0f, .92f)
    private val slopeRight = slope(1f, .08f, .885f, .13f, .885f, .85f, 1f, .92f)
    private val slopeFoot = slope(.08f, 1f, .92f, 1f, .87f, .87f, .13f, .87f)
    private val sheen = slope(.115f, .115f, .6f, .115f, .115f, .6f)

    /** A stuffed square: its sides belly out between pinched corners. */
    private val cushion = shape(BlockStyle.QUILT_SOFT) {
        move(.11f, .035f)
        quad(.5f, -.03f, .89f, .035f)
        quad(.985f, .015f, .965f, .11f)
        quad(1.03f, .5f, .965f, .89f)
        quad(.985f, .985f, .89f, .965f)
        quad(.5f, 1.03f, .11f, .965f)
        quad(.015f, .985f, .035f, .89f)
        quad(-.03f, .5f, .035f, .11f)
        quad(.015f, .015f, .11f, .035f)
        close()
    }
    private val stitches = shape(BlockStyle.QUILT_SOFT) {
        for (i in 0 until 5) {
            val from = .175f + i * .137f
            val to = from + .078f
            poly(from, .125f, to, .125f)
            poly(from, .875f, to, .875f)
            poly(.125f, from, .125f, to)
            poly(.875f, from, .875f, to)
        }
    }
    /** Folds drawn in towards the button. Each is widest where it starts. */
    private val tucks = shape(BlockStyle.QUILT_SOFT) {
        for (sx in SIDES) for (sy in SIDES) {
            move(.5f, .5f)
            quad(.5f + sx * .17f, .5f + sy * .105f, .5f + sx * .27f, .5f + sy * .27f)
            quad(.5f + sx * .105f, .5f + sy * .17f, .5f, .5f)
            close()
        }
    }

    /** Diagonal light through a pane, one broad ray and one narrow. */
    private val rays = shape(BlockStyle.CRYSTAL_GLASS) {
        poly(.075f, .52f, .52f, .075f, .74f, .075f, .075f, .74f)
        close()
        poly(.12f, .885f, .885f, .12f, .92f, .19f, .19f, .92f)
        close()
    }
    /** The far corner, where the pane bends the light away. */
    private val refraction = shape(BlockStyle.CRYSTAL_GLASS) {
        move(.93f, .4f)
        lineTo(gap + b * .93f, gap + b * .8f)
        quad(.93f, .93f, .8f, .93f)
        lineTo(gap + b * .4f, gap + b * .93f)
        quad(.76f, .76f, .93f, .4f)
        close()
    }
    private val glint = shape(BlockStyle.CRYSTAL_GLASS) {
        move(.14f, .4f)
        lineTo(gap + b * .14f, gap + b * .25f)
        quad(.14f, .14f, .25f, .14f)
        lineTo(gap + b * .4f, gap + b * .14f)
    }

    /** Draws at [x], [y] scaled about the tile's own centre. */
    fun DrawScope.drawTile(x: Float, y: Float, color: Int, special: SpecialTileType = SpecialTileType.NONE,
        hp: Int = 0, scale: Float = 1f, alpha: Float = 1f) {
        withTransform({
            translate(x, y)
            if (scale != 1f) scale(scale, scale, Offset(cell / 2, cell / 2))
        }) {
            body(color, alpha)
            when (special) {
                SpecialTileType.NONE -> if (palette.patternCues) pattern(color, alpha)
                SpecialTileType.NOVA -> novaMark(alpha)
                SpecialTileType.PRISM -> prismMark(alpha)
                SpecialTileType.AMP -> ampMark(alpha)
                SpecialTileType.ARMOR -> armorMark(hp, alpha)
            }
        }
    }

    private fun DrawScope.body(color: Int, alpha: Float) {
        val main = bodies[color]
        val light = lights[color]
        val dark = darks[color]
        when (style) {
            BlockStyle.BEVEL_TACTILE -> {
                drawRoundRect(dark, origin, full, radius, alpha = alpha)
                drawRoundRect(light, origin, Size(b - edge * .6f, b - lip), radius, alpha = alpha)
                drawRoundRect(main, Offset(gap + edge, gap + edge), Size(b - edge * 1.6f, b - edge - lip),
                    CornerRadius(b * .15f), alpha = alpha)
                drawRoundRect(palette.facets[color], at(.23f, .215f), Size(b * .54f, b * .5f),
                    CornerRadius(b * .1f), alpha = alpha)
            }
            BlockStyle.GLOSSY_JELLY -> {
                val puff = CornerRadius(b * .34f)
                drawRoundRect(dark, origin, full, puff, alpha = alpha)
                drawRoundRect(glows[color], origin, Size(b, b * .945f), puff, alpha)
                val w = fine.width * 1.3f
                drawRoundRect(light, Offset(gap + w, gap + w), Size(b - 2 * w, b * .945f - 2 * w), CornerRadius(b * .285f), fine, alpha * .6f)
                drawPath(bounce, palette.specular, alpha * .5f, accentLine)
                drawPath(gloss, palette.specular, alpha * .5f)
                drawCircle(palette.specular, b * .04f, at(.24f, .235f), alpha * .95f)
            }
            BlockStyle.WOOD_GRAIN -> {
                val sawn = CornerRadius(b * .12f)
                drawRoundRect(dark, origin, full, sawn, alpha = alpha)
                drawRoundRect(light, origin, Size(b - edge * .35f, b - lip), sawn, alpha = alpha)
                drawRoundRect(main, Offset(gap + edge * .7f, gap + edge * .7f), Size(b - edge * 1.4f, b - edge * .7f - lip * 1.1f),
                    CornerRadius(b * .09f), alpha = alpha)
                drawPath(planks[color and 3], grains[color], alpha, thread)
            }
            BlockStyle.CRYSTAL_GLASS -> {
                val h = fine.width / 2
                drawRoundRect(glows[color], origin, full, radius, alpha)
                drawPath(refraction, dark, alpha * .5f)
                drawPath(rays, palette.specular, alpha * .24f)
                drawRoundRect(if (palette.isLight) main else light, Offset(gap + h, gap + h), Size(b - 2 * h, b - 2 * h),
                    CornerRadius(b * .185f), fine, alpha)
                drawPath(glint, palette.specular, alpha * .9f, fine)
            }
            BlockStyle.MARBLE_STONE -> {
                drawPath(stone, main, alpha)
                drawPath(slopeRight, dark, alpha * .45f)
                drawPath(slopeFoot, dark, alpha)
                drawPath(slopeLeft, light, alpha * .55f)
                drawPath(slopeTop, light, alpha)
                drawPath(cracks[color and 3], grains[color], alpha * .6f, armorLine)
                drawPath(veins[color and 3], grains[color], alpha * .9f, accentLine)
                drawPath(sheen, palette.specular, alpha * .12f)
            }
            BlockStyle.QUILT_SOFT -> {
                withTransform({ translate(0f, b * .035f) }) { drawPath(cushion, dark, alpha) }
                drawPath(cushion, glows[color], alpha)
                drawPath(stitches, light, alpha, thread)
                if (!palette.patternCues) {
                    drawPath(tucks, grains[color], alpha * .85f)
                    drawCircle(dark, b * .078f, at(.5f, .512f), alpha)
                    drawCircle(light, b * .056f, at(.5f, .49f), alpha)
                }
            }
            BlockStyle.MINIMAL_FLAT -> {
                drawRoundRect(main, origin, full, CornerRadius(b * .15f), alpha = alpha)
                val h = hairline.width / 2
                drawRoundRect(light, Offset(gap + h, gap + h), Size(b - 2 * h, b - 2 * h),
                    CornerRadius(b * .14f), hairline, alpha = alpha * .7f)
            }
            BlockStyle.NEON_WIRE -> {
                drawRoundRect(palette.wireFills[color], origin, full, radius, alpha = alpha * .94f)
                drawRoundRect(glows[color], origin, full, radius, alpha = alpha)
                val w = wire.width / 2
                drawRoundRect(main, Offset(gap + w, gap + w), Size(b - 2 * w, b - 2 * w), CornerRadius(b * .18f),
                    wire, alpha = alpha)
                drawPath(corners, main, alpha * .55f, accentLine)
            }
        }
    }

    /** One mark per hue. Shape alone tells any two blocks apart in the high-contrast theme. */
    private fun DrawScope.pattern(color: Int, alpha: Float) {
        val ink = if (style == BlockStyle.NEON_WIRE) palette.blocks[color] else palette.ink
        // Opaque: translucent strokes would darken where they cross.
        val a = alpha
        // Glass, grain and veins would argue with the mark, so it gets a plain field to stand on.
        if (worked || style == BlockStyle.CRYSTAL_GLASS)
            drawRoundRect(bodies[color], at(.19f, .16f), Size(b * .62f, b * .62f), CornerRadius(b * .12f), alpha = a)
        when (color) {
            0 -> drawCircle(ink, b * .11f, at(.5f, .47f), a)
            1 -> drawLine(ink, at(.32f, .47f), at(.68f, .47f), cue.width, StrokeCap.Round, alpha = a)
            2 -> drawLine(ink, at(.5f, .3f), at(.5f, .64f), cue.width, StrokeCap.Round, alpha = a)
            3 -> {
                drawLine(ink, at(.34f, .47f), at(.66f, .47f), cue.width, StrokeCap.Round, alpha = a)
                drawLine(ink, at(.5f, .31f), at(.5f, .63f), cue.width, StrokeCap.Round, alpha = a)
            }
            4 -> drawLine(ink, at(.36f, .61f), at(.64f, .33f), cue.width, StrokeCap.Round, alpha = a)
            5 -> drawCircle(ink, b * .145f, at(.5f, .47f), a, glyph)
            6 -> {
                drawCircle(ink, b * .075f, at(.37f, .47f), a)
                drawCircle(ink, b * .075f, at(.63f, .47f), a)
            }
            else -> {
                drawLine(ink, at(.37f, .34f), at(.63f, .6f), cue.width, StrokeCap.Round, alpha = a)
                drawLine(ink, at(.63f, .34f), at(.37f, .6f), cue.width, StrokeCap.Round, alpha = a)
            }
        }
    }

    private fun DrawScope.novaMark(alpha: Float) {
        drawCircle(plate, b * .4f, at(.5f, .5f), alpha * .94f)
        drawPath(star, palette.novaMark, alpha)
        drawCircle(palette.specular, b * .085f, at(.5f, .5f), alpha)
    }

    private fun DrawScope.prismMark(alpha: Float) {
        drawRoundRect(plate, at(.36f, .0f), Size(b * .28f, b), CornerRadius(b * .06f), alpha = alpha * .94f)
        drawRoundRect(plate, at(0f, .36f), Size(b, b * .28f), CornerRadius(b * .06f), alpha = alpha * .94f)
        drawCircle(plate, b * .32f, at(.5f, .5f), alpha * .94f)
        drawPath(beams, palette.prismMark, alpha, glyph)
        drawPath(diamond, palette.prismMark, alpha * .3f)
        drawPath(diamond, palette.prismMark, alpha, glyph)
        drawCircle(palette.specular, b * .07f, at(.5f, .5f), alpha)
    }

    private fun DrawScope.ampMark(alpha: Float) {
        drawPath(crystal, plate, alpha * .95f)
        drawPath(crystal, palette.ampMark, alpha, fine)
        drawPath(timesTwo, palette.ampMark, alpha, glyph)
    }

    /** The badge alone, for the moment it leaves its tile. */
    fun DrawScope.drawAmpBadge(centerX: Float, centerY: Float, scale: Float, alpha: Float) {
        withTransform({
            translate(centerX - cell / 2, centerY - cell / 2)
            scale(scale, scale, Offset(cell / 2, cell / 2))
        }) { ampMark(alpha) }
    }

    private fun DrawScope.armorMark(hp: Int, alpha: Float) {
        val whole = hp >= 2
        drawPath(chamfer, plate, alpha * if (whole) .62f else .34f)
        drawPath(chamfer, palette.iron, alpha, armorBand)
        drawPath(chamfer, palette.steelMark, alpha * if (whole) 1f else .6f, if (whole) glyph else fine)
        if (whole) {
            drawPath(chamfer, plate, alpha * .5f, armorLine)
            for (i in 0..3) {
                val p = at(if (i % 2 == 0) .31f else .69f, if (i < 2) .31f else .69f)
                drawCircle(palette.steelMark, b * .055f, p, alpha)
            }
            drawRoundRect(palette.steelMark, at(.42f, .42f), Size(b * .16f, b * .16f), CornerRadius(b * .03f), alpha = alpha)
        } else {
            drawPath(fracture, plate, alpha, fractureDark)
            drawPath(fracture, palette.specular, alpha * .85f, fractureLight)
        }
    }

    /** [ox], [oy] is the top-left of the piece's bounding box. [scale] applies to the whole piece. */
    fun DrawScope.drawPiece(piece: TrayPiece, ox: Float, oy: Float, scale: Float = 1f, alpha: Float = 1f) {
        withTransform({
            translate(ox, oy)
            if (scale != 1f) scale(scale, scale, Offset.Zero)
        }) {
            val def = piece.def
            for (j in 0 until def.cellCount) {
                val o = def.offset(j)
                val special = if (j == piece.specialCell) piece.special else SpecialTileType.NONE
                drawTile(o % 8 * cell, o / 8 * cell, def.colorId.toInt(), special,
                    if (special == SpecialTileType.ARMOR) 2 else 0, alpha = alpha)
            }
        }
    }
}

@Composable
fun rememberBlockArt(cell: Float): BlockArt {
    val palette = LocalPalette.current
    val style = LocalBlockStyle.current
    return remember(palette, style, cell) { BlockArt(palette, style, cell) }
}

private val SIDES = floatArrayOf(-1f, 1f)

/** A piece centred in a fixed square, for lists and summaries. */
@Composable
fun PieceGlyph(piece: TrayPiece, side: Dp, modifier: Modifier = Modifier, maxCell: Float = .26f) {
    val px = with(LocalDensity.current) { side.toPx() }
    val cell = minOf(px * maxCell, px / maxOf(piece.def.width, piece.def.height))
    val glyphs = LocalGlyphArt.current
    val art = remember(glyphs, cell) { glyphs?.get(cell) } ?: rememberBlockArt(cell)
    Canvas(modifier.size(side)) {
        with(art) {
            drawPiece(piece, (size.width - piece.def.width * cell) / 2, (size.height - piece.def.height * cell) / 2)
        }
    }
}

@Composable
fun PieceGlyph(def: PieceDef, side: Dp, modifier: Modifier = Modifier, maxCell: Float = .26f) =
    PieceGlyph(remember(def) { TrayPiece(def) }, side, modifier, maxCell)
