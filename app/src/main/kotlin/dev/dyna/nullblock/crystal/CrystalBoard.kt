package dev.dyna.nullblock.crystal

import dev.dyna.nullblock.engine.BoardBitmask
import kotlin.math.abs

/** Every hue has its own silhouette, so identity never rests on colour alone. */
enum class CrystalCut { DIAMOND, HEX, TEARDROP, OCTAGON, PRISM_BAR, STAR }

/** Ordinals are persisted and index the theme's crystal tokens. */
enum class CrystalColor(val cut: CrystalCut) {
    RUBY(CrystalCut.DIAMOND), AMBER(CrystalCut.HEX), EMERALD(CrystalCut.TEARDROP),
    SAPPHIRE(CrystalCut.OCTAGON), AMETHYST(CrystalCut.PRISM_BAR), QUARTZ(CrystalCut.STAR)
}

/** Ordinals are persisted. */
enum class CrystalSpecial {
    NONE, BEAM_H, BEAM_V, NOVA, PRISM;
    val isBeam get() = this == BEAM_H || this == BEAM_V
}

/** Row-major bit planes: bit = row * 8 + column. No shift carries a bit across a row edge. */
internal object Grid {
    const val ALL = 0xffffffffffffffffuL
    private const val NOT_FIRST = 0xfefefefefefefefeuL
    private const val NOT_LAST = 0x7f7f7f7f7f7f7f7fuL

    // Bit i of each result says whether the neighbour of i in that direction is in m.
    fun right(m: ULong) = (m shr 1) and NOT_LAST
    fun left(m: ULong) = (m shl 1) and NOT_FIRST
    fun below(m: ULong) = m shr 8
    fun above(m: ULong) = m shl 8

    /** Cells on a horizontal run of three or more. */
    fun inRows(m: ULong): ULong {
        val starts = m and right(m) and right(right(m))
        return starts or left(starts) or left(left(starts))
    }

    /** Cells on a vertical run of three or more. */
    fun inColumns(m: ULong): ULong {
        val starts = m and below(m) and below(below(m))
        return starts or above(starts) or above(above(starts))
    }

    /** The orthogonally connected part of [m] around its lowest cell. */
    fun component(m: ULong): ULong {
        var part = m and (0uL - m)
        while (true) {
            val grown = (part or right(part) or left(part) or below(part) or above(part)) and m
            if (grown == part) return part
            part = grown
        }
    }

    /** The square of [radius] around [cell], clipped to the board. */
    fun box(cell: Int, radius: Int): ULong {
        val row = cell / 8
        val col = cell % 8
        val first = maxOf(0, col - radius)
        val strip = (255uL shr (7 - minOf(7, col + radius) + first)) shl first
        var bits = 0uL
        for (r in maxOf(0, row - radius)..minOf(7, row + radius)) bits = bits or (strip shl (r * 8))
        return bits
    }

    /** Rows and columns within [radius] of [cell], clipped to the board. */
    fun cross(cell: Int, radius: Int): ULong {
        var bits = 0uL
        for (r in maxOf(0, cell / 8 - radius)..minOf(7, cell / 8 + radius)) bits = bits or BoardBitmask.row(r)
        for (c in maxOf(0, cell % 8 - radius)..minOf(7, cell % 8 + radius)) bits = bits or BoardBitmask.col(c)
        return bits
    }

    fun adjacent(a: Int, b: Int) = a in 0..63 && b in 0..63 &&
        (abs(a - b) == 8 || abs(a - b) == 1 && a / 8 == b / 8)
}

/** Every legal swap. Horizontal bit i trades i with i + 1, vertical bit i trades i with i + 8. */
class CrystalSwaps {
    var horizontal = 0uL
        internal set
    var vertical = 0uL
        internal set
    val count get() = horizontal.countOneBits() + vertical.countOneBits()

    /** Row-major, all horizontal swaps first. */
    inline fun forEach(action: (a: Int, b: Int) -> Unit) {
        for (axis in 0..1) {
            var rest = if (axis == 0) horizontal else vertical
            while (rest != 0uL) {
                val i = rest.countTrailingZeroBits()
                rest = rest and (rest - 1uL)
                action(i, if (axis == 0) i + 1 else i + 8)
            }
        }
    }
}

/** Read-only game-loop surface. Take a detached copy before crossing threads. */
interface CrystalBoardView {
    /** Hue index, or -1 for an empty cell. On a PRISM this is the hue it fires when chain-hit. */
    fun color(i: Int): Int
    fun special(i: Int): CrystalSpecial
    /** Crystals that match as [color]. A PRISM matches nothing. */
    fun plane(color: Int): ULong
    val filled: ULong
    val specials: ULong
    val hasMatch: Boolean
    fun isValidSwap(a: Int, b: Int): Boolean
    fun findAllValidSwaps(out: CrystalSwaps = CrystalSwaps()): CrystalSwaps
    fun copy(): CrystalBoard
}

