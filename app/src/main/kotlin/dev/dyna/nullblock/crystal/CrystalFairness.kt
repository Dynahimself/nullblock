package dev.dyna.nullblock.crystal

import dev.dyna.nullblock.engine.SplitMix64

/** [moveBudget] is null when moves are unlimited. [clockMs] is zero without a countdown. */
enum class CrystalMode(internal val salt: Long, val hues: Int, val moveBudget: Int?, val clockMs: Long = 0) {
    CLASSIC(0x434c4153534943, 6, 30),
    DAILY(0x4744494c59, 6, 30),
    ZEN(0x475a454e, 6, null),
    BLITZ(0x47424c49545a, 6, null, 75_000),
    ARCANE(0x415243414e45, 5, 35)
}

/** Spent from the ARCANE Surge meter, never from the move budget. */
enum class CrystalAbility(val cost: Int) { SHATTER(40), TRANSMUTE(65) }

enum class MegaComboKind { NONE, CROSS_CLEAVE, HYPER_CROSS, SUPERNOVA, PRISM_STORM, PRISM_NOVA, TOTAL_ANNIHILATION }

/**
 * V1 rules. Nothing below reads the score, streak, clock or remaining moves.
 *
 * DEAL. The seed drives two SplitMix64 streams. The opening is dealt row by row, each cell
 * uniform over the hues that would not complete a run with the cells left of and above it. An
 * opening without a legal swap is dealt again from the same stream. After that, drop n is a
 * uniform hue and a function of (seed, mode, n) only. Each column refills from its lowest gap up,
 * columns left to right. Shuffles use the second stream, so they never shift later drops.
 *
 * MATCH. Runs of three or more. Touching runs of one hue form one group, and a group crafts at
 * most one special: a run of five or more makes a PRISM, otherwise crossing runs make a NOVA,
 * otherwise a run of four makes a beam that fires along the run that made it: a horizontal four
 * makes BEAM_H and sweeps its row, a vertical four makes BEAM_V and sweeps its column.
 * The special appears on the swapped cell, or in a cascade on the crossing or the middle of the
 * run (the earlier middle of an even run). It appears once the blasts of its own match are over.
 * A special already on that cell fires first.
 *
 * SPECIALS. BEAM clears its line, NOVA the 3×3 around it. PRISM has no hue of its own and joins
 * no run. Swapped with a plain crystal it clears that hue. Hit by a blast it clears the hue
 * that forged it, which is the one it displays. Two swapped specials always combine.
 * PRISM_STORM and PRISM_NOVA turn every crystal of the partner's hue, specials included, and set
 * them off in rings around the target cell, one ring per wave, each crystal once. Storm beams alternate in row-major
 * order, in step with the partner, which keeps its own direction.
 *
 * SCORE. An event pays 20 per crystal it destroys plus the bonus below, times (depth + 1) / 2,
 * and ×1.5 in BLITZ. Every term is a multiple of 20, so no award is ever rounded.
 *
 * DEADLOCK. A settled board without a legal swap has its own crystals shuffled, specials
 * included, until it has a swap and no standing match.
 *
 * SURGE (ARCANE only). Each swap charges the meter by [surgeGain]. Abilities score in full but
 * do not charge it, except for the [transmuteMomentum], so every ability is paid for by swaps.
 */
object CrystalFairnessSpec {
    const val version = 1
    const val crystalPoints = 20
    const val maxCharge = 100
    const val transmuteMomentum = 10
    const val cascadeBonusMs = 1_500L

    fun triggerBonus(special: CrystalSpecial) = when (special) {
        CrystalSpecial.NONE -> 0
        CrystalSpecial.BEAM_H, CrystalSpecial.BEAM_V -> 40
        CrystalSpecial.NOVA -> 60
        CrystalSpecial.PRISM -> 100
    }

    fun craftBonus(special: CrystalSpecial) = when (special) {
        CrystalSpecial.NONE -> 0
        CrystalSpecial.BEAM_H, CrystalSpecial.BEAM_V -> 60
        CrystalSpecial.NOVA -> 100
        CrystalSpecial.PRISM -> 200
    }

