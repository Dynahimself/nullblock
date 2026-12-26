package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.telemetry.*
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SUMMARY = """run_id,mode,seed_code,daily_date,started_at_ms,ended_at_ms,active_play_ms,
    final_score,total_moves,total_lines_cleared,max_combo_streak,perfect_clears,death_piece_id,
    death_reason,zen_reliefs"""
private val sql = RunQueries(RunTables.BLOCK)

/**
 * Own one application-scoped instance. Checkpoint on start, pause and successful
 * ability use or forfeit. Repeated checkpoints after completion are safe.
 * Record each successful placement once, before another game action.
 * Both calls return immediately. Await the receipt or flush() for durability.
 * Analytics include terminal runs only, ordered by start time with run ID as tiebreak.
 */
class TelemetryRepository(private val helper: NullBlockDatabase) {
    private val queue = WriteQueue(helper)
    private val writer = TelemetryWriter(queue)
    val exporter = TelemetryExporter(this)
    val dataVersion = queue.dataVersion

    fun checkpoint(game: GameEngine, now: Long = System.currentTimeMillis()) =
        writer.enqueue(game, null, now)

    fun recordMove(game: GameEngine, timing: MoveTiming) =
        writer.enqueue(game, timing, timing.timestampMs)

    suspend fun flush() = queue.flush()

    /**
     * Deletes every block run, move and saved session in one transaction, behind every earlier
     * write. A game that was live before this call no longer has a row: drop it and checkpoint
     * a new run instead. Crystal history is kept.
     */
    suspend fun resetAllStats() = queue.submit(RunTables.BLOCK::clear).await()
    suspend fun close() = queue.close()

    internal suspend fun <T> read(block: SQLiteDatabase.() -> T): T {
        flush()
        return withContext(Dispatchers.IO) { helper.readableDatabase.block() }
    }

    suspend fun resume(mode: GameMode): GameEngine? = read {
        sql.session(this, mode.name)?.let { GameEngine.restore(SnapshotCodec.decode(it)) }
    }

    suspend fun bestScore(mode: GameMode): Long = read { sql.best(this, mode.name) }

    /** Works for a run in progress, unlike the terminal-only analytics below. */
    suspend fun pace(runId: String): RunPace = read {
        rawQuery("SELECT count(*),coalesce(sum(think_time_ms),0),coalesce(sum(missed_clear),0) FROM moves WHERE run_id=?",
            arrayOf(runId)).use {
            check(it.moveToFirst())
            RunPace(it.getInt(0), it.getLong(1), it.getInt(2))
        }
    }

    internal suspend fun <T> read(filter: StatsFilter, block: SQLiteDatabase.(Selection) -> T): T = read {
        block(Selection("${filter.where} AND r.completion_index<=?", filter.argsThrough(sql.lastFinished(this))))
    }

    suspend fun overview(f: StatsFilter = StatsFilter()): OverviewStats = read(f) { selection ->
        val spread = sql.spread(this, selection)
        rawQuery("""SELECT max(final_score),avg(final_score),count(*),sum(active_play_ms),
            sum(total_moves),sum(total_lines_cleared),max(max_combo_streak),sum(perfect_clears),
            sum(missed_clear_count),sum(hesitation_switches_total),
            sum(avg_think_ms*total_moves)/nullif(sum(total_moves),0)${sql.fromRuns}${selection.where}""", selection.args).use {
            it.moveToFirst()
            val moves = it.getLong(4)
            val lines = it.getLong(5)
            OverviewStats(it.getLong(0), it.getDouble(1), spread.medianScore, it.getLong(2), it.getLong(3),
                moves, lines, it.getInt(6), it.getLong(7), ratio(lines, moves) * 10,
                ratio(it.getLong(8), moves) * 100, it.getDouble(10), spread.medianThinkMs, spread.p95ThinkMs,
                ratio(it.getLong(9), moves))
        }
    }

    suspend fun trend(f: StatsFilter = StatsFilter()): List<ScoreTrendPoint> = read(f) { sql.trend(this, it) }

    /** Sparse half-open buckets. */
    suspend fun histogram(f: StatsFilter = StatsFilter(), width: Int = 100): List<HistogramBucket> =
        read(f) { sql.histogram(this, it, width) }

    suspend fun heatmap(f: StatsFilter = StatsFilter()): PlacementHeatmap = read(f) { selection ->
        val map = PlacementHeatmap()
        // One integer across the CursorWindow for the 6-bit anchor and two 8-bit masks.
        rawQuery("""SELECT piece_id,placed_row*8+placed_col | (rows_cleared_mask<<6) | (cols_cleared_mask<<14)
            ${sql.fromMoves}${selection.where}""", selection.args).each {
            val piece = PieceCatalog[getString(0)]
            val packed = getInt(1)
            val origin = packed and 63
            for (i in 0 until piece.cellCount) map.cells[origin + piece.offset(i)]++
            var lines = packed ushr 6
            while (lines != 0) {
                val bit = lines.countTrailingZeroBits()
                if (bit < 8) map.rowClears[bit]++ else map.colClears[bit - 8]++
                lines = lines and (lines - 1)
            }
        }
        map
    }

