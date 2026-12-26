package dev.dyna.nullblock.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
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
import kotlin.math.cos
import kotlin.math.sin

/**
 * Strokes and paths for one skin at one tile size. Everything is laid out for a tile of
 * [cell] pixels at the origin and moved or scaled by the canvas, so drawing allocates nothing.
 */
@Stable
class BlockArt(val palette: Palette, val style: BlockStyle, val cell: Float) {
    private val gap = (cell * .035f).coerceAtLeast(.5f)
    private val b = cell - 2 * gap
    private val radius = CornerRadius(b * .2f)
    private val edge = b * .065f
    private val lip = b * .085f
    private val hairline = Stroke((b * .035f).coerceAtLeast(1f))
    private val wire = Stroke(b * .065f)
    // Light falling inward from the wire. One size per brush, so its shader is built once.
    private val auras = if (style != BlockStyle.NEON_WIRE) emptyList() else palette.blocks.map {
        Brush.radialGradient(.3f to it.copy(alpha = 0f), .7f to it.copy(alpha = .16f), 1f to it.copy(alpha = .46f),
            center = Offset(gap + b / 2, gap + b / 2), radius = b * .68f)
    }
    private val accentLine = Stroke(b * .055f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val cue = Stroke(b * .1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val glyph = Stroke(b * .085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val fine = Stroke(b * .045f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val armorBand = Stroke(b * .13f, join = StrokeJoin.Miter)
    private val armorLine = Stroke(b * .035f, join = StrokeJoin.Miter)
    private val fractureDark = Stroke(b * .1f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
    private val fractureLight = Stroke(b * .03f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)

    private val plate = lerp(palette.crust, Color.Black, .25f)
    private val nova = Color(0xFFFFE08A)
    private val prism = Color(0xFF8BE9FF)
    private val amp = Color(0xFFFFA8F0)
    private val steel = Color(0xFFD3DAEA)
    private val steelDark = Color(0xFF55607A)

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
        val main = palette.blocks[color]
        val origin = Offset(gap, gap)
        when (style) {
            BlockStyle.BEVEL_TACTILE -> {
                drawRoundRect(palette.shades[color], origin, Size(b, b), radius, alpha = alpha)
                drawRoundRect(palette.highlights[color], origin, Size(b - edge * .6f, b - lip), radius, alpha = alpha)
                drawRoundRect(main, Offset(gap + edge, gap + edge), Size(b - edge * 1.6f, b - edge - lip),
                    CornerRadius(b * .15f), alpha = alpha)
                drawRoundRect(palette.facets[color], at(.23f, .215f), Size(b * .54f, b * .5f),
                    CornerRadius(b * .1f), alpha = alpha)
            }
            BlockStyle.MINIMAL_FLAT -> {
                drawRoundRect(main, origin, Size(b, b), CornerRadius(b * .15f), alpha = alpha)
                val h = hairline.width / 2
                drawRoundRect(palette.highlights[color], Offset(gap + h, gap + h), Size(b - 2 * h, b - 2 * h),
                    CornerRadius(b * .14f), hairline, alpha = alpha * .7f)
            }
            BlockStyle.NEON_WIRE -> {
                drawRoundRect(palette.wireFills[color], origin, Size(b, b), radius, alpha = alpha * .94f)
                drawRoundRect(auras[color], origin, Size(b, b), radius, alpha = alpha)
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
        drawPath(star, nova, alpha)
        drawCircle(Color.White, b * .085f, at(.5f, .5f), alpha)
    }

    private fun DrawScope.prismMark(alpha: Float) {
        drawRoundRect(plate, at(.36f, .0f), Size(b * .28f, b), CornerRadius(b * .06f), alpha = alpha * .94f)
        drawRoundRect(plate, at(0f, .36f), Size(b, b * .28f), CornerRadius(b * .06f), alpha = alpha * .94f)
        drawCircle(plate, b * .32f, at(.5f, .5f), alpha * .94f)
        drawPath(beams, prism, alpha, glyph)
        drawPath(diamond, prism, alpha * .3f)
        drawPath(diamond, prism, alpha, glyph)
        drawCircle(Color.White, b * .07f, at(.5f, .5f), alpha)
    }

    private fun DrawScope.ampMark(alpha: Float) {
        drawPath(crystal, plate, alpha * .95f)
        drawPath(crystal, amp, alpha, fine)
        drawPath(timesTwo, amp, alpha, glyph)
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
        drawPath(chamfer, steelDark, alpha, armorBand)
        drawPath(chamfer, steel, alpha * if (whole) 1f else .6f, if (whole) glyph else fine)
        if (whole) {
            drawPath(chamfer, plate, alpha * .5f, armorLine)
            for (i in 0..3) {
                val p = at(if (i % 2 == 0) .31f else .69f, if (i < 2) .31f else .69f)
                drawCircle(steel, b * .055f, p, alpha)
            }
            drawRoundRect(steel, at(.42f, .42f), Size(b * .16f, b * .16f), CornerRadius(b * .03f), alpha = alpha)
        } else {
            drawPath(fracture, plate, alpha, fractureDark)
            drawPath(fracture, Color.White, alpha * .85f, fractureLight)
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
