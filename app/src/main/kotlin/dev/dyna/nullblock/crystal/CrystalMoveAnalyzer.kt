package dev.dyna.nullblock.crystal

/** Owned scratch result. Copy at a persistence boundary, never per candidate. */
data class CrystalMetrics(
    var cascadeDepth: Int = 0,
    var crystalsCleared: Int = 0,
    var specialsCreatedMask: Int = 0,
    var specialsCreatedCount: Int = 0,
    var specialsTriggeredMask: Int = 0,
    var specialsTriggeredCount: Int = 0,
    var megaComboKind: MegaComboKind = MegaComboKind.NONE,
    var validSwapsAfter: Int = 0,
    /** 0 a plain match, 1 a beam or nova craft, 2 a prism craft or mega combo. */
    var bestAvailableCraftBefore: Int = 0,
    var missedSpecialCraft: Boolean = false
)

/**
 * Judges a swap by what the player could see. The craft tier counts only the match under the
 * swapped crystals. Cascade luck never excuses or causes a missed craft.
 */
object CrystalMoveAnalyzer {
    private fun length(plane: ULong, cell: Int, step: Int, room: Int): Int {
        var i = cell
        var n = 0
        while (n < room) {
            i += step
            if ((plane shr i) and 1uL == 0uL) break
            n++
        }
        return n
    }

    /** Tier of the match made by [hue] landing on [cell] after it left [origin], or -1 without a match. */
    private fun landing(board: CrystalBoardView, hue: Int, cell: Int, origin: Int): Int {
        val plane = board.plane(hue) and (1uL shl origin).inv()
        val row = cell / 8
        val col = cell % 8
        val across = 1 + length(plane, cell, -1, col) + length(plane, cell, 1, 7 - col)
        val down = 1 + length(plane, cell, -8, row) + length(plane, cell, 8, 7 - row)
        return when {
            across >= 5 || down >= 5 -> 2
            across >= 3 && down >= 3 || across == 4 || down == 4 -> 1
            across >= 3 || down >= 3 -> 0
            else -> -1
        }
    }

    /** -1 for an illegal swap. A prism on a plain crystal is legal but crafts nothing, so it is 0. */
    fun craftTier(board: CrystalBoardView, a: Int, b: Int): Int {
        if (!Grid.adjacent(a, b) || board.color(a) < 0 || board.color(b) < 0) return -1
        val first = board.special(a)
        val second = board.special(b)
        if (first != CrystalSpecial.NONE && second != CrystalSpecial.NONE) return 2
        if (first == CrystalSpecial.PRISM || second == CrystalSpecial.PRISM) return 0
        if (board.color(a) == board.color(b)) return -1
        return maxOf(landing(board, board.color(a), b, a), landing(board, board.color(b), a, b))
    }

    fun bestCraft(board: CrystalBoardView, swaps: CrystalSwaps): Int {
        var best = 0
        swaps.forEach { a, b ->
            best = maxOf(best, craftTier(board, a, b))
            if (best == 2) return 2
        }
        return best
    }

    /** [before] and [after] are settled boards, [result] the resolution of the swap between them. */
    fun analyze(before: CrystalBoardView, from: Int, to: Int, result: CrystalResolver, after: CrystalBoardView,
        swaps: CrystalSwaps, out: CrystalMetrics): CrystalMetrics {
        out.cascadeDepth = result.depth
        out.crystalsCleared = result.cleared
        out.specialsCreatedMask = result.createdMask
        out.specialsCreatedCount = result.createdCount
        out.specialsTriggeredMask = result.triggeredMask
        out.specialsTriggeredCount = result.triggeredCount
        out.megaComboKind = result.combo
        out.bestAvailableCraftBefore = bestCraft(before, before.findAllValidSwaps(swaps))
        out.missedSpecialCraft = out.bestAvailableCraftBefore > craftTier(before, from, to)
        out.validSwapsAfter = after.findAllValidSwaps(swaps).count
        return out
    }
}