    suspend fun hours(f: StatsFilter = StatsFilter()): List<HourOfDayStats> = read(f) { sql.hours(this, it, f::hour) }

    suspend fun depthCurve(f: StatsFilter = StatsFilter()): List<MoveDepthCurvePoint> = read(f) { selection ->
        val points = mutableListOf<MoveDepthCurvePoint>()
        rawQuery("""SELECT (move_index-1)/10 AS bin,avg(occupancy_after),avg(isolated_holes_after),
            avg(think_time_ms)${sql.fromMoves}${selection.where} GROUP BY bin ORDER BY bin""", selection.args).each {
            val offset = getInt(0) * 10
            points += MoveDepthCurvePoint(offset + 1, offset + 10, getDouble(1), getDouble(2), getDouble(3))
        }
        points
    }

    suspend fun mastery(f: StatsFilter = StatsFilter()): List<PieceMasteryStat> = read(f) { selection ->
        val draws = mutableMapOf<String, Long>()
        val killers = mutableMapOf<String, Long>()
        // No piece ends a Zen run or an expired Blitz clock. The tray is only what was left over.
        rawQuery("""SELECT draw_counts,CASE WHEN mode='ZEN' OR death_reason='TIME_UP' THEN NULL
            ELSE death_piece_id END${sql.fromRuns}${selection.where}""", selection.args).each {
            addCounts(getString(0), draws)
            val killer = getString(1) ?: return@each
            killers[killer] = (killers[killer] ?: 0) + 1
        }
        val placed = mutableMapOf<String, PieceMasteryStat>()
        rawQuery("""SELECT piece_id,count(*),avg(think_time_ms),avg(m.total_lines_cleared>0),
            avg(missed_clear)${sql.fromMoves}${selection.where} GROUP BY piece_id""", selection.args).each {
            val id = getString(0)
            placed[id] = PieceMasteryStat(id, draws[id] ?: 0, getLong(1), getDouble(2),
                getDouble(3) * 100, getDouble(4) * 100, killers[id] ?: 0)
        }
        PieceCatalog.all.mapNotNull {
            placed[it.id] ?: if (it in PieceCatalog.dealt || it.id in killers) {
                PieceMasteryStat(it.id, draws[it.id] ?: 0, 0, 0.0, 0.0, 0.0, killers[it.id] ?: 0)
            } else null
        }
    }

    suspend fun runs(f: StatsFilter = StatsFilter(), limit: Int = 100, offset: Int = 0): List<RunSummaryItem> = read(f) { selection ->
        require(limit > 0 && offset >= 0)
        val list = mutableListOf<RunSummaryItem>()
        rawQuery("SELECT $SUMMARY${sql.fromRuns}${selection.where} ORDER BY started_at_ms DESC,run_id DESC LIMIT ? OFFSET ?",
            selection.args + arrayOf(limit.toString(), offset.toString())).each { list += summary() }
        list
    }

    suspend fun postMortem(id: String): RunPostMortem? = read {
        val args = arrayOf(id)
        val summary: RunSummaryItem
        val snapshot: GameSnapshot
        rawQuery("SELECT $SUMMARY,death_snapshot FROM runs WHERE run_id=? AND is_completed=1", args).use {
            if (!it.moveToFirst()) return@read null
            summary = it.summary()
            snapshot = SnapshotCodec.decode(it.getString(15))
        }
        val records = ArrayList<MoveRecord>(summary.moves)
        rawQuery("""SELECT move_index,think_time_ms,drag_duration_ms,hesitation_switches,timestamp_ms,
            piece_id,piece_cells,placed_row,placed_col,rows_cleared_mask,cols_cleared_mask,points_earned,
            score_after,combo_streak_after,perfect_clear,occupancy_after,isolated_holes_after,
            surface_roughness_after,max_empty_square_after,valid_placements_after,max_possible_lines,
            missed_clear,specials_triggered_mask,ability_used FROM moves WHERE run_id=? ORDER BY move_index""", args).each {
            val timing = MoveTiming(getLong(1), getLong(2), getInt(3), getLong(4))
            val lines = Lines(getInt(9) or (getInt(10) shl 8))
            val metrics = BoardMetrics(getInt(15), getInt(16), getInt(17), getInt(18), getInt(19), getInt(20), getInt(21) != 0)
            val used = getString(23)?.split(",")?.map(Ability::valueOf)
            records += MoveRecord(getInt(0), timing, getString(5), getInt(6), getInt(7), getInt(8), lines,
                getLong(11), getLong(12), getInt(13), getInt(14) != 0, metrics, getInt(22), used.orEmpty())
        }
        RunPostMortem(summary, snapshot, records)
    }

    private fun Cursor.summary() = RunSummaryItem(getString(0), GameMode.valueOf(getString(1)), getString(2),
        getString(3)?.let(LocalDate::parse), getLong(4), getLong(5), getLong(6), getLong(7),
        getInt(8), getInt(9), getInt(10), getInt(11), getString(12), getString(13)?.let(DeathReason::valueOf), getInt(14))
}
