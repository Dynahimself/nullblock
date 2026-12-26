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

/** Pixel layout of the shared board and tray surface. The board yields first on short screens. */
class PlayfieldGeometry(width: Float, height: Float, density: Float, layout: TrayLayout) {
    private val compact = layout == TrayLayout.COMPACT
    private val frame = 5 * density
    private val gap = (if (compact) 8 else 10) * density
    private val trayMin = (if (compact) 76 else 88) * density
    private val trayMax = (if (compact) 88 else 118) * density
    private val side = min(width, height - trayMin - gap).coerceAtLeast(8 * density + 2 * frame)
    val cell = floor((side - 2 * frame) / 8)
    val board = cell * 8
    val well = board + 2 * frame
    val trayHeight = (height - well - gap).coerceIn(trayMin, trayMax)
    private val slack = (height - well - gap - trayHeight).coerceAtLeast(0f)
    val wellLeft = floor((width - well) / 2)
    // Spare height goes between board and tray first, where it keeps the bottom row and the slots apart.
    val wellTop = floor(slack * .22f)
    val boardLeft = wellLeft + frame
    val boardTop = wellTop + frame
    val trayTop = wellTop + well + gap + floor(slack * .52f)
    private val slotGap = 8 * density
    val slotWidth = (well - 2 * slotGap) / 3
    private val roomX = slotWidth - 12 * density
    private val roomY = trayHeight - 14 * density

    /** Long shapes shrink to fit their slot. Everything up to three cells shares one size. */
    fun trayCell(piece: PieceDef) = min(cell * if (compact) .52f else .64f, min(roomX / piece.width, roomY / piece.height))

    /** The three slots share the board's outer edges. */
    fun slotLeft(slot: Int) = wellLeft + (slotWidth + slotGap) * slot
    fun slotCenterX(slot: Int) = slotLeft(slot) + slotWidth / 2
    val slotCenterY get() = trayTop + trayHeight / 2
    /** From here up a piece floats at the full thumb lift: two rows above the bottom of the board. */
    private val liftedY = boardTop + board - 2 * cell

    /** Slots own the whole tray band, including the gap above it, so near misses still pick up. */
    fun slotAt(x: Float, y: Float): Int {
        if (y < trayTop - gap / 2 || y > trayTop + trayHeight + gap) return -1
        return floor((x - wellLeft + slotGap / 2) / (slotWidth + slotGap)).toInt().coerceIn(0, 2)
    }

    fun cellAt(x: Float, y: Float): Int {
        val col = floor((x - boardLeft) / cell).toInt()
        val row = floor((y - boardTop) / cell).toInt()
        return if (row in 0..7 && col in 0..7) row * 8 + col else -1
    }

    /** The height a piece rests at under the finger: where it was picked up, or its slot's centre if that is higher. */
    private fun restY(grabY: Float) = grabY.coerceIn(trayTop, slotCenterY)

    /** Coming back to where the piece was picked up, or lower, always means putting it back. */
    fun returned(pointerY: Float, grabY: Float, slop: Float) = pointerY >= restY(grabY) - slop

    /**
     * Bottom edge of a held piece. The lift grows from nothing in the tray to [lift] over the board, so
     * the bottom row is reached above the tray and a finger on a slot is never over the board. Snapping
     * and drawing both ask here, so what is seen is what lands.
     */
    fun bottomOf(pointerY: Float, lift: Float, grabY: Float): Float {
        val rest = restY(grabY)
        return pointerY - lift * ((rest - pointerY) / (rest - liftedY)).coerceIn(0f, 1f)
    }

    /** Board coordinates, in cells, of the lifted piece's top-left corner. */
    fun columnOf(piece: PieceDef, pointerX: Float) = (pointerX - piece.width * cell / 2 - boardLeft) / cell
    fun rowOf(piece: PieceDef, pointerY: Float, lift: Float, grabY: Float) =
        (bottomOf(pointerY, lift, grabY) - piece.height * cell - boardTop) / cell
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
