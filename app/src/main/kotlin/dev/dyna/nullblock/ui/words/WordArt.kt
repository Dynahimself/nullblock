package dev.dyna.nullblock.ui.words

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import dev.dyna.nullblock.data.BoardSurface
import dev.dyna.nullblock.data.WordTileStyle
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.theme.LocalBoardSurface
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.LocalWordTiles
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.words.WordDirection

private val alphabet = CharArray(26) { 'A' + it }
private val twice = charArrayOf('2', '×')

/**
 * One size of capital letters, measured once. Compose's own text draws a paragraph object per
 * letter. A board re-recorded at every frame of a wave change needs a hundred, so these go
 * straight to the platform's glyph cache and allocate nothing.
 */
internal class LetterFace(private val sizePx: Float, bold: Boolean = true, face: Typeface = sans(bold)) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face
        textSize = sizePx
        textAlign = Paint.Align.CENTER
    }
    /** From the middle of a capital down to its baseline. */
    private val drop = Rect().let { box ->
        paint.getTextBounds("H", 0, 1, box)
        box.height() / 2f
    }
    /** The widest capital, which is what a tabular row of them needs. */
    val advance = FloatArray(26).let { widths ->
        paint.getTextWidths(alphabet, 0, 26, widths)
        widths.max()
    }

    fun DrawScope.letter(letter: Char, x: Float, y: Float, color: Color, alpha: Float = 1f, scale: Float = 1f) =
        text(alphabet, letter - 'A', 1, x, y, color, alpha, scale)

    fun DrawScope.text(chars: CharArray, from: Int, count: Int, x: Float, y: Float, color: Color, alpha: Float = 1f,
        scale: Float = 1f) {
        if (alpha <= 0f) return
        paint.color = color.toArgb()
        paint.alpha = (alpha.coerceAtMost(1f) * color.alpha * 255).toInt()
        paint.textSize = sizePx * scale
        drawIntoCanvas { it.nativeCanvas.drawText(chars, from, count, x, y + drop * scale, paint) }
    }

    private companion object {
        fun sans(bold: Boolean): Typeface = when {
            !bold -> Typeface.DEFAULT
            Build.VERSION.SDK_INT >= 28 -> Typeface.create(Typeface.DEFAULT, 700, false)
            else -> Typeface.DEFAULT_BOLD
        }
    }
}

