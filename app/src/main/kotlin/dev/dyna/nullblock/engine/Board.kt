@file:OptIn(ExperimentalUnsignedTypes::class)

package dev.dyna.nullblock.engine

@JvmInline
value class Lines(val packed: Int) {
    val rows get() = packed and 255
    val cols get() = packed ushr 8
    val count get() = packed.countOneBits()
    val cells: ULong get() {
        var bits = 0uL
        for (i in 0..7) {
            if (rows and (1 shl i) != 0) bits = bits or BoardBitmask.row(i)
            if (cols and (1 shl i) != 0) bits = bits or BoardBitmask.col(i)
        }
        return bits
    }
}

@JvmInline
value class BoardBitmask(val bits: ULong) {
    companion object {
        private val rows = ULongArray(8) { 255uL shl (it * 8) }
        private val cols = ULongArray(8) { 0x0101010101010101uL shl it }
        fun row(index: Int) = rows[index]
        fun col(index: Int) = cols[index]
    }

    fun canPlace(piece: PieceDef, row: Int, col: Int): Boolean {
        val mask = piece.placementMask(row, col)
        return mask != 0uL && bits and mask == 0uL
    }

    /** Bit i is set iff anchor i is legal. Intersect all translated empty planes. */
    fun findAllValidPlacements(piece: PieceDef): ULong {
        var available = piece.anchors
        for (cell in 0 until piece.cellCount) {
            available = available and (bits shr piece.offset(cell)).inv()
        }
        return available
    }

    fun detectCompletedLines(): Lines {
        var complete = 0
        for (i in 0..7) {
            if (bits and rows[i] == rows[i]) complete = complete or (1 shl i)
            if (bits and cols[i] == cols[i]) complete = complete or (256 shl i)
        }
        return Lines(complete)
    }
}

/** Read-only game-loop surface. Take a detached copy before crossing threads. */
interface BoardView {
    val mask: BoardBitmask
    fun copy(): BoardState
    fun colorId(i: Int): Byte
    fun special(i: Int): SpecialTileType
    fun armorHp(i: Int): Byte
    fun canPlace(piece: PieceDef, row: Int, col: Int): Boolean
    fun detectCompletedLines(): Lines
    fun findAllValidPlacements(piece: PieceDef): ULong
    fun canAnyPieceFit(tray: Array<TrayPiece?>): Boolean
}

/** Single owner. copy() detaches all three planes for rendering, storage or simulation. */
class BoardState private constructor(
    initial: BoardBitmask,
    private val colors: ByteArray,
    private val types: ByteArray,
    private val armor: ByteArray
) : BoardView {
    constructor() : this(BoardBitmask(0uL), ByteArray(64), ByteArray(64), ByteArray(64))

    override var mask = initial
        private set
    override fun copy() = BoardState(mask, colors.copyOf(), types.copyOf(), armor.copyOf())
    override fun colorId(i: Int) = colors[i]
    override fun special(i: Int) = SpecialTileType.entries[types[i].toInt()]
    override fun armorHp(i: Int) = armor[i]
    override fun canPlace(piece: PieceDef, row: Int, col: Int) = mask.canPlace(piece, row, col)
    override fun detectCompletedLines() = mask.detectCompletedLines()
    override fun findAllValidPlacements(piece: PieceDef) = mask.findAllValidPlacements(piece)
    override fun canAnyPieceFit(tray: Array<TrayPiece?>): Boolean {
        for (p in tray) if (p != null && findAllValidPlacements(p.def) != 0uL) return true
        return false
    }

    fun place(piece: PieceDef, row: Int, col: Int, special: SpecialTileType = SpecialTileType.NONE,
        specialCell: Int = 0): Boolean {
        if (!canPlace(piece, row, col) || specialCell !in 0 until piece.cellCount) return false
        val anchor = row * 8 + col
        for (j in 0 until piece.cellCount) {
            val i = anchor + piece.offset(j)
            val tile = if (j == specialCell) special else SpecialTileType.NONE
            setCell(i, piece.colorId, tile, if (tile == SpecialTileType.ARMOR) 2 else 0)
        }
        return true
    }

    internal fun setCell(i: Int, color: Byte, tile: SpecialTileType, hp: Byte) {
        require(color.toInt() in Accent.entries.indices)
        require(if (tile == SpecialTileType.ARMOR) hp.toInt() in 1..2 else hp.toInt() == 0)
        colors[i] = color
        types[i] = tile.ordinal.toByte()
        armor[i] = hp
        mask = BoardBitmask(mask.bits or (1uL shl i))
    }

    internal fun clear(cells: ULong) {
        var hit = cells and mask.bits
        mask = BoardBitmask(mask.bits and hit.inv())
        while (hit != 0uL) {
            val i = hit.countTrailingZeroBits()
            colors[i] = 0
            types[i] = 0
            armor[i] = 0
            hit = hit and (hit - 1uL)
        }
    }
}
