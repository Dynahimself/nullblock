package dev.dyna.nullblock.engine

import dev.dyna.nullblock.flux.novaCells
import dev.dyna.nullblock.flux.prismCells

/**
 * Ruleset 2, [BlockDealing.WEIGHTED]. Any change here breaks shared NW seeds and saved runs.
 *
 * 1. Every shape has a fixed [PieceDef.weight]. It shrinks in proportion once fewer than one in
 *    [FairnessSpec.roomShare] of the shape's places on an empty board are open. A shape with
 *    nowhere to go is not drawn.
 * 2. No shape appears twice in a tray, unless nothing else fits.
 * 3. A tray is dealt only if all of it can be placed, in some order, counting the lines cleared on
 *    the way. If not, the whole tray is drawn again.
 *
 * So no deal ends a run by itself. Finding the order and the places stays the player's job. The board
 * is the only thing read: never the score, streak, clock, charge or history, and a shape gains nothing
 * by completing a line. Deals follow from the seed and the placements. Integers only, so they
 * replay the same on every device.
 */
internal class WeightedTrayGenerator(seed: Long, private val mode: GameMode) : TrayGenerator {
    private val random = SplitMix64(seed xor mode.salt xor SALT)
    private val decoration = SplitMix64(seed xor mode.salt xor SALT xor 0x5350454349414cL)
    private val ahead = TrayLookahead()
    private val weights = IntArray(PieceCatalog.dealt.size)
    private val left = IntArray(weights.size)
    private var draws = 0L

    override fun deal(slots: Array<TrayPiece?>, which: Int, board: BoardView) {
        ahead.load(board)
        for (i in weights.indices) {
            val def = PieceCatalog.dealt[i]
            val places = def.anchors.countOneBits()
            val open = ahead.room(0, def).countOneBits()
            weights[i] = def.weight * SCALE * minOf(places, open * FairnessSpec.roomShare) / places
        }
        var attempt = 0
        while (attempt++ < FairnessSpec.dealAttempts && draw(slots, which)) {
            if (ahead.canFinish(slots, which)) {
                draws += which.countOneBits()
                return
            }
        }
        build(slots, which)
        draws += which.countOneBits()
    }

    /** False when too few different shapes fit to fill the tray. */
    private fun draw(slots: Array<TrayPiece?>, which: Int): Boolean {
        weights.copyInto(left)
        var nth = draws
        for (i in slots.indices) {
            if (which and (1 shl i) == 0) continue
            val shape = pick()
            if (shape < 0) return false
            left[shape] = 0
            slots[i] = DealtPieces.get(shape, ++nth, mode, decoration)
        }
        return true
    }

    /** An index into [left] by weight, or -1 when every weight is zero. */
    private fun pick(): Int {
        var total = 0
        for (weight in left) total += weight
        if (total == 0) return -1
        var at = random.bounded(total)
        var i = 0
        while (at >= left[i]) at -= left[i++]
        return i
    }

    /**
     * The last resort on a nearly full board. Each piece is drawn from the shapes that fit after the
     * ones before it have been placed, so the tray can be finished by construction. The dot always fits:
     * a line without a gap would have cleared.
     */
    private fun build(slots: Array<TrayPiece?>, which: Int) {
        var nth = draws
        var level = 0
        var used = 0
        for (i in slots.indices) {
            if (which and (1 shl i) == 0) continue
            var fresh = 0
            for (n in left.indices) if (ahead.room(level, PieceCatalog.dealt[n]) != 0uL) fresh = fresh or (1 shl n)
            if (fresh and used.inv() != 0) fresh = fresh and used.inv()
            for (n in left.indices) left[n] = if (fresh and (1 shl n) != 0) PieceCatalog.dealt[n].weight else 0
            val shape = pick().coerceAtLeast(0)
            used = used or (1 shl shape)
            val piece = DealtPieces.get(shape, ++nth, mode, decoration)
            slots[i] = piece
            var open = ahead.room(level, piece.def)
            if (open == 0uL || level == TrayLookahead.LAST) continue
            repeat(random.bounded(open.countOneBits())) { open = open and (open - 1uL) }
            ahead.place(level++, piece, open.countTrailingZeroBits())
        }
    }

    override fun save() = GeneratorState(random.state, decoration.state, draws, emptyList())

    override fun restore(state: GeneratorState) {
        require(state.draws >= 0 && state.order.isEmpty())
        random.state = state.random
        decoration.state = state.decoration
        draws = state.draws
    }