/**
 * Two byte planes hold the crystals. The bit planes are derived in [set] and nowhere else,
 * which turns match detection and swap legality into a handful of shifts per hue.
 */
class CrystalBoard : CrystalBoardView {
    private val colors = ByteArray(64) { -1 }
    private val kinds = ByteArray(64)
    private val planes = LongArray(CrystalColor.entries.size)
    private var prisms = 0uL
    override var filled = 0uL
        private set
    override var specials = 0uL
        private set

    override fun color(i: Int) = colors[i].toInt()
    override fun special(i: Int) = CrystalSpecial.entries[kinds[i].toInt()]
    override fun plane(color: Int) = planes[color].toULong()
    override fun copy() = CrystalBoard().also { it.copyFrom(this) }

    internal fun copyFrom(other: CrystalBoard) {
        other.colors.copyInto(colors)
        other.kinds.copyInto(kinds)
        other.planes.copyInto(planes)
        prisms = other.prisms
        filled = other.filled
        specials = other.specials
    }

    internal fun set(i: Int, color: Int, special: CrystalSpecial = CrystalSpecial.NONE) {
        require(color in planes.indices)
        clear(i)
        val bit = 1uL shl i
        colors[i] = color.toByte()
        kinds[i] = special.ordinal.toByte()
        filled = filled or bit
        if (special != CrystalSpecial.NONE) specials = specials or bit
        if (special == CrystalSpecial.PRISM) prisms = prisms or bit
        else planes[color] = planes[color] or bit.toLong()
    }

    internal fun clear(i: Int) {
        val color = colors[i].toInt()
        if (color < 0) return
        val others = (1uL shl i).inv()
        colors[i] = -1
        kinds[i] = 0
        planes[color] = planes[color] and others.toLong()
        filled = filled and others
        specials = specials and others
        prisms = prisms and others
    }

    internal fun move(from: Int, to: Int) {
        set(to, color(from), special(from))
        clear(from)
    }

    internal fun exchange(a: Int, b: Int) {
        val color = color(a)
        val special = special(a)
        set(a, color(b), special(b))
        set(b, color, special)
    }

    override val hasMatch: Boolean get() {
        for (m in planes) if (Grid.inRows(m.toULong()) or Grid.inColumns(m.toULong()) != 0uL) return true
        return false
    }

    override fun isValidSwap(a: Int, b: Int): Boolean {
        if (!Grid.adjacent(a, b)) return false
        val plane = if (abs(a - b) == 1) horizontalSwaps() else verticalSwaps()
        return (plane shr minOf(a, b)) and 1uL != 0uL
    }

    override fun findAllValidSwaps(out: CrystalSwaps): CrystalSwaps {
        out.horizontal = horizontalSwaps()
        out.vertical = verticalSwaps()
        return out
    }

    internal val hasSwap get() = horizontalSwaps() or verticalSwaps() != 0uL

    /**
     * A crystal of hue m that lands on t completes a run when two more of its hue already sit
     * beside t. The cell it came from is empty of that hue, so that side cannot contribute.
     */
    private fun horizontalSwaps(): ULong {
        var valid = (prisms or Grid.right(prisms) or (specials and Grid.right(specials))) and
            filled and Grid.right(filled)
        for (plane in planes) {
            val m = plane.toULong()
            val up = Grid.above(m)
            val down = Grid.below(m)
            val column = up and Grid.above(up) or (down and Grid.below(down)) or (up and down)
            val onRight = column or (Grid.right(m) and Grid.right(Grid.right(m)))
            val onLeft = column or (Grid.left(m) and Grid.left(Grid.left(m)))
            valid = valid or (m and Grid.right(onRight)) or (Grid.right(m) and onLeft)
        }
        return valid and Grid.right(Grid.ALL)
    }

    private fun verticalSwaps(): ULong {
        var valid = (prisms or Grid.below(prisms) or (specials and Grid.below(specials))) and
            filled and Grid.below(filled)
        for (plane in planes) {
            val m = plane.toULong()
            val left = Grid.left(m)
            val right = Grid.right(m)
            val row = left and Grid.left(left) or (right and Grid.right(right)) or (left and right)
            val onBelow = row or (Grid.below(m) and Grid.below(Grid.below(m)))
            val onAbove = row or (Grid.above(m) and Grid.above(Grid.above(m)))
            valid = valid or (m and Grid.below(onBelow)) or (Grid.below(m) and onAbove)
        }
        return valid
    }
}
