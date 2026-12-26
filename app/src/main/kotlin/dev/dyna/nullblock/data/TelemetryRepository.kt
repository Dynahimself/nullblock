package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate

private const val RUNS = " FROM runs r WHERE "
private const val MOVES = " FROM runs r JOIN moves m ON m.run_id=r.run_id WHERE "

private inline fun Cursor.each(block: Cursor.() -> Unit) = use {
    while (moveToNext()) block()
}

private fun ratio(total: Long, n: Long) = if (n == 0L) 0.0 else total.toDouble() / n

/**
 * Own one application-scoped instance. Checkpoint on start, pause and successful
 * ability use or forfeit. Repeated checkpoints after completion are safe.
 * Record each successful placement once, before another game action.
 * Both calls return immediately. Await the receipt or flush() for durability.
 * Analytics include terminal runs only, ordered by start time with run ID as tiebreak.
 */
class TelemetryRepository(private val helper: NullBlockDatabase) {
    private val writer = TelemetryWriter(helper)
    val exporter = TelemetryExporter(this)

    fun checkpoint(game: GameEngine, now: Long = System.currentTimeMillis()) =
        writer.enqueue(game, null, now)

    fun recordMove(game: GameEngine, timing: MoveTiming) =
        writer.enqueue(game, timing, timing.timestampMs)

    suspend fun flush() = writer.flush()

    /**
     * Deletes every run, move and saved session in one transaction. A game that was live
     * before this call no longer has a row: drop it and checkpoint a new run instead.
     */
    suspend fun resetAllStats() = writer.reset().await()
    suspend fun close() = writer.close()

    internal suspend fun <T> read(block: SQLiteDatabase.() -> T): T {
        flush()
        return withContext(Dispatchers.IO) { helper.readableDatabase.block() }
    }

    suspend fun resume(mode: GameMode): GameEngine? = read {
        rawQuery("SELECT snapshot_json FROM saved_sessions WHERE mode=?", arrayOf(mode.name)).use {
            if (it.moveToFirst()) GameEngine.restore(SnapshotCodec.decode(it.getString(0))) else null
        }
    }

    suspend fun bestScore(mode: GameMode): Long = read {
        rawQuery("SELECT coalesce(max(final_score),0) FROM runs WHERE is_completed=1 AND mode=?",
            arrayOf(mode.name)).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
    }

    /** Works for a run in progress, unlike the terminal-only analytics below. */
    suspend fun pace(runId: String): RunPace = read {
        rawQuery("SELECT count(*),coalesce(sum(think_time_ms),0),coalesce(sum(missed_clear),0) FROM moves WHERE run_id=?",
            arrayOf(runId)).use {
            check(it.moveToFirst())
            RunPace(it.getInt(0), it.getLong(1), it.getInt(2))
        }
    }

    internal class Selection(filter: StatsFilter, last: Long) {
        val where = "${filter.where} AND r.completion_index<=?"
        val args = filter.args + last.toString()
    }

    internal suspend fun <T> read(filter: StatsFilter, block: SQLiteDatabase.(Selection) -> T): T = read {
        val last = rawQuery("SELECT coalesce(max(completion_index),0) FROM runs", null).use {
            check(it.moveToFirst())
            it.getLong(0)
        }
        block(Selection(filter, last))
    }

    suspend fun overview(f: StatsFilter = StatsFilter()): OverviewStats = read(f) { selection ->
        val scoreSql = "SELECT final_score$RUNS${selection.where} ORDER BY final_score"
        val median = rawQuery(scoreSql, selection.args).use { it.median(it.count) }
        val thinkSql = "SELECT think_time_ms$MOVES${selection.where} ORDER BY think_time_ms"
        val times = rawQuery(thinkSql, selection.args).use { it.median(it.count) to it.p95(it.count) }
        rawQuery("""SELECT max(final_score),avg(final_score),count(*),sum(active_play_ms),
            sum(total_moves),sum(total_lines_cleared),max(max_combo_streak),sum(perfect_clears),
            sum(missed_clear_count),sum(hesitation_switches_total),
            sum(avg_think_ms*total_moves)/nullif(sum(total_moves),0)$RUNS${selection.where}""", selection.args).use {
            it.moveToFirst()
            val moves = it.getLong(4)
            val lines = it.getLong(5)
            OverviewStats(it.getLong(0), it.getDouble(1), median, it.getLong(2), it.getLong(3),
                moves, lines, it.getInt(6), it.getLong(7), ratio(lines, moves) * 10,
                ratio(it.getLong(8), moves) * 100, it.getDouble(10), times.first, times.second,
                ratio(it.getLong(9), moves))
        }
    }

