package dev.dyna.nullblock.engine

import dev.dyna.nullblock.flux.*
import dev.dyna.nullblock.telemetry.BoardMetrics
import dev.dyna.nullblock.telemetry.MoveAnalyzer
import java.time.LocalDate
import java.util.UUID

@androidx.compose.runtime.Immutable
data class RunInfo(
    val mode: GameMode,
    val seed: Long,
    val dailyDate: LocalDate? = null,
    val runId: String = UUID.randomUUID().toString(),
    val startedAtMs: Long = System.currentTimeMillis(),
    val dealing: BlockDealing = BlockDealing.RANDOM
) {
    init {
        require(runId.isNotBlank())
        require((mode == GameMode.PURE_DAILY) == (dailyDate != null))
        // A weighted deal answers to the board, and a Daily has to be the same for everyone.
        require(dailyDate == null || dealing == BlockDealing.RANDOM)
        if (dailyDate != null) {
            require(seed == DailySeed.forDate(dailyDate.year, dailyDate.monthValue, dailyDate.dayOfMonth))
        }
    }

    val seedCode = SeedCode.encode(seed, dealing)

    companion object {
        fun daily(date: LocalDate) = RunInfo(GameMode.PURE_DAILY,
            DailySeed.forDate(date.year, date.monthValue, date.dayOfMonth), date)
    }
}

data class RunTotals(
    var moves: Int = 0, var blocks: Int = 0, var lines: Int = 0, var maxStreak: Int = 0,
    var maxMulti: Int = 0, var perfectClears: Int = 0, var abilities: Int = 0,
    var specials: Int = 0, var score: Long = 0, var activePlayMs: Long = 0, var zenReliefs: Int = 0
)

data class GameSnapshot(
    val info: RunInfo,
    val board: BoardState,
    val tray: List<TrayPiece?>,
    val generator: GeneratorState,
    val drawCounts: List<Int>,
    val totals: RunTotals,
    val comboStreak: Int,
    val streakMovesRemaining: Int,
    val charge: Int,
    val pendingAbilities: List<Ability>,
    val completed: Boolean = false,
    val blitzRemainingMs: Long = 0
)

data class Death(val board: BoardBitmask, val blocked: List<TrayPiece>, val reason: DeathReason) {
    val pieceId get() = blocked.first().def.id
}

/** Scratch result valid through the next successful placement. */
class LastMove internal constructor() {
    lateinit var piece: TrayPiece
        internal set
    var row = 0
        internal set
    var col = 0
        internal set
    var lines = Lines(0)
        internal set
    var points = 0L
        internal set
    var perfect = false
        internal set
    var specialsMask = 0
        internal set
    var abilities = emptyList<Ability>()
        internal set
    /** Time actually banked in BLITZ, after the cap. */
    var timeBonusMs = 0L
        internal set
    /** Lines dissolved by Zen Relief after this placement and refill. Empty when the tray fitted. */
    var reliefLines = Lines(0)
        internal set
    /** Only the blocks relief removed. [metrics] and [perfect] describe the board before it. */
    var reliefCells = 0uL
        internal set
    val metrics = BoardMetrics()
}

/** Single game-loop owner. Invalid actions leave every observable field unchanged.
 * A detached snapshot is the only state handed to an asynchronous consumer.
 */
class GameEngine private constructor(val info: RunInfo, state: GameSnapshot?) {
    constructor(info: RunInfo) : this(info, null)

    private val generator = TrayGenerator.of(info)
    private val slots = arrayOfNulls<TrayPiece>(3)
    private val draws = IntArray(PieceCatalog.dealt.size)
    private val flux = if (info.mode == GameMode.FLUX) FluxResolver() else null
    private val blitz = info.mode == GameMode.BLITZ
    private var pending = state?.pendingAbilities?.toList() ?: emptyList()
    private val totals = state?.totals?.copy() ?: RunTotals()
    private val position = state?.board?.copy() ?: BoardState()
    val board: BoardView get() = position
    val lastMove = LastMove()
    val score get() = totals.score
    val moves get() = totals.moves
    val activePlayMs get() = totals.activePlayMs
    val zenReliefs get() = totals.zenReliefs
    /** Counts down from [FairnessSpec.blitzBankMs] in BLITZ. Always zero in every other mode. */
    var blitzRemainingMs = state?.blitzRemainingMs ?: if (blitz) FairnessSpec.blitzBankMs else 0L
        private set
    var comboStreak = state?.comboStreak ?: 0
        private set
    var streakMovesRemaining = state?.streakMovesRemaining ?: 0
        private set
    var charge = state?.charge ?: 0
        private set
    var death: Death? = null
        private set
    val deathReason get() = death?.reason
    val isSurgeRescueRequired: Boolean
        get() = death == null && flux != null && !board.canAnyPieceFit(slots)
    val events: List<FxEvent> get() = flux?.events ?: emptyList()