    private companion object {
        const val SALT = 0x5745494748544544L
        const val SCALE = 1000
    }
}

/**
 * Plays a tray out on bitmasks with the clears and chain reactions of the real board. Level n is the
 * board after n placements. Preallocated, because every refill runs it.
 */
internal class TrayLookahead {
    private val cells = LongArray(LAST + 1)
    private val novas = LongArray(LAST + 1)
    private val prisms = LongArray(LAST + 1)
    /** Armor that has not been hit. It outlasts one hit. Cracked armor goes like any other block. */
    private val armor = LongArray(LAST + 1)

    fun load(board: BoardView) {
        var nova = 0uL
        var prism = 0uL
        var intact = 0uL
        var rest = board.mask.bits
        cells[0] = rest.toLong()
        while (rest != 0uL) {
            val i = rest.countTrailingZeroBits()
            rest = rest and (rest - 1uL)
            when (board.special(i)) {
                SpecialTileType.NOVA -> nova = nova or (1uL shl i)
                SpecialTileType.PRISM -> prism = prism or (1uL shl i)
                SpecialTileType.ARMOR -> if (board.armorHp(i).toInt() == 2) intact = intact or (1uL shl i)
                SpecialTileType.AMP, SpecialTileType.NONE -> Unit
            }
        }
        novas[0] = nova.toLong()
        prisms[0] = prism.toLong()
        armor[0] = intact.toLong()
    }

    fun mask(level: Int): ULong = cells[level].toULong()
    fun room(level: Int, piece: PieceDef): ULong = BoardBitmask(mask(level)).findAllValidPlacements(piece)

    /** Writes the next level. True if the placement completed a line. */
    fun place(level: Int, piece: TrayPiece, at: Int): Boolean {
        var board = mask(level) or piece.def.maskAt(at)
        var nova = novas[level].toULong()
        var prism = prisms[level].toULong()
        var intact = armor[level].toULong()
        val special = 1uL shl (at + piece.def.offset(piece.specialCell))
        when (piece.special) {
            SpecialTileType.NOVA -> nova = nova or special
            SpecialTileType.PRISM -> prism = prism or special
            SpecialTileType.ARMOR -> intact = intact or special
            SpecialTileType.AMP, SpecialTileType.NONE -> Unit
        }
        val lines = BoardBitmask(board).detectCompletedLines()
        var hits = if (lines.count > 0) lines.cells else 0uL
        while (hits != 0uL) {
            val removed = hits and intact.inv()
            intact = intact and hits.inv()
            var next = 0uL
            var firing = removed and (nova or prism)
            while (firing != 0uL) {
                val i = firing.countTrailingZeroBits()
                firing = firing and (firing - 1uL)
                next = next or if (nova and (1uL shl i) != 0uL) novaCells(i) else prismCells(i)
            }
            board = board and removed.inv()
            nova = nova and removed.inv()
            prism = prism and removed.inv()
            hits = next and board
        }
        cells[level + 1] = board.toLong()
        novas[level + 1] = nova.toLong()
        prisms[level + 1] = prism.toLong()
        armor[level + 1] = intact.toLong()
        return lines.count > 0
    }

    /** Whether some order and choice of places gets every piece in the slots of [which] down. */
    fun canFinish(tray: Array<TrayPiece?>, which: Int): Boolean = search(tray, which, 0, ordered = true, cleared = false)

    /**
     * Until a line goes, the same pieces in the same places work in any order. So orders other than
     * slot order count only after a clear, which spares most of the search.
     */
    private fun search(tray: Array<TrayPiece?>, rest: Int, level: Int, ordered: Boolean, cleared: Boolean): Boolean {
        for (slot in 0..2) {
            val bit = 1 shl slot
            if (rest and bit == 0) continue
            val piece = tray[slot]!!
            val inOrder = ordered && rest and (bit - 1) == 0
            if (rest == bit) return (inOrder || cleared) && room(level, piece.def) != 0uL
            var open = room(level, piece.def)
            while (open != 0uL) {
                val at = open.countTrailingZeroBits()
                open = open and (open - 1uL)
                val hit = place(level, piece, at)
                if (search(tray, rest xor bit, level + 1, inOrder, cleared || hit)) return true
            }
        }
        return false
    }

    companion object {
        const val LAST = 2
    }
}
