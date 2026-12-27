package dev.dyna.nullblock.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import dev.dyna.nullblock.data.BoardSurface
import dev.dyna.nullblock.ui.theme.LocalBoardSurface
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette

/**
 * The ground all three games are played on. It knows nothing of the board's size, so one floor
 * serves a full screen and a thumbnail alike, and drawing it allocates nothing.
 */
@Stable
internal class BoardFloor(val palette: Palette, val surface: BoardSurface, density: Float) {
    private val rim = Stroke(density)
    private val hair = density
    /** An empty cell, and its neighbour on a checkered floor. */
    val light = palette.cell
    val dark = if (surface == BoardSurface.CHECKER) lerp(palette.cell, palette.well, if (palette.isLight) .38f else .66f) else palette.cell
    /** Lamplight over the middle of the board, fading before it reaches the rim. */
    val glow = if (palette.isLight) lerp(palette.cell, palette.specular, .7f) else lerp(palette.cell, lerp(palette.accent, palette.nova, .4f), .11f)
    val dusk = if (palette.isLight) lerp(palette.cell, palette.accent, .13f) else lerp(palette.cell, palette.well, .75f)
    private val halo = Brush.radialGradient(0f to glow, .5f to palette.cell, 1f to dusk, center = Offset(LAMP / 2, LAMP * .46f), radius = LAMP * .68f)

    /** The well a board [width] pixels wide lies in, rim included. */
    fun DrawScope.well(x: Float, y: Float, width: Float, corner: Float, edged: Boolean = true, height: Float = width) {
        val at = Offset(x, y)
        val size = Size(width, height)
        if (surface == BoardSurface.SOFT_GLOW) withTransform({
            translate(x, y)
            scale(width / LAMP, height / LAMP, Offset.Zero)
        }) { drawRoundRect(halo, Offset.Zero, Size(LAMP, LAMP), CornerRadius(corner * LAMP / width, corner * LAMP / height)) }
        else drawRoundRect(palette.well, at, size, CornerRadius(corner))
        if (edged) drawRoundRect(palette.hairline, at, size, CornerRadius(corner), rim)
    }

    /** Hairlines between columns and rows, where nothing else divides them. */
    fun DrawScope.lines(left: Float, top: Float, cols: Int, cell: Float, rows: Int = cols) {
        if (surface != BoardSurface.SOFT_GLOW) return
        for (i in 1 until cols) drawLine(palette.raised, Offset(left + i * cell, top), Offset(left + i * cell, top + rows * cell), hair, alpha = .5f)
        for (i in 1 until rows) drawLine(palette.raised, Offset(left, top + i * cell), Offset(left + cols * cell, top + i * cell), hair, alpha = .5f)
    }

    /** One empty cell. Under soft light the page itself is enough. */
    fun DrawScope.slot(left: Float, top: Float, col: Int, row: Int, cell: Float) {
        if (surface == BoardSurface.SOFT_GLOW) return
        val checkered = surface == BoardSurface.CHECKER
        val gap = cell * if (checkered) .008f else .045f
        val at = Offset(left + col * cell + gap, top + row * cell + gap)
        val side = Size(cell - 2 * gap, cell - 2 * gap)
        val round = CornerRadius(cell * if (checkered) .1f else .17f)
        drawRoundRect(if ((row + col) % 2 == 0) light else dark, at, side, round)
        if (palette.patternCues) drawRoundRect(palette.surface, at, side, round, rim)
    }

    private companion object {
        /** The halo is made once at this size and scaled to every board. */
        const val LAMP = 512f
    }
}

@Composable
internal fun rememberBoardFloor(): BoardFloor {
    val palette = LocalPalette.current
    val surface = LocalBoardSurface.current
    val density = LocalDensity.current.density
    return remember(palette, surface, density) { BoardFloor(palette, surface, density) }
}