    fun comboBonus(kind: MegaComboKind) = when (kind) {
        MegaComboKind.NONE -> 0
        MegaComboKind.CROSS_CLEAVE -> 200
        MegaComboKind.SUPERNOVA -> 300
        MegaComboKind.HYPER_CROSS -> 400
        MegaComboKind.PRISM_STORM -> 600
        MegaComboKind.PRISM_NOVA -> 800
        MegaComboKind.TOTAL_ANNIHILATION -> 1000
    }

    /** Depth 1 is the player's own action and pays ×1, then ×1.5, ×2, ×2.5 and so on. */
    fun points(base: Int, depth: Int, mode: CrystalMode): Long =
        base.toLong() * (depth + 1) * (if (mode == CrystalMode.BLITZ) 3 else 2) / 4

    fun surgeGain(depth: Int, beams: Int, novas: Int, prisms: Int, triggered: Int, combo: Boolean) =
        6 * (depth - 1) + 8 * beams + 12 * novas + 20 * prisms + 5 * triggered + if (combo) 15 else 0

    fun timeBonusMs(depth: Int) = cascadeBonusMs * (depth - 1)

    /**
     * TRANSMUTE without an explicit choice picks the widest blast: a NOVA where the whole 3×3
     * fits, otherwise the beam that runs inward from the edge. Corners take the row.
     */
    fun transmuteDefault(cell: Int): CrystalSpecial = when {
        cell % 8 == 0 || cell % 8 == 7 -> CrystalSpecial.BEAM_H
        cell / 8 == 0 || cell / 8 == 7 -> CrystalSpecial.BEAM_V
        else -> CrystalSpecial.NOVA
    }
}

data class CrystalRngState(val drops: Long, val shuffles: Long, val dropped: Long)

/** Sees the board only to keep the opening and a deadlock shuffle legal. Never sees the run. */
class CrystalRng(seed: Long, private val mode: CrystalMode) {
    private val drops = SplitMix64(seed xor mode.salt)
    private val shuffles = SplitMix64(seed xor mode.salt xor 0x53485546464c45)
    private val order = IntArray(64)
    /** Crystals dropped since the opening. */
    var dropped = 0L
        private set

    fun next(): Int {
        dropped++
        return drops.bounded(mode.hues)
    }

    internal fun open(board: CrystalBoard) {
        do {
            for (i in 0..63) {
                var banned = 0
                if (i % 8 >= 2 && board.color(i - 1) == board.color(i - 2)) banned = 1 shl board.color(i - 1)
                if (i >= 16 && board.color(i - 8) == board.color(i - 16)) banned = banned or (1 shl board.color(i - 8))
                var skip = drops.bounded(mode.hues - banned.countOneBits())
                var hue = 0
                while (banned shr hue and 1 != 0 || skip-- > 0) hue++
                board.set(i, hue)
            }
        } while (!board.hasSwap)
    }

    /**
     * Fisher-Yates from last to first. [source] receives the old cell of every crystal. Measured on
     * dealt boards, 9.5% of permutations are legal with six hues and 3.5% with five, so natural play
     * never nears the limit. It exists because a hand-made board can hold too much of one hue for
     * any legal order: past it the plain crystals are recoloured as well.
     */
    internal fun shuffle(board: CrystalBoard, source: IntArray) {
        val old = board.copy()
        for (i in 0..63) order[i] = i
        var attempts = 0
        do {
            for (i in 63 downTo 1) {
                val j = shuffles.bounded(i + 1)
                val held = order[i]
                order[i] = order[j]
                order[j] = held
            }
            val recolour = ++attempts > 1000
            for (i in 0..63) {
                val special = old.special(order[i])
                val hue = if (recolour && special == CrystalSpecial.NONE) shuffles.bounded(mode.hues) else old.color(order[i])
                board.set(i, hue, special)
            }
        } while (board.hasMatch || !board.hasSwap)
        order.copyInto(source)
    }

    fun save() = CrystalRngState(drops.state, shuffles.state, dropped)

    internal fun restore(state: CrystalRngState) {
        require(state.dropped >= 0)
        drops.state = state.drops
        shuffles.state = state.shuffles
        dropped = state.dropped
    }
}