    suspend fun trend(f: StatsFilter = StatsFilter()): List<ScoreTrendPoint> = read(f) { selection ->
        val points = mutableListOf<ScoreTrendPoint>()
        var sum = 0L
        rawQuery("SELECT run_id,started_at_ms,final_score$RUNS${selection.where} ORDER BY started_at_ms,run_id",
            selection.args).each {
            if (points.size >= 10) sum -= points[points.size - 10].score
            sum += getLong(2)
            points += ScoreTrendPoint(getString(0), getLong(1), getLong(2),
                sum.toDouble() / minOf(10, points.size + 1))
        }
        points
    }

    /** Sparse half-open buckets. */
    suspend fun histogram(f: StatsFilter = StatsFilter(), width: Int = 100): List<HistogramBucket> = read(f) { selection ->
        require(width > 0)
        val buckets = mutableListOf<HistogramBucket>()
        rawQuery("SELECT (final_score/$width)*$width AS bucket,count(*)$RUNS${selection.where} GROUP BY bucket ORDER BY bucket",
            selection.args).each { buckets += HistogramBucket(getLong(0), getLong(0) + width, getLong(1)) }
        buckets
    }

    suspend fun heatmap(f: StatsFilter = StatsFilter()): PlacementHeatmap = read(f) { selection ->
        val map = PlacementHeatmap()
        rawQuery("""SELECT piece_id,placed_row,placed_col,rows_cleared_mask,cols_cleared_mask
            $MOVES${selection.where}""", selection.args).each {
            val piece = PieceCatalog[getString(0)]
            val origin = getInt(1) * 8 + getInt(2)
            for (i in 0 until piece.cellCount) map.cells[origin + piece.offset(i)]++
            val rows = getInt(3)
            val cols = getInt(4)
            for (i in 0..7) {
                map.rowClears[i] += (rows shr i) and 1
                map.colClears[i] += (cols shr i) and 1
            }
        }
        map
    }

    /** Runs and moves each use their own timestamp, including sessions crossing midnight. */
    suspend fun hours(f: StatsFilter = StatsFilter()): List<HourOfDayStats> = read(f) { selection ->
        val runs = LongArray(24)
        val scores = LongArray(24)
        val moves = LongArray(24)
        val thinks = LongArray(24)
        rawQuery("SELECT started_at_ms,final_score$RUNS${selection.where}", selection.args).each {
            val hour = f.hour(getLong(0))
            runs[hour]++
            scores[hour] += getLong(1)
        }
        rawQuery("SELECT timestamp_ms,think_time_ms$MOVES${selection.where}", selection.args).each {
            val hour = f.hour(getLong(0))
            moves[hour]++
            thinks[hour] += getLong(1)
        }
        List(24) { HourOfDayStats(it, runs[it], moves[it], ratio(scores[it], runs[it]), ratio(thinks[it], moves[it])) }
    }

    suspend fun depthCurve(f: StatsFilter = StatsFilter()): List<MoveDepthCurvePoint> = read(f) { selection ->
        val points = mutableListOf<MoveDepthCurvePoint>()
        rawQuery("""SELECT (move_index-1)/10 AS bin,avg(occupancy_after),avg(isolated_holes_after),
            avg(think_time_ms)$MOVES${selection.where} GROUP BY bin ORDER BY bin""", selection.args).each {
            val offset = getInt(0) * 10
            points += MoveDepthCurvePoint(offset + 1, offset + 10, getDouble(1), getDouble(2), getDouble(3))
        }
        points
    }