    init {
        if (state == null) {
            deal(0b111)
        } else {
            require(state.tray.size == 3 && state.tray.any { it != null })
            require(charge in 0..100 && comboStreak >= 0 && streakMovesRemaining in 0..FairnessSpec.streakWindow)
            require((streakMovesRemaining == 0) == (comboStreak == 0))
            require(state.drawCounts.size == draws.size && state.drawCounts.all { it >= 0 })
            require(state.drawCounts.sumOf { it.toLong() } == state.generator.draws)
            require(totals.activePlayMs >= 0 && totals.moves >= 0 && totals.score >= 0)
            require(totals.blocks >= totals.moves && totals.lines >= 0 && totals.perfectClears >= 0)
            require(totals.abilities >= 0 && totals.specials >= 0)
            require(if (blitz) blitzRemainingMs in 0..FairnessSpec.blitzBankMs else blitzRemainingMs == 0L)
            require(totals.zenReliefs == 0 || info.mode == GameMode.ZEN && totals.zenReliefs > 0)
            if (flux == null) {
                require(charge == 0 && pending.isEmpty() && totals.abilities == 0 && totals.specials == 0)
                require((0..63).all { board.special(it) == SpecialTileType.NONE })
                require(state.tray.filterNotNull().all {
                    it.special == SpecialTileType.NONE && it.def in PieceCatalog.dealt
                })
            }
            generator.restore(state.generator)
            state.drawCounts.toIntArray().copyInto(draws)
            state.tray.toTypedArray().copyInto(slots)
            if (state.completed || blitz && blitzRemainingMs == 0L) endRun(terminalReason()) else checkDeath()
        }
    }

    companion object {
        fun restore(state: GameSnapshot) = GameEngine(state.info, state)
    }

    fun piece(slot: Int) = slots[slot]
    fun snapshot() = GameSnapshot(info, board.copy(), slots.toList(), generator.save(), draws.toList(),
        totals.copy(), comboStreak, streakMovesRemaining, charge, pending.toList(), death != null,
        blitzRemainingMs)

    /**
     * Supply foreground elapsed time from a monotonic clock. Wall-clock gaps never count.
     * In BLITZ this can end the run. Time past the last tick was not played and is not counted.
     */
    fun advanceActiveTime(deltaMs: Long) {
        require(deltaMs >= 0)
        if (death != null) return
        val spent = if (blitz) minOf(deltaMs, blitzRemainingMs) else deltaMs
        totals.activePlayMs = Math.addExact(activePlayMs, spent)
        if (!blitz) return
        blitzRemainingMs -= spent
        if (blitzRemainingMs == 0L) endRun(DeathReason.TIME_UP)
    }

    private fun deal(which: Int) {
        generator.deal(slots, which, board)
        for (i in slots.indices) if (which and (1 shl i) != 0) draws[PieceCatalog.dealt.indexOf(slots[i]!!.def)]++
    }

    private fun checkDeath() {
        if (board.canAnyPieceFit(slots)) return
        if (flux != null && canRescue()) return
        if (info.mode == GameMode.ZEN) relieve() else endRun(DeathReason.NO_SPACE)
    }

    /** Rank the first four lines on the blocked board, then clear them together. Rules in [FairnessSpec]. */
    private fun relieve() {
        val before = board.mask.bits
        var lines = 0
        repeat(FairnessSpec.reliefRows) { lines = lines or fullest(0, 8, lines) }
        repeat(FairnessSpec.reliefCols) { lines = lines or fullest(8, 16, lines) }
        position.clear(Lines(lines).cells)
        // Every pass removes at least one block, and an empty board takes any piece.
        while (!board.canAnyPieceFit(slots)) {
            val next = fullest(0, 16, 0)
            position.clear(Lines(next).cells)
            lines = lines or next
        }
        comboStreak = 0
        streakMovesRemaining = 0
        totals.zenReliefs++
        lastMove.reliefLines = Lines(lines)
        lastMove.reliefCells = before and board.mask.bits.inv()
    }

    /** One bit in [Lines.packed] order, skipping lines already in [taken]. */
    private fun fullest(first: Int, end: Int, taken: Int): Int {
        var best = 0
        var most = -1
        for (i in first until end) {
            val line = 1 shl i
            if (taken and line != 0) continue
            val filled = (Lines(line).cells and board.mask.bits).countOneBits()
            if (filled > most) {
                most = filled
                best = line
            }
        }
        return best
    }

    private fun canRescue(): Boolean {
        // Reroll and Purge are legal attempts. Recheck the resulting board in finishAbility.
        if (charge >= Ability.PURGE.cost && board.mask.bits != 0uL) return true
        if (charge >= Ability.REROLL.cost) return true
        val turns = minOf(3, charge / Ability.ROTATE.cost)
        if (turns == 0) return false
        for (slot in slots) {
            var piece = slot?.def ?: continue
            for (turn in 1..turns) {
                val next = piece.rotate90Cw()
                if (next === piece) break
                if (board.findAllValidPlacements(next) != 0uL) return true
                piece = next
            }
        }
        return false
    }

