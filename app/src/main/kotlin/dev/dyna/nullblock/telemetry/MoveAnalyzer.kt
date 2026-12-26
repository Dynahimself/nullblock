package dev.dyna.nullblock.telemetry

import dev.dyna.nullblock.engine.*

/** Owned scratch result. Copy at a persistence boundary, never per candidate. */
data class BoardMetrics(
    var occupancyCount: Int = 0,
    var isolatedHoles: Int = 0,
    var surfaceRoughness: Int = 0,
    var maxEmptySquare: Int = 0,
    var validCatalogPlacements: Int = 0,
    var maxPossibleLinesForPiece: Int = 0,
    var missedClear: Boolean = false
) {
    val occupancyRatio get() = occupancyCount / 64.0
}

object MoveAnalyzer {
    private const val LEFT = 0x0101010101010101uL
    private const val RIGHT = 0x8080808080808080uL
    private const val BORDER = 0xff818181818181ffuL

    private fun neighbors(bits: ULong) =
        ((bits and LEFT.inv()) shr 1) or ((bits and RIGHT.inv()) shl 1) or
            (bits shr 8) or (bits shl 8)

    // Count cells, not regions. All singletons count, dominoes must be interior.
    private fun holes(empty: ULong): Int {
        val singles = empty and neighbors(empty).inv()
        var remaining = empty and singles.inv() and BORDER.inv()
        var count = singles.countOneBits()
        while (remaining != 0uL) {
            val cell = remaining and (0uL - remaining)
            remaining = remaining xor cell
            val adjacent = neighbors(cell) and empty
            if (adjacent.countOneBits() == 1 && adjacent and remaining != 0uL &&
                neighbors(adjacent) and empty == cell) {
                count += 2
                remaining = remaining xor adjacent
            }
        }
        return count
    }

    private fun square(empty: ULong): Int {
        var corners = empty
        var size = 0
        while (corners != 0uL) {
            size++
            val horizontal = corners and (corners shr 1) and RIGHT.inv()
            corners = horizontal and (horizontal shr 8)
        }
        return size
    }

    fun analyze(before: BoardBitmask, after: BoardBitmask, piece: PieceDef,
        actualLinesCleared: Int, out: BoardMetrics): BoardMetrics {
        val bits = after.bits
        out.occupancyCount = bits.countOneBits()
        out.isolatedHoles = holes(bits.inv())
        out.surfaceRoughness = ((bits xor (bits shr 1)) and RIGHT.inv()).countOneBits() +
            ((bits xor (bits shr 8)) and 0x00ffffffffffffffuL).countOneBits()
        out.maxEmptySquare = square(bits.inv())
        var total = 0
        for (i in PieceCatalog.dealt.indices) {
            total += after.findAllValidPlacements(PieceCatalog.dealt[i]).countOneBits()
        }
        out.validCatalogPlacements = total
        var best = 0
        var legal = before.findAllValidPlacements(piece)
        while (legal != 0uL) {
            val occupied = before.bits or piece.maskAt(legal.countTrailingZeroBits())
            best = maxOf(best, BoardBitmask(occupied).detectCompletedLines().count)
            legal = legal and (legal - 1uL)
        }
        out.maxPossibleLinesForPiece = best
        out.missedClear = best > actualLinesCleared
        return out
    }
}
