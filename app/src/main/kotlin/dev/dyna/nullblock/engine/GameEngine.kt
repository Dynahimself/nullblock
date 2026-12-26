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
    val startedAtMs: Long = System.currentTimeMillis()
) {
    init {
        require(runId.isNotBlank())
        require((mode == GameMode.PURE_DAILY) == (dailyDate != null))
        if (dailyDate != null) {
            require(seed == DailySeed.forDate(dailyDate.year, dailyDate.monthValue, dailyDate.dayOfMonth))
        }
    }

    val seedCode = SeedCode.encode(seed)

    companion object {
        fun daily(date: LocalDate) = RunInfo(GameMode.PURE_DAILY,
            DailySeed.forDate(date.year, date.monthValue, date.dayOfMonth), date)
    }
}

data class RunTotals(
    var moves: Int = 0, var blocks: Int = 0, var lines: Int = 0, var maxStreak: Int = 0,
    var maxMulti: Int = 0, var perfectClears: Int = 0, var abilities: Int = 0,
    var specials: Int = 0, var score: Long = 0, var activePlayMs: Long = 0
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
    val completed: Boolean = false
)

data class Death(val board: BoardBitmask, val blocked: List<TrayPiece>) {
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
    val metrics = BoardMetrics()
}

/** Single game-loop owner. Invalid actions leave every observable field unchanged.
 * A detached snapshot is the only state handed to an asynchronous consumer.
 */
class GameEngine private constructor(val info: RunInfo, state: GameSnapshot?) {
    constructor(info: RunInfo) : this(info, null)

    private val generator = FairTrayGenerator(info.seed, info.mode)
    private val slots = arrayOfNulls<TrayPiece>(3)
    private val draws = IntArray(PieceCatalog.dealt.size)
    private val flux = if (info.mode == GameMode.FLUX) FluxResolver() else null
    private var pending = state?.pendingAbilities?.toList() ?: emptyList()
    private val totals = state?.totals?.copy() ?: RunTotals()
    private val position = state?.board?.copy() ?: BoardState()
    val board: BoardView get() = position
    val lastMove = LastMove()
    val score get() = totals.score
    val moves get() = totals.moves
    val activePlayMs get() = totals.activePlayMs
    var comboStreak = state?.comboStreak ?: 0
        private set
    var streakMovesRemaining = state?.streakMovesRemaining ?: 0
        private set
    var charge = state?.charge ?: 0
        private set
    var death: Death? = null
        private set
    val isSurgeRescueRequired: Boolean
        get() = death == null && flux != null && !board.canAnyPieceFit(slots)
    val events: List<FxEvent> get() = flux?.events ?: emptyList()

    init {
        if (state == null) {
            refill()
        } else {
            require(state.tray.size == 3 && state.tray.any { it != null })
            require(charge in 0..100 && comboStreak >= 0 && streakMovesRemaining in 0..FairnessSpec.streakWindow)
            require((streakMovesRemaining == 0) == (comboStreak == 0))
            require(state.drawCounts.size == draws.size && state.drawCounts.all { it >= 0 })
            require(state.drawCounts.sumOf { it.toLong() } == state.generator.draws)
            require(totals.activePlayMs >= 0 && totals.moves >= 0 && totals.score >= 0)
            require(totals.blocks >= totals.moves && totals.lines >= 0 && totals.perfectClears >= 0)
            require(totals.abilities >= 0 && totals.specials >= 0)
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
            // A forfeited position may still have legal actions.
            if (state.completed) endRun() else checkDeath()
        }
    }

    companion object {
        fun restore(state: GameSnapshot) = GameEngine(state.info, state)
    }

    fun piece(slot: Int) = slots[slot]
    fun snapshot() = GameSnapshot(info, board.copy(), slots.toList(), generator.save(), draws.toList(),
        totals.copy(), comboStreak, streakMovesRemaining, charge, pending.toList(), death != null)

    /** Supply foreground elapsed time from a monotonic clock. Wall-clock gaps never count. */
    fun advanceActiveTime(deltaMs: Long) {
        require(deltaMs >= 0)
        if (death == null) totals.activePlayMs = Math.addExact(activePlayMs, deltaMs)
    }

    private fun refill() {
        for (i in slots.indices) draw(i)
    }

    private fun draw(i: Int) {
        val p = generator.next()
        slots[i] = p
        draws[PieceCatalog.dealt.indexOf(p.def)]++
    }

    private fun checkDeath() {
        if (board.canAnyPieceFit(slots)) return
        if (flux != null && canRescue()) return
        endRun()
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

    private fun endRun() = Death(board.mask, slots.filterNotNull()).also { death = it }

    /** Ends any active run. Once ended, the original death is returned unchanged. */
    fun forfeit(): Death = death ?: endRun()

    fun place(slot: Int, row: Int, col: Int): Boolean {
        if (death != null || slot !in slots.indices) return false
        val piece = slots[slot] ?: return false
        val before = board.mask
        if (!position.place(piece.def, row, col, piece.special, piece.specialCell)) return false
        slots[slot] = null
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
            totals.score += FairnessSpec.clearScore(lines.count, comboStreak)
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
        if (slots[0] == null && slots[1] == null && slots[2] == null) refill()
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
        for (i in slots.indices) if (slots[i] != null) draw(i)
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
