package dev.dyna.nullblock.telemetry

import androidx.compose.runtime.Immutable
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import java.time.*

data class MoveTiming(
    val thinkMs: Long, val dragMs: Long, val hesitationSwitches: Int,
    val timestampMs: Long = System.currentTimeMillis()
) {
    init { require(thinkMs >= 0 && dragMs >= 0 && hesitationSwitches >= 0) }
}

data class MoveRecord(
    val index: Int, val timing: MoveTiming, val pieceId: String, val pieceCells: Int,
    val row: Int, val col: Int, val lines: Lines, val points: Long, val scoreAfter: Long,
    val comboAfter: Int, val perfect: Boolean, val metrics: BoardMetrics,
    val specialsMask: Int, val abilities: List<Ability>
) {
    internal companion object {
        fun capture(game: GameEngine, timing: MoveTiming): MoveRecord = with(game.lastMove) {
            MoveRecord(game.moves, timing, piece.def.id, piece.def.cellCount, row, col, lines,
                points, game.score, game.comboStreak, perfect, metrics.copy(), specialsMask, abilities)
        }
    }
}

enum class ModeFilter { ALL, PURE, PURE_DAILY, FLUX, ZEN, BLITZ }
enum class TimeWindow { TODAY, DAYS_7, DAYS_30, ALL_TIME }

/** Runs belong to the local calendar day they started. Windows include today. */
@Immutable
data class StatsFilter(
    val mode: ModeFilter = ModeFilter.ALL, val window: TimeWindow = TimeWindow.ALL_TIME,
    val zone: ZoneId = ZoneId.systemDefault(), val today: LocalDate = LocalDate.now(zone)
) {
    private val scope = RunScope(if (mode == ModeFilter.ALL) null else mode.name, window, zone, today)
    internal val where get() = scope.where
    internal fun argsThrough(last: Long) = scope.argsThrough(last)
    internal fun hour(ms: Long) = scope.hour(ms)
}

/** SQL form of a filter. The games share it, so a day or a window means the same thing in each. */
internal class RunScope(mode: String?, window: TimeWindow, private val zone: ZoneId, today: LocalDate, category: String? = null) {
    val where: String
    private val args: Array<String>
    init {
        val clauses = mutableListOf("r.is_completed=1")
        val params = mutableListOf<String>()
        if (mode != null) {
            clauses += "r.mode=?"
            params += mode
        }
        if (category != null) {
            clauses += "r.category=?"
            params += category
        }
        val days = when (window) {
            TimeWindow.TODAY -> 1L
            TimeWindow.DAYS_7 -> 7L
            TimeWindow.DAYS_30 -> 30L
            TimeWindow.ALL_TIME -> 0L
        }
        if (days > 0) {
            clauses += "r.started_at_ms>=? AND r.started_at_ms<?"
            for (day in listOf(today.minusDays(days - 1), today.plusDays(1))) {
                params += day.atStartOfDay(zone).toInstant().toEpochMilli().toString()
            }
        }
        where = clauses.joinToString(" AND ")
        args = params.toTypedArray()
    }

    fun argsThrough(last: Long) = args + last.toString()

    fun hour(ms: Long): Int {
        // Apply the actual offset at each instant, including DST folds and
        // fractional-hour zones, without building a ZonedDateTime per move.
        val instant = Instant.ofEpochMilli(ms)
        val localSeconds = instant.epochSecond + zone.rules.getOffset(instant).totalSeconds
        return (Math.floorMod(localSeconds, 86400L) / 3600L).toInt()
    }
}

/** All rates are percentages in 0..100. Occupancy is a cell count, 0..64. */
data class OverviewStats(
    val highScore: Long, val avgScore: Double, val medianScore: Double, val totalRuns: Long,
    val activePlayMs: Long, val moves: Long, val lines: Long, val bestStreak: Int, val perfectClears: Long,
    val linesPerTenMoves: Double, val missedClearRate: Double, val avgThinkMs: Double,
    val medianThinkMs: Double, val p95ThinkMs: Long, val avgHesitationSwitches: Double
)
data class ScoreTrendPoint(val runId: String, val startedAtMs: Long, val score: Long, val rollingAvg: Double)
data class HistogramBucket(val lower: Long, val upperExclusive: Long, val count: Long)
class PlacementHeatmap {
    val cells = IntArray(64)
    val rowClears = IntArray(8)
    val colClears = IntArray(8)
}
data class HourOfDayStats(val hour: Int, val runs: Long, val moves: Long, val avgScore: Double, val avgThinkMs: Double)
data class MoveDepthCurvePoint(val first: Int, val last: Int, val avgOccupancy: Double,
    val avgHoles: Double, val avgThinkMs: Double)
data class PieceMasteryStat(val pieceId: String, val draws: Long, val placements: Long,
    val avgThinkMs: Double, val clearRate: Double, val missedClearRate: Double, val killerCount: Long)
@Immutable
data class RunSummaryItem(val runId: String, val mode: GameMode, val seedCode: String, val dailyDate: LocalDate?,
    val startedAtMs: Long, val endedAtMs: Long, val activePlayMs: Long, val score: Long, val moves: Int,
    val lines: Int, val bestStreak: Int, val perfectClears: Int, val deathPieceId: String,
    /** Null for runs finished before v2.0.0, which did not record a reason. */
    val deathReason: DeathReason? = null, val zenReliefs: Int = 0)
data class RunPace(val moves: Int, val thinkMs: Long, val missedClears: Int) {
    val avgThinkMs get() = if (moves == 0) 0.0 else thinkMs.toDouble() / moves
}
data class RunPostMortem(val summary: RunSummaryItem, val finalState: GameSnapshot, val moves: List<MoveRecord>)