/** Letters, strokes and shapes of one board size and theme. Nothing here is made while drawing. */
@Stable
internal class WordArt(val palette: Palette, val cell: Float, density: Float, style: WordTileStyle = WordTileStyle.CLEAN_INK,
    surface: BoardSurface = BoardSurface.RECESSED) {
    val floor = BoardFloor(palette, surface, density)
    val tiles = LetterTiles(palette, style, cell, surface == BoardSurface.CHECKER)
    /** The bare page. Deep ink wants the brighter ground, bright ink the darker one. */
    val page = if (palette.isLight) palette.cell else palette.well
    val letters = LetterFace(cell * .6f)
    private val mark = LetterFace(cell * .245f)
    /** A rune's light, deep enough to be read on the hardest tile or board tone it can sit on. */
    val runeInk = run {
        val grounds = if (style != WordTileStyle.CLEAN_INK) tiles.tones else when (surface) {
            BoardSurface.RECESSED -> listOf(page)
            BoardSurface.CHECKER -> listOf(floor.light, floor.dark)
            BoardSurface.SOFT_GLOW -> listOf(floor.glow, palette.cell, floor.dusk)
        }
        palette.legible(palette.nova, if (palette.isLight) grounds.minBy { it.luminance() } else grounds.maxBy { it.luminance() })
    }
    /** What a hint is drawn with. It has to be seen on the bare page of every theme, pale ones included. */
    val pointer = palette.legible(palette.accent, page)
    val pointed = palette.on(pointer)
    val edge = Stroke(maxOf(1.5f * density, cell * .045f))
    val hair = Stroke(maxOf(1f * density, cell * .03f))
    val glow = Stroke(cell * .16f)
    val rim = Stroke(density)
    private val bracket = Stroke(maxOf(2f * density, cell * .07f), cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val rings = Array(8) { Stroke(cell * (.13f - .013f * it)) }
    fun ring(t: Float) = rings[(t * 8).toInt().coerceIn(0, 7)]

    /** All shapes are drawn around the origin. */
    private val diamond = Path().apply {
        val r = cell * .46f
        moveTo(0f, -r)
        lineTo(r, 0f)
        lineTo(0f, r)
        lineTo(-r, 0f)
        close()
    }
    private val brackets = Path().apply {
        val r = cell * .42f
        val arm = cell * .2f
        for (sx in SIDES) for (sy in SIDES) {
            moveTo(sx * r, sy * (r - arm))
            lineTo(sx * r, sy * r)
            lineTo(sx * (r - arm), sy * r)
        }
    }
    val star = Path().apply {
        val r = cell
        val waist = cell * .16f
        moveTo(0f, -r)
        quadraticTo(waist * .4f, -waist * .4f, r, 0f)
        quadraticTo(waist * .4f, waist * .4f, 0f, r)
        quadraticTo(-waist * .4f, waist * .4f, -r, 0f)
        quadraticTo(-waist * .4f, -waist * .4f, 0f, -r)
        close()
    }

    /**
     * A pill along [ray] from [x], [y], reaching [length] pixels past it. [half] is its half width,
     * and also how far it extends behind the first and the last centre.
     */
    fun DrawScope.pill(x: Float, y: Float, ray: WordDirection, length: Float, half: Float, color: Color, alpha: Float,
        stroke: Stroke? = null) {
        if (alpha <= 0f) return
        withTransform({ rotate(ray.degrees, Offset(x, y)) }) {
            val from = Offset(x - half, y - half)
            val size = Size(length + 2 * half, 2 * half)
            if (stroke == null) drawRoundRect(color, from, size, CornerRadius(half), alpha = alpha)
            else drawRoundRect(color, from, size, CornerRadius(half), stroke, alpha)
        }
    }

    /** A rune sits behind its letter: a lit diamond, and the ×2 it is worth in the corner. */
    fun DrawScope.rune(x: Float, y: Float, scale: Float = 1f, alpha: Float = 1f, tag: Boolean = true) {
        withTransform({
            translate(x, y)
            scale(scale, scale, Offset.Zero)
        }) {
            drawPath(diamond, palette.nova, .15f * alpha)
            drawPath(diamond, palette.nova, .16f * alpha, glow)
            drawPath(diamond, palette.nova, .85f * alpha, hair)
        }
        if (tag) with(mark) { text(twice, 0, 2, x + cell * .335f, y - cell * .355f, runeInk, alpha) }
    }

    fun DrawScope.beacon(x: Float, y: Float, color: Color, alpha: Float = 1f, scale: Float = 1f) =
        withTransform({
            translate(x, y)
            scale(scale, scale, Offset.Zero)
        }) { drawPath(brackets, color, alpha, bracket) }

    companion object {
        private val SIDES = floatArrayOf(-1f, 1f)
        /** Half widths in cells. Neighbouring parallel words keep a gap between their pills. */
        const val FOUND = .4f
        const val LIVE = .43f
        /** How strongly a found pill and a live swipe tint the letters under them. */
        const val PILL = .24f
        const val SWIPE = .34f
    }
}

/** Clockwise from east, as the canvas turns. */
internal val WordDirection.degrees: Float get() = when (this) {
    WordDirection.E -> 0f
    WordDirection.SE -> 45f
    WordDirection.S -> 90f
    WordDirection.SW -> 135f
    WordDirection.W -> 180f
    WordDirection.NW -> 225f
    WordDirection.N -> 270f
    WordDirection.NE -> 315f
}

/** Pixels from one letter to the next. */
internal fun WordDirection.stride(cell: Float) = if (isDiagonal) cell * 1.4142135f else cell

@Composable
internal fun rememberWordArt(cell: Float, density: Float): WordArt {
    val palette = LocalPalette.current
    val tiles = LocalWordTiles.current
    val surface = LocalBoardSurface.current
    return remember(palette, tiles, surface, cell, density) { WordArt(palette, cell, density, tiles, surface) }
}
