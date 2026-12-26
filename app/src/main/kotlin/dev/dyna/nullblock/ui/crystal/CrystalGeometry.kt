package dev.dyna.nullblock.ui.crystal

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/** Pixel layout of the crystal board: the largest square that fits, on whole-pixel cells. */
@Immutable
class CrystalGeometry(width: Float, height: Float, density: Float) {
    private val frame = 5 * density
    private val side = min(width, height).coerceAtLeast(8 * density + 2 * frame)
    val cell = floor((side - 2 * frame) / 8)
    val board = cell * 8
    val well = board + 2 * frame
    val wellLeft = floor((width - well) / 2)
    val wellTop = floor(((height - well) / 2).coerceAtLeast(0f))
    val boardLeft = wellLeft + frame
    val boardTop = wellTop + frame

    /** The frame belongs to the cell beside it, so presses on the rim still land. */
    fun cellAt(x: Float, y: Float): Int {
        if (x < wellLeft || y < wellTop || x >= wellLeft + well || y >= wellTop + well) return -1
        val col = floor((x - boardLeft) / cell).toInt().coerceIn(0, 7)
        val row = floor((y - boardTop) / cell).toInt().coerceIn(0, 7)
        return row * 8 + col
    }

    /**
     * The neighbour a finger is pushing [from] towards once it has travelled [SWIPE] of a cell, or
     * -1 while it is still a tap, off the board, or too diagonal to be sure.
     */
    fun swipeTarget(from: Int, dx: Float, dy: Float): Int {
        val across = abs(dx) > abs(dy)
        val far = if (across) abs(dx) else abs(dy)
        val near = if (across) abs(dy) else abs(dx)
        if (far < cell * SWIPE || near > far * .85f) return -1
        return when {
            across && dx < 0 -> if (from % 8 == 0) -1 else from - 1
            across -> if (from % 8 == 7) -1 else from + 1
            dy < 0 -> if (from < 8) -1 else from - 8
            else -> if (from > 55) -1 else from + 8
        }
    }

    companion object {
        const val SWIPE = .28f
    }
}
