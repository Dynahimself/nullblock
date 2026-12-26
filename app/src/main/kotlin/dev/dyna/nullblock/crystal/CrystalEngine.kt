package dev.dyna.nullblock.crystal

import dev.dyna.nullblock.engine.DailySeed
import dev.dyna.nullblock.engine.SeedCode
import java.time.LocalDate
import java.util.UUID

/** Seed codes are shared with the block game. Each mode salts them into its own stream. */
@androidx.compose.runtime.Immutable
data class CrystalRunInfo(
    val mode: CrystalMode,
    val seed: Long,
    val dailyDate: LocalDate? = null,
    val runId: String = UUID.randomUUID().toString(),
    val startedAtMs: Long = System.currentTimeMillis()
) {
    init {
        require(runId.isNotBlank())
        require((mode == CrystalMode.DAILY) == (dailyDate != null))
        if (dailyDate != null) {
            require(seed == DailySeed.forDate(dailyDate.year, dailyDate.monthValue, dailyDate.dayOfMonth))
        }
    }

    val seedCode = SeedCode.encode(seed)

    companion object {
        fun daily(date: LocalDate) = CrystalRunInfo(CrystalMode.DAILY,
            DailySeed.forDate(date.year, date.monthValue, date.dayOfMonth), date)
    }
}

/** Whole-run counters. [moves] counts swaps. Abilities add to everything else but never to it. */
data class CrystalTotals(
    var moves: Int = 0, var crystals: Int = 0, var cascades: Int = 0, var maxDepth: Int = 0,
    var beams: Int = 0, var novas: Int = 0, var prisms: Int = 0, var triggered: Int = 0,
    var megaCombos: Int = 0, var shuffles: Int = 0, var abilities: Int = 0,
    var score: Long = 0, var activePlayMs: Long = 0
)

data class CrystalSnapshot(
    val info: CrystalRunInfo,
    val board: CrystalBoard,
    val rng: CrystalRngState,
    val totals: CrystalTotals,
    /** Crystals destroyed per [CrystalColor] ordinal. */
    val colorCounts: List<Int>,
    val charge: Int = 0,
    val blitzRemainingMs: Long = 0,
    val pendingAbilities: List<CrystalAbility> = emptyList(),
    val completed: Boolean = false
) {
    /** Null when the mode has no budget. */
    val movesRemaining: Int? get() = info.mode.moveBudget?.minus(totals.moves)
}

enum class CrystalEndReason { MOVES_SPENT, TIME_UP, FORFEIT }

/** Scratch result valid through the next successful swap. Abilities leave it alone. */
class CrystalLastMove internal constructor() {
    var from = 0
        internal set
    var to = 0
        internal set
    var leadColor = CrystalColor.RUBY
        internal set
    var points = 0L
        internal set
    /** Cells that lost a crystal at any point in the chain. */
    var clearedMask = 0uL
        internal set
    var chargeGain = 0
        internal set
    /** Time actually banked in BLITZ, after the cap. */
    var timeBonusMs = 0L
        internal set
    var shuffled = false
        internal set
    /** Abilities used since the swap before this one. */
    var abilities = emptyList<CrystalAbility>()
        internal set
    val metrics = CrystalMetrics()
}

/** Single game-loop owner. Invalid actions leave every observable field unchanged.
 * A detached snapshot is the only state handed to an asynchronous consumer.
 */
class CrystalEngine private constructor(val info: CrystalRunInfo, state: CrystalSnapshot?) {
    constructor(info: CrystalRunInfo) : this(info, null)

    private val mode = info.mode
    private val rng = CrystalRng(info.seed, mode)
    private val resolver = CrystalResolver(mode)
    private val totals = state?.totals?.copy() ?: CrystalTotals()
    private val position = state?.board?.copy() ?: CrystalBoard()
    private val before = CrystalBoard()
    private val swaps = CrystalSwaps()
    private val colorCounts = IntArray(CrystalColor.entries.size)
    private var pending = state?.pendingAbilities?.toList() ?: emptyList()
    val board: CrystalBoardView get() = position
    val lastMove = CrystalLastMove()
    val score get() = totals.score
    val moves get() = totals.moves
    val activePlayMs get() = totals.activePlayMs
    /** Null when the mode has no budget. */
    val movesRemaining: Int? get() = mode.moveBudget?.minus(totals.moves)
    /** Always zero outside BLITZ. */
    var blitzRemainingMs = state?.blitzRemainingMs ?: mode.clockMs
        private set
    /** ARCANE Surge meter, 0 to 100. Always zero in every other mode. */
    var charge = state?.charge ?: 0
        private set
    var endReason: CrystalEndReason? = null
        private set
    val isOver get() = endReason != null
    /** Choreography of the latest swap or ability. */
    val events: List<CrystalFxEvent> get() = resolver.events

    init {
        if (state == null) {
            rng.open(position)
        } else {
            require(board.filled == Grid.ALL && !board.hasMatch)
            require((0..63).all { board.color(it) < mode.hues })
            require(state.colorCounts.size == colorCounts.size && state.colorCounts.all { it >= 0 })
            require(with(totals) {
                minOf(moves, crystals, cascades) >= 0 && minOf(maxDepth, beams, novas) >= 0 &&
                    minOf(prisms, triggered, megaCombos) >= 0 && minOf(shuffles, abilities) >= 0 &&
                    minOf(score, activePlayMs) >= 0 && crystals.toLong() == state.colorCounts.sumOf { it.toLong() }
            })
            require((movesRemaining ?: 1) >= 0)
            require(blitzRemainingMs in 0..mode.clockMs)
            require(if (mode == CrystalMode.ARCANE) charge in 0..CrystalFairnessSpec.maxCharge
                else charge == 0 && pending.isEmpty() && totals.abilities == 0)
            rng.restore(state.rng)
            state.colorCounts.toIntArray().copyInto(colorCounts)
            endReason = expired() ?: if (state.completed) CrystalEndReason.FORFEIT else null
            require(isOver || position.hasSwap)
        }
    }