    private fun endRun(reason: DeathReason) = Death(board.mask, slots.filterNotNull(), reason).also { death = it }

    /** A finished position implies its own ending, including snapshots written before reasons existed. */
    private fun terminalReason() = when {
        blitz && blitzRemainingMs == 0L -> DeathReason.TIME_UP
        board.canAnyPieceFit(slots) || flux != null && canRescue() -> DeathReason.FORFEIT
        else -> DeathReason.NO_SPACE
    }

    /** Ends any active run. Once ended, the original death is returned unchanged. */
    fun forfeit(): Death = death ?: endRun(DeathReason.FORFEIT)

    fun place(slot: Int, row: Int, col: Int): Boolean {
        if (death != null || slot !in slots.indices) return false
        val piece = slots[slot] ?: return false
        val before = board.mask
        if (!position.place(piece.def, row, col, piece.special, piece.specialCell)) return false
        slots[slot] = null
        lastMove.reliefLines = Lines(0)
        lastMove.reliefCells = 0uL
        lastMove.timeBonusMs = 0
        val lines = board.detectCompletedLines()
        if (lines.count > 0) {
            comboStreak++
            streakMovesRemaining = FairnessSpec.streakWindow
        } else if (streakMovesRemaining > 0 && --streakMovesRemaining == 0) {
            comboStreak = 0
        }
        val previous = score
        totals.score += piece.def.cellCount
        if (flux != null) {
            flux.reset(charge)
            if (lines.count > 0) flux.resolve(position, lines, comboStreak)
            collectFlux(flux)
        } else if (lines.count > 0) {
            position.clear(lines.cells)
            totals.score += if (blitz) FairnessSpec.blitzClearScore(lines.count, comboStreak)
                else FairnessSpec.clearScore(lines.count, comboStreak)
            if (blitz) {
                val bonus = FairnessSpec.blitzBonusMs(lines.count, comboStreak)
                lastMove.timeBonusMs = minOf(bonus, FairnessSpec.blitzBankMs - blitzRemainingMs)
                blitzRemainingMs += lastMove.timeBonusMs
            }
            if (board.mask.bits == 0uL) {
                totals.score += FairnessSpec.perfectBonus(comboStreak)
                totals.perfectClears++
            }
        }
        totals.moves++
        totals.blocks += piece.def.cellCount
        totals.lines += lines.count
        totals.maxMulti = maxOf(totals.maxMulti, lines.count)
        totals.maxStreak = maxOf(totals.maxStreak, comboStreak)

        lastMove.piece = piece
        lastMove.row = row
        lastMove.col = col
        lastMove.lines = lines
        lastMove.perfect = board.mask.bits == 0uL
        lastMove.points = score - previous
        lastMove.specialsMask = flux?.triggeredMask ?: 0
        lastMove.abilities = pending
        pending = emptyList()
        MoveAnalyzer.analyze(before, board.mask, piece.def, lines.count, lastMove.metrics)
        if (slots[0] == null && slots[1] == null && slots[2] == null) deal(0b111)
        checkDeath()
        return true
    }

    private fun collectFlux(resolver: FluxResolver) {
        totals.specials += resolver.triggerCount
        totals.score += resolver.points
        if (resolver.perfect) totals.perfectClears++
        charge = resolver.charge
    }

    fun rotate(slot: Int): Boolean {
        val p = slots.getOrNull(slot) ?: return false
        if (p.def.rotate90Cw() === p.def) return false
        val resolver = spend(Ability.ROTATE, slot) ?: return false
        slots[slot] = p.rotate90Cw()
        finishAbility(resolver)
        return true
    }

    fun purge(axis: Axis, index: Int): Boolean {
        if (index !in 0..7) return false
        val cells = if (axis == Axis.ROW) BoardBitmask.row(index) else BoardBitmask.col(index)
        if (cells and board.mask.bits == 0uL) return false
        val resolver = spend(Ability.PURGE, cells = cells) ?: return false
        resolver.resolve(position, Lines(0), comboStreak, cells)
        finishAbility(resolver)
        return true
    }

    fun reroll(): Boolean {
        val resolver = spend(Ability.REROLL) ?: return false
        var held = 0
        for (i in slots.indices) if (slots[i] != null) held = held or (1 shl i)
        deal(held)
        finishAbility(resolver)
        return true
    }

    private fun spend(ability: Ability, slot: Int = -1, cells: ULong = 0uL): FluxResolver? {
        if (flux == null || charge < ability.cost || death != null) return null
        flux.reset(charge)
        flux.use(ability, slot, cells)
        totals.abilities++
        pending = pending + ability
        return flux
    }

    private fun finishAbility(resolver: FluxResolver) {
        collectFlux(resolver)
        checkDeath()
    }
}
