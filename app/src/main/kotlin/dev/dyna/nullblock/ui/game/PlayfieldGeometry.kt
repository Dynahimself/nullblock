package dev.dyna.nullblock.ui.game

import dev.dyna.nullblock.data.ThumbLift
import dev.dyna.nullblock.data.TrayLayout
import dev.dyna.nullblock.engine.PieceDef
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

val ThumbLift.dp: Float get() = when (this) {
    ThumbLift.LOW -> 44f
    ThumbLift.MEDIUM -> 72f
    ThumbLift.HIGH -> 104f
}

/**
 * Pixel layout of the shared board and tray surface. The board yields first on short screens.
 * The tray lies under the board, or stands to its right when [beside] says the window is a wide one.
 */
class PlayfieldGeometry(width: Float, height: Float, density: Float, layout: TrayLayout, val beside: Boolean = false) {
    private val compact = layout == TrayLayout.COMPACT
    private val frame = 5 * density
    private val gap = (if (compact) 8 else if (beside) 14 else 10) * density
    private val trayMin = (if (compact) 76 else 88) * density
    private val trayMax = (if (compact) 88 else 118) * density
    private val trayBeside = (if (compact) TRAY_COMPACT else TRAY) * density
    private val side = (if (beside) min(height, width - trayBeside - gap) else min(width, height - trayMin - gap))
        .coerceAtLeast(8 * density + 2 * frame)
    val cell = floor((side - 2 * frame) / 8)
    val board = cell * 8
    val well = board + 2 * frame
    val trayWidth = if (beside) trayBeside else well
    val trayHeight = if (beside) well else (height - well - gap).coerceIn(trayMin, trayMax)
    private val slack = if (beside) 0f else (height - well - gap - trayHeight).coerceAtLeast(0f)
    val wellLeft = floor((if (beside) width - well - gap - trayWidth else width - well) / 2)
    // Spare height goes between board and tray first, where it keeps the bottom row and the slots apart.
    val wellTop = if (beside) floor(((height - well) / 2).coerceAtLeast(0f)) else floor(slack * .22f)
    val boardLeft = wellLeft + frame
    val boardTop = wellTop + frame
    val trayLeft = if (beside) wellLeft + well + gap else wellLeft
    val trayTop = if (beside) wellTop else wellTop + well + gap + floor(slack * .52f)
    private val slotGap = 8 * density
    val slotWidth = if (beside) trayWidth else (well - 2 * slotGap) / 3
    val slotHeight = if (beside) (well - 2 * slotGap) / 3 else trayHeight
    private val roomX = slotWidth - 12 * density
    private val roomY = slotHeight - 14 * density

    /** Long shapes shrink to fit their slot. Everything up to three cells shares one size. */
    fun trayCell(piece: PieceDef) = min(cell * if (compact) .52f else .64f, min(roomX / piece.width, roomY / piece.height))

    /** The three slots share the board's outer edges, along whichever side of it they lie. */
    fun slotLeft(slot: Int) = if (beside) trayLeft else trayLeft + (slotWidth + slotGap) * slot
    fun slotTop(slot: Int) = if (beside) trayTop + (slotHeight + slotGap) * slot else trayTop
    fun slotCenterX(slot: Int) = slotLeft(slot) + slotWidth / 2
    fun slotCenterY(slot: Int) = slotTop(slot) + slotHeight / 2
    private val boardBottom = boardTop + board
    /** From here up a piece floats at the full thumb lift: two rows above the bottom of the board. */
    private val liftedY = boardBottom - 2 * cell

    /** Slots own the whole tray band, including the gap between it and the board, so near misses still pick up. */
    fun slotAt(x: Float, y: Float): Int {
        if (beside) {
            if (x < trayLeft - gap / 2 || x > trayLeft + trayWidth + gap) return -1
            return floor((y - trayTop + slotGap / 2) / (slotHeight + slotGap)).toInt().coerceIn(0, 2)
        }
        if (y < trayTop - gap / 2 || y > trayTop + trayHeight + gap) return -1
        return floor((x - wellLeft + slotGap / 2) / (slotWidth + slotGap)).toInt().coerceIn(0, 2)
    }

