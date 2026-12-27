package dev.dyna.nullblock.ui.words

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.dyna.nullblock.data.WordTileStyle
import dev.dyna.nullblock.ui.theme.Palette

/**
 * What a letter stands on: nothing, a pillow, a sawn block or a key cap. Laid out for one cell at
 * the origin. [checkered] boards alternate two faces, so the pattern survives being tiled over.
 */
@Stable
internal class LetterTiles(val palette: Palette, val style: WordTileStyle, private val cell: Float, checkered: Boolean) {
    private val p = palette
    val face: Color = when (style) {
        WordTileStyle.CLEAN_INK -> p.cell
        WordTileStyle.SOFT_TILES -> p.softTile
        WordTileStyle.WOOD_TILES -> p.woodTile
        WordTileStyle.CANDY_CAPS -> p.capTile
    }
    /** The letter itself. Wood takes a burnt or a chalked one, everything else the theme's own. */
    val ink: Color = when (style) {
        WordTileStyle.WOOD_TILES -> p.woodInk
        WordTileStyle.CLEAN_INK -> if (p.isLight) p.tileInk else p.text
        else -> p.tileInk
    }
    /** The filler letters of a solved board. */
    val quiet: Color = if (style == WordTileStyle.WOOD_TILES) p.woodInk else p.faint

    private val gap = cell * .045f
    private val thick = cell * if (style == WordTileStyle.CANDY_CAPS) .095f else .05f
    private val side = Size(cell - 2 * gap, cell - 2 * gap - thick)
    private val round = CornerRadius(cell * when (style) {
        WordTileStyle.WOOD_TILES -> .1f
        WordTileStyle.CANDY_CAPS -> .24f
        else -> .27f
    })
    /** The lightest and the darkest a letter can stand on. Contrast is measured against both. */
    val tones: List<Color> = (if (checkered) listOf(face, p.shaded(face, ODD)) else listOf(face)).flatMap { listOf(p.lit(it, SHEEN), p.shaded(it, FALL)) }
    private val faces = Array(2) {
        val tone = if (checkered && it == 1) p.shaded(face, ODD) else face
        Brush.linearGradient(0f to p.lit(tone, SHEEN), .55f to tone, 1f to p.shaded(tone, FALL),
            start = Offset(cell * .3f, 0f), end = Offset(cell * .6f, cell))
    }
    private val lip = p.lip(face)
    private val fine = Stroke((cell * .02f).coerceAtLeast(1f))
    private val fiber = Stroke((cell * .014f).coerceAtLeast(.75f), cap = StrokeCap.Round)

    /** Four boards' worth of grain, so no two neighbours were sawn from the same place. */
    private val grain = Array(if (style == WordTileStyle.WOOD_TILES) 4 else 0) { cut ->
        Path().apply {
            for (i in 0..3) {
                val y = cell * (.17f + .2f * i + .035f * ((cut * 3 + i * 2) % 4))
                val bow = cell * (.03f + .02f * ((cut + i) % 3)) * if ((cut + i) % 2 == 0) 1 else -1
                moveTo(cell * (.09f + .05f * ((cut + i) % 3)), y)
                cubicTo(cell * .35f, y + bow, cell * .62f, y - bow, cell * (.91f - .06f * ((cut * 2 + i) % 3)), y + bow * .4f)
            }
        }
    }
    /** The chamfer of a carved block, towards the light and away from it. */
    private fun chamfer(lit: Boolean) = Path().apply {
        val l = gap
        val t = gap
        val r = gap + side.width
        val b = gap + side.height
        val w = cell * .055f
        val c = cell * .06f
        if (lit) {
            moveTo(l, b - c); lineTo(l, t + c); lineTo(l + c, t); lineTo(r - c, t)
            lineTo(r - w - c * .3f, t + w); lineTo(l + w + c * .2f, t + w); lineTo(l + w, t + w + c * .2f); lineTo(l + w, b - w - c * .3f)
        } else {
            moveTo(r, t + c); lineTo(r, b - c); lineTo(r - c, b); lineTo(l + c, b)
            lineTo(l + w + c * .3f, b - w); lineTo(r - w - c * .2f, b - w); lineTo(r - w, b - w - c * .2f); lineTo(r - w, t + w + c * .3f)
        }
        close()
    }
    private val bright = chamfer(true)
    private val dim = chamfer(false)

    fun DrawScope.tile(x: Float, y: Float, index: Int, odd: Boolean) {
        if (style == WordTileStyle.CLEAN_INK) return
        withTransform({ translate(x, y) }) {
            val at = Offset(gap, gap)
            drawRoundRect(lip, Offset(gap, gap + round.y / 2), Size(side.width, side.height + thick - round.y / 2), round)
            drawRoundRect(faces[if (odd) 1 else 0], at, side, round)
            when (style) {
                WordTileStyle.WOOD_TILES -> {
                    drawPath(grain[(index * 7 + index / 5) and 3], lip, .38f, fiber)
                    drawPath(bright, p.specular, if (p.isLight) .55f else .2f)
                    drawPath(dim, p.umbra, if (p.isLight) .16f else .3f)
                }
                WordTileStyle.CANDY_CAPS -> {
                    // The dish a fingertip rests in, and one hard catchlight along its upper rim.
                    drawRoundRect(p.specular, Offset(gap + cell * .07f, gap + cell * .055f), Size(side.width - cell * .14f, side.height - cell * .13f),
                        CornerRadius(cell * .19f), alpha = if (p.isLight) .5f else .06f)
                    drawRoundRect(p.specular, Offset(gap + cell * .17f, gap + cell * .035f), Size(side.width - cell * .34f, cell * .045f),
                        CornerRadius(cell * .03f), alpha = if (p.isLight) .95f else .42f)
                    drawRoundRect(lip, at, side, round, fine, .7f)
                }
                else -> drawRoundRect(p.specular, Offset(gap + fine.width / 2, gap + fine.width / 2),
                    Size(side.width - fine.width, side.height - fine.width), round, fine, if (p.isLight) .9f else .13f)
            }
        }
    }

    private companion object {
        const val SHEEN = .07f
        const val FALL = .05f
        const val ODD = .07f
    }
}
