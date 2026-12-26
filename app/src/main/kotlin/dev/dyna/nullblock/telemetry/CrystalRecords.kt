package dev.dyna.nullblock.telemetry

import androidx.compose.runtime.Immutable
import dev.dyna.nullblock.crystal.*
import java.time.LocalDate
import java.time.ZoneId

data class CrystalMoveRecord(
    val index: Int, val timing: MoveTiming, val from: Int, val to: Int, val leadColor: CrystalColor,
    val points: Long, val scoreAfter: Long, val clearedMask: ULong, val metrics: CrystalMetrics,
    val chargeAfter: Int, val timeBonusMs: Long, val shuffled: Boolean, val abilities: List<CrystalAbility>
) {
    internal companion object {
        fun capture(game: CrystalEngine, timing: MoveTiming) = with(game.lastMove) {
            CrystalMoveRecord(game.moves, timing, from, to, leadColor, points, game.score, clearedMask,
                metrics.copy(), game.charge, timeBonusMs, shuffled, abilities)
        }
    }
}

/** Running totals of a run in progress. */
data class CrystalPace(val moves: Int, val thinkMs: Long, val missedCrafts: Int) {
    val avgThinkMs get() = if (moves == 0) 0.0 else thinkMs.toDouble() / moves
}

enum class CrystalModeFilter { ALL, CLASSIC, DAILY, ZEN, BLITZ, ARCANE }

/** Runs belong to the local calendar day they started. Windows include today. */
@Immutable
data class CrystalStatsFilter(
    val mode: CrystalModeFilter = CrystalModeFilter.ALL, val window: TimeWindow = TimeWindow.ALL_TIME,
    val zone: ZoneId = ZoneId.systemDefault(), val today: LocalDate = LocalDate.now(zone)
) {
    private val scope = RunScope(if (mode == CrystalModeFilter.ALL) null else mode.name, window, zone, today)
    internal val where get() = scope.where
    internal fun argsThrough(last: Long) = scope.argsThrough(last)
    internal fun hour(ms: Long) = scope.hour(ms)
}

/** All rates are percentages in 0..100. A depth of 1 means no cascade. */
data class CrystalOverview(
    val highScore: Long, val avgScore: Double, val medianScore: Double, val totalRuns: Long,
    val activePlayMs: Long, val moves: Long, val crystals: Long, val maxDepth: Int, val avgDepth: Double,
    val beams: Long, val novas: Long, val prisms: Long, val triggered: Long, val megaCombos: Long,
    val shuffles: Long, val missedCraftRate: Double, val avgValidSwaps: Double, val avgThinkMs: Double,
    val medianThinkMs: Double, val p95ThinkMs: Long, val avgHesitationSwitches: Double
)

class CrystalHeatmap {
    /** Swaps that touched the cell, counting both ends. */
    val swaps = IntArray(64)
    /** Swaps whose chain destroyed at least one crystal on the cell. */
    val clears = IntArray(64)
}

/** [swaps] are the moves this hue led: the largest opening match, or the hue a prism worked with. */
data class CrystalColorStat(val color: CrystalColor, val cleared: Long, val swaps: Long, val avgThinkMs: Double,
    val avgPoints: Double, val avgDepth: Double, val craftRate: Double, val missedCraftRate: Double)
data class MegaComboStat(val kind: MegaComboKind, val count: Long, val avgPoints: Double, val avgCleared: Double)
data class CrystalMastery(val colors: List<CrystalColorStat>, val combos: List<MegaComboStat>)

@Immutable
data class CrystalRunSummary(val runId: String, val mode: CrystalMode, val seedCode: String, val dailyDate: LocalDate?,
    val startedAtMs: Long, val endedAtMs: Long, val activePlayMs: Long, val score: Long, val moves: Int,
    val crystals: Int, val maxDepth: Int, val specialsCrafted: Int, val megaCombos: Int, val endReason: CrystalEndReason)
data class CrystalPostMortem(val summary: CrystalRunSummary, val finalState: CrystalSnapshot,
    val moves: List<CrystalMoveRecord>)