    fun cellAt(x: Float, y: Float): Int {
        val col = floor((x - boardLeft) / cell).toInt()
        val row = floor((y - boardTop) / cell).toInt()
        return if (row in 0..7 && col in 0..7) row * 8 + col else -1
    }

    /** Where a piece rests under the finger: where it was picked up, or its slot's centre if that is nearer the board. */
    private fun restX(grabX: Float) = grabX.coerceIn(trayLeft, trayLeft + trayWidth / 2)
    private fun restY(grabY: Float) = grabY.coerceIn(trayTop, trayTop + trayHeight / 2)

    /** Coming back to where the piece was picked up, or further from the board, always means putting it back. */
    fun returned(x: Float, y: Float, grabX: Float, grabY: Float, slop: Float) =
        if (beside) x >= restX(grabX) - slop else y >= restY(grabY) - slop

    /**
     * Bottom edge of a held piece. The lift grows from nothing in the tray to [lift] over the board, so
     * the bottom row is reached above the tray and a finger on a slot is never over the board. With the
     * tray beside the board there may be no window left under it, so there the lift also melts away over the
     * last two rows. A piece on a [CURSOR] is centred on it. Snapping and drawing both ask here, so what is
     * seen is what lands.
     */
    fun bottomOf(piece: PieceDef, x: Float, y: Float, lift: Float, grabX: Float, grabY: Float): Float {
        if (lift == CURSOR) return y + piece.height * cell / 2
        if (beside) {
            val rest = restX(grabX)
            val out = ((rest - x) / (rest - wellLeft - well)).coerceIn(0f, 1f)
            return y - lift * out * ((boardBottom - y) / (boardBottom - liftedY)).coerceIn(0f, 1f)
        }
        val rest = restY(grabY)
        return y - lift * ((rest - y) / (rest - liftedY)).coerceIn(0f, 1f)
    }

    /** Board coordinates, in cells, of the held piece's top-left corner. */
    fun columnOf(piece: PieceDef, x: Float) = (x - piece.width * cell / 2 - boardLeft) / cell
    fun rowOf(piece: PieceDef, bottom: Float) = (bottom - piece.height * cell - boardTop) / cell

    companion object {
        /** The lift of a piece held by a mouse. Nothing hides it there, so it needs none. */
        const val CURSOR = -1f
        /** Width in dp of a tray beside the board. */
        const val TRAY = 120
        const val TRAY_COMPACT = 104
    }
}

/**
 * Nearest legal anchor to a floating piece. A held anchor survives until a rival is clearly
 * closer, so a finger resting on a cell boundary cannot make the preview flicker.
 */
object SnapResolver {
    /** How far past the midpoint, in cells, the piece must travel before it switches. */
    const val HYSTERESIS = .18f
    /** A perfectly aligned piece on a blocked cell is a full cell from its neighbours: no snap. */
    const val REACH = .8f

    fun resolve(valid: ULong, col: Float, row: Float, current: Int): Int {
        var best = -1
        var distance = REACH
        val firstRow = floor(row).toInt()
        val firstCol = floor(col).toInt()
        for (r in firstRow..firstRow + 1) {
            for (c in firstCol..firstCol + 1) {
                if (r !in 0..7 || c !in 0..7) continue
                val i = r * 8 + c
                if ((valid shr i) and 1uL == 0uL) continue
                val d = hypot(col - c, row - r)
                if (d < distance) {
                    distance = d
                    best = i
                }
            }
        }
        if (current >= 0 && current != best && (valid shr current) and 1uL != 0uL) {
            val held = hypot(col - current % 8, row - current / 8)
            if (held < REACH + HYSTERESIS && held - distance <= 2 * HYSTERESIS) return current
        }
        return best
    }
}