    companion object {
        fun restore(state: CrystalSnapshot) = CrystalEngine(state.info, state)
    }

    fun snapshot() = CrystalSnapshot(info, position.copy(), rng.save(), totals.copy(), colorCounts.toList(),
        charge, blitzRemainingMs, pending.toList(), isOver)

    /** A spent budget or clock ends the run by itself. Any other finished run was forfeited. */
    private fun expired(): CrystalEndReason? = when {
        movesRemaining == 0 -> CrystalEndReason.MOVES_SPENT
        mode.clockMs > 0 && blitzRemainingMs == 0L -> CrystalEndReason.TIME_UP
        else -> null
    }

    /**
     * Supply foreground elapsed time from a monotonic clock. Wall-clock gaps never count.
     * In BLITZ this can end the run. Time past the last tick was not played and is not counted.
     */
    fun advanceActiveTime(deltaMs: Long) {
        require(deltaMs >= 0)
        if (isOver) return
        val timed = mode.clockMs > 0
        val spent = if (timed) minOf(deltaMs, blitzRemainingMs) else deltaMs
        totals.activePlayMs = Math.addExact(activePlayMs, spent)
        if (timed) blitzRemainingMs -= spent
        endReason = expired()
    }

    /** Ends any active run. Once ended, the original reason is returned unchanged. */
    fun forfeit(): CrystalEndReason = endReason ?: CrystalEndReason.FORFEIT.also { endReason = it }

    /** Moves the crystal on [from] to its neighbour [to]. A mega combo centres on [to]. */
    fun swap(from: Int, to: Int): Boolean {
        if (isOver || !position.isValidSwap(from, to)) return false
        before.copyFrom(position)
        resolver.swap(position, rng, from, to)
        collect()
        totals.moves++
        val gain = if (mode != CrystalMode.ARCANE) 0 else with(resolver) {
            CrystalFairnessSpec.surgeGain(depth, crafted(CrystalSpecial.BEAM_H) + crafted(CrystalSpecial.BEAM_V),
                crafted(CrystalSpecial.NOVA), crafted(CrystalSpecial.PRISM), triggeredCount, combo != MegaComboKind.NONE)
        }
        val time = if (mode.clockMs == 0L) 0L else CrystalFairnessSpec.timeBonusMs(resolver.depth)
        lastMove.from = from
        lastMove.to = to
        lastMove.leadColor = CrystalColor.entries[resolver.leadColor]
        lastMove.points = resolver.points
        lastMove.clearedMask = resolver.clearedMask
        lastMove.chargeGain = minOf(gain, CrystalFairnessSpec.maxCharge - charge)
        lastMove.timeBonusMs = minOf(time, mode.clockMs - blitzRemainingMs)
        lastMove.shuffled = resolver.shuffled
        lastMove.abilities = pending
        charge += lastMove.chargeGain
        blitzRemainingMs += lastMove.timeBonusMs
        pending = emptyList()
        CrystalMoveAnalyzer.analyze(before, from, to, resolver, position, swaps, lastMove.metrics)
        endReason = expired()
        return true
    }

    private fun collect() = with(resolver) {
        totals.score += points
        totals.crystals += cleared
        totals.cascades += depth - 1
        totals.maxDepth = maxOf(totals.maxDepth, depth)
        totals.beams += crafted(CrystalSpecial.BEAM_H) + crafted(CrystalSpecial.BEAM_V)
        totals.novas += crafted(CrystalSpecial.NOVA)
        totals.prisms += crafted(CrystalSpecial.PRISM)
        totals.triggered += triggeredCount
        if (combo != MegaComboKind.NONE) totals.megaCombos++
        if (shuffled) totals.shuffles++
        for (hue in colorCounts.indices) colorCounts[hue] += clearedOf(CrystalColor.entries[hue])
    }

    fun affords(ability: CrystalAbility) = mode == CrystalMode.ARCANE && !isOver && charge >= ability.cost

    /** Destroys one crystal. A special on [cell] fires. */
    fun shatter(cell: Int): Boolean {
        if (cell !in 0..63 || !spend(CrystalAbility.SHATTER)) return false
        resolver.shatter(position, rng, cell)
        collect()
        return true
    }

    /** Upgrades a plain crystal in place. Without a choice, [CrystalFairnessSpec.transmuteDefault] decides. */
    fun transmute(cell: Int, special: CrystalSpecial? = null): Boolean {
        if (cell !in 0..63 || special == CrystalSpecial.NONE || special == CrystalSpecial.PRISM) return false
        if (board.special(cell) != CrystalSpecial.NONE || !spend(CrystalAbility.TRANSMUTE)) return false
        resolver.transmute(position, cell, special ?: CrystalFairnessSpec.transmuteDefault(cell))
        collect()
        charge += CrystalFairnessSpec.transmuteMomentum
        return true
    }

    private fun spend(ability: CrystalAbility): Boolean {
        if (!affords(ability)) return false
        charge -= ability.cost
        totals.abilities++
        pending = pending + ability
        return true
    }
}