    suspend fun mastery(f: StatsFilter = StatsFilter()): List<PieceMasteryStat> = read(f) { selection ->
        val draws = mutableMapOf<String, Long>()
        val killers = mutableMapOf<String, Long>()
        rawQuery("SELECT draw_counts,death_piece_id$RUNS${selection.where}", selection.args).each {
            val counts = JSONObject(getString(0))
            for (key in counts.keys()) draws[key] = (draws[key] ?: 0) + counts.getLong(key)
            val killer = getString(1)
            killers[killer] = (killers[killer] ?: 0) + 1
        }
        val placed = mutableMapOf<String, PieceMasteryStat>()
        rawQuery("""SELECT piece_id,count(*),avg(think_time_ms),avg(m.total_lines_cleared>0),
            avg(missed_clear)$MOVES${selection.where} GROUP BY piece_id""", selection.args).each {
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
        rawQuery("""SELECT run_id,mode,seed_code,daily_date,started_at_ms,ended_at_ms,active_play_ms,
            final_score,total_moves,total_lines_cleared,max_combo_streak,perfect_clears,death_piece_id
            $RUNS${selection.where} ORDER BY started_at_ms DESC,run_id DESC LIMIT $limit OFFSET $offset""",
            selection.args).each { list += summary() }
        list
    }

    suspend fun postMortem(id: String): RunPostMortem? = read {
        val args = arrayOf(id)
        val run = rawQuery("SELECT * FROM runs WHERE run_id=? AND is_completed=1", args).use {
            if (!it.moveToFirst()) return@read null
            it.summary() to SnapshotCodec.decode(it.getString(it.getColumnIndexOrThrow("death_snapshot")))
        }
        val records = mutableListOf<MoveRecord>()
        rawQuery("SELECT * FROM moves WHERE run_id=? ORDER BY move_index", args).each {
            records += moveRecord()
        }
        RunPostMortem(run.first, run.second, records)
    }

    private fun Cursor.summary(): RunSummaryItem {
        fun string(name: String): String = getString(getColumnIndexOrThrow(name))
        fun number(name: String) = getLong(getColumnIndexOrThrow(name))
        return RunSummaryItem(string("run_id"), GameMode.valueOf(string("mode")), string("seed_code"),
            getString(getColumnIndexOrThrow("daily_date"))?.let(LocalDate::parse),
            number("started_at_ms"), number("ended_at_ms"), number("active_play_ms"),
            number("final_score"), number("total_moves").toInt(), number("total_lines_cleared").toInt(),
            number("max_combo_streak").toInt(), number("perfect_clears").toInt(), string("death_piece_id"))
    }

    private fun Cursor.moveRecord(): MoveRecord {
        fun int(name: String) = getInt(getColumnIndexOrThrow(name))
        fun long(name: String) = getLong(getColumnIndexOrThrow(name))
        val metrics = BoardMetrics(int("occupancy_after"), int("isolated_holes_after"),
            int("surface_roughness_after"), int("max_empty_square_after"), int("valid_placements_after"),
            int("max_possible_lines"), int("missed_clear") != 0)
        val timing = MoveTiming(long("think_time_ms"), long("drag_duration_ms"),
            int("hesitation_switches"), long("timestamp_ms"))
        val lines = Lines(int("rows_cleared_mask") or (int("cols_cleared_mask") shl 8))
        val used = getString(getColumnIndexOrThrow("ability_used"))?.split(",")?.map(Ability::valueOf)
        return MoveRecord(int("move_index"), timing, getString(getColumnIndexOrThrow("piece_id")),
            int("piece_cells"), int("placed_row"), int("placed_col"), lines, long("points_earned"),
            long("score_after"), int("combo_streak_after"), int("perfect_clear") != 0,
            metrics, int("specials_triggered_mask"), used.orEmpty())
    }
}
