package dev.dyna.nullblock.ui.words

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import dev.dyna.nullblock.words.WordDirection
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/** Pixel layout of a letter board: the largest square that fits, on whole-pixel cells. */
@Immutable
class WordGeometry(val size: Int, width: Float, height: Float, density: Float) {
    private val frame = 3 * density
    private val side = min(width, height).coerceAtLeast(size * density + 2 * frame)
    val cell = floor((side - 2 * frame) / size)
    val board = cell * size
    val well = board + 2 * frame
    val wellLeft = floor((width - well) / 2)
    val wellTop = floor(((height - well) / 2).coerceAtLeast(0f))
    val boardLeft = wellLeft + frame
    val boardTop = wellTop + frame
    val corner = 13 * density
    /** The rim of the well, for keeping light inside it. Built once, on the first effect. */
    internal val outline by lazy(LazyThreadSafetyMode.NONE) {
        Path().apply { addRoundRect(RoundRect(wellLeft, wellTop, wellLeft + well, wellTop + well, CornerRadius(corner))) }
    }

    fun centerX(cell: Int) = boardLeft + (cell % size + .5f) * this.cell
    fun centerY(cell: Int) = boardTop + (cell / size + .5f) * this.cell

    /** The frame belongs to the cell beside it, so presses on the rim still land. */
    fun cellAt(x: Float, y: Float): Int {
        if (x < wellLeft || y < wellTop || x >= wellLeft + well || y >= wellTop + well) return -1
        val col = floor((x - boardLeft) / cell).toInt().coerceIn(0, size - 1)
        val row = floor((y - boardTop) / cell).toInt().coerceIn(0, size - 1)
        return row * size + col
    }

    /** Steps from [anchor] to the edge along [ray]. */
    fun room(anchor: Int, ray: WordDirection): Int {
        val row = anchor / size
        val col = anchor % size
        val down = if (ray.dr > 0) size - 1 - row else if (ray.dr < 0) row else size
        val across = if (ray.dc > 0) size - 1 - col else if (ray.dc < 0) col else size
        return min(down, across)
    }

    /** How far a finger [dx], [dy] cells from its anchor has come along [ray], in steps. Diagonal steps are longer. */
    fun along(ray: WordDirection, dx: Float, dy: Float): Float =
        (dx * ray.dc + dy * ray.dr) / if (ray.isDiagonal) 2f else 1f

    /**
     * The ray a finger is on, [dx], [dy] cells from the middle of [anchor], or null inside the dead zone. Of the eight,
     * the one nearest in angle that has room on the board. [held] is the current one: it keeps the
     * finger until that has clearly crossed into the next sector. A short drag wobbles most, so
     * its hold is strongest.
     */
    fun ray(anchor: Int, dx: Float, dy: Float, held: WordDirection?): WordDirection? {
        val far = sqrt(dx * dx + dy * dy)
        if (far < if (held == null) DEAD_ZONE else DEAD_ZONE - .1f) return null
        if (held != null && toward(held, dx, dy) >= far * if (far < 2.5f) HOLD_NEAR else HOLD_FAR) return held
        var best: WordDirection? = null
        var most = 0f
        for (ray in rays) {
            val pull = toward(ray, dx, dy)
            if (pull > most && room(anchor, ray) > 0) {
                most = pull
                best = ray
            }
        }
        return best
    }

    /** Length of the finger's shadow on [ray], in cells. */
    private fun toward(ray: WordDirection, dx: Float, dy: Float): Float =
        (dx * ray.dc + dy * ray.dr) * if (ray.isDiagonal) DIAGONAL else 1f

    private companion object {
        val rays = WordDirection.entries.toTypedArray()
        const val DIAGONAL = .70710677f
        /** A finger this close to the middle of its first cell has not chosen a direction yet. */
        const val DEAD_ZONE = .56f
        /** Cosines of 33° and 28°. The sectors meet at 22.5°, so a ray is held 10° or 5° past its border. */
        const val HOLD_NEAR = .8387f
        const val HOLD_FAR = .8829f
    }
}
