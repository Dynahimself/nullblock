package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.telemetry.*
import java.io.OutputStream
import java.io.Writer
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SUMMARY = """run_id,mode,seed_code,daily_date,started_at_ms,ended_at_ms,active_play_ms,
    final_score,total_moves,crystals_cleared,max_cascade_depth,beams_crafted+novas_crafted+prisms_crafted,
    mega_combos,end_reason"""
private val sql = RunQueries(RunTables.CRYSTAL)

/**
 * The crystal side of [TelemetryRepository], with the same contract. Checkpoint on start, pause,
 * ability use and any ending without a swap: forfeit or an expired clock. Record each successful
 * swap once, before another game action. Give both repositories the same [NullBlockDatabase].
 */
class CrystalTelemetryRepository(private val helper: NullBlockDatabase) {
    private val queue = WriteQueue(helper)
    private val writer = CrystalTelemetryWriter(queue)
    val exporter = CrystalTelemetryExporter(this)
    val dataVersion = queue.dataVersion

    fun checkpoint(game: CrystalEngine, now: Long = System.currentTimeMillis()) =
        writer.enqueue(game, null, now)

    fun recordMove(game: CrystalEngine, timing: MoveTiming) =
        writer.enqueue(game, timing, timing.timestampMs)

    suspend fun flush() = queue.flush()

    /** Deletes every crystal run, move and saved session in one transaction. Block history is kept. */
    suspend fun resetAllStats() = queue.submit(RunTables.CRYSTAL::clear).await()
    suspend fun close() = queue.close()

    internal suspend fun <T> read(block: SQLiteDatabase.() -> T): T {
        flush()
        return withContext(Dispatchers.IO) { helper.readableDatabase.block() }
    }

    internal suspend fun <T> read(filter: CrystalStatsFilter, block: SQLiteDatabase.(Selection) -> T): T = read {
        block(Selection("${filter.where} AND r.completion_index<=?", filter.argsThrough(sql.lastFinished(this))))
    }

    suspend fun resume(mode: CrystalMode): CrystalEngine? = read {
        sql.session(this, mode.name)?.let { CrystalEngine.restore(CrystalSnapshotCodec.decode(it)) }
    }

    suspend fun bestScore(mode: CrystalMode): Long = read { sql.best(this, mode.name) }

    /** Works for a run in progress, unlike the terminal-only analytics below. */
    suspend fun pace(runId: String): CrystalPace = read {
        rawQuery("""SELECT count(*),coalesce(sum(think_time_ms),0),coalesce(sum(missed_special_craft),0)
            FROM crystal_moves WHERE run_id=?""", arrayOf(runId)).use {
            check(it.moveToFirst())
            CrystalPace(it.getInt(0), it.getLong(1), it.getInt(2))
        }
    }

    suspend fun overview(f: CrystalStatsFilter = CrystalStatsFilter()): CrystalOverview = read(f) { selection ->
        val spread = sql.spread(this, selection)
        rawQuery("""SELECT max(final_score),avg(final_score),count(*),sum(active_play_ms),sum(total_moves),
            sum(crystals_cleared),max(max_cascade_depth),sum(total_cascades),sum(beams_crafted),sum(novas_crafted),
            sum(prisms_crafted),sum(specials_triggered),sum(mega_combos),sum(board_shuffles),
            sum(missed_craft_count),sum(hesitation_switches_total),
            sum(avg_valid_swaps*total_moves)/nullif(sum(total_moves),0),
            sum(avg_think_ms*total_moves)/nullif(sum(total_moves),0)${sql.fromRuns}${selection.where}""",
            selection.args).use {
            it.moveToFirst()
            val moves = it.getLong(4)
            CrystalOverview(it.getLong(0), it.getDouble(1), spread.medianScore, it.getLong(2), it.getLong(3), moves,
                it.getLong(5), it.getInt(6), if (moves == 0L) 0.0 else 1 + ratio(it.getLong(7), moves),
                it.getLong(8), it.getLong(9), it.getLong(10), it.getLong(11), it.getLong(12), it.getLong(13),
                ratio(it.getLong(14), moves) * 100, it.getDouble(16), it.getDouble(17), spread.medianThinkMs,
                spread.p95ThinkMs, ratio(it.getLong(15), moves))
        }
    }

    suspend fun trend(f: CrystalStatsFilter = CrystalStatsFilter()): List<ScoreTrendPoint> = read(f) { sql.trend(this, it) }

    /** Sparse half-open buckets. */
    suspend fun histogram(f: CrystalStatsFilter = CrystalStatsFilter(), width: Int = 1000): List<HistogramBucket> =
        read(f) { sql.histogram(this, it, width) }

    suspend fun hours(f: CrystalStatsFilter = CrystalStatsFilter()): List<HourOfDayStats> =
        read(f) { sql.hours(this, it, f::hour) }

    suspend fun heatmap(f: CrystalStatsFilter = CrystalStatsFilter()): CrystalHeatmap = read(f) { selection ->
        val map = CrystalHeatmap()
        rawQuery("SELECT from_cell | (to_cell<<6),cleared_mask${sql.fromMoves}${selection.where}", selection.args).each {
            val packed = getInt(0)
            map.swaps[packed and 63]++
            map.swaps[packed shr 6]++
            var cells = getLong(1).toULong()
            while (cells != 0uL) {
                map.clears[cells.countTrailingZeroBits()]++
                cells = cells and (cells - 1uL)
            }
        }
        map
    }

    /** One entry per hue and per combo, in declaration order, zeroes included. */
    suspend fun mastery(f: CrystalStatsFilter = CrystalStatsFilter()): CrystalMastery = read(f) { selection ->
        val cleared = mutableMapOf<String, Long>()
        rawQuery("SELECT color_counts${sql.fromRuns}${selection.where}", selection.args).each {
            addCounts(getString(0), cleared)
        }
        val colors = CrystalColor.entries.associateWithTo(mutableMapOf()) {
            CrystalColorStat(it, cleared[it.name] ?: 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0)
        }
        rawQuery("""SELECT lead_color,count(*),avg(think_time_ms),avg(points_earned),avg(cascade_depth),
            avg(specials_created_count>0),avg(missed_special_craft)${sql.fromMoves}${selection.where}
            GROUP BY lead_color""", selection.args).each {
            val color = CrystalColor.valueOf(getString(0))
            colors[color] = CrystalColorStat(color, cleared[color.name] ?: 0, getLong(1), getDouble(2), getDouble(3),
                getDouble(4), getDouble(5) * 100, getDouble(6) * 100)
        }
        val combos = MegaComboKind.entries.drop(1).associateWithTo(mutableMapOf()) { MegaComboStat(it, 0, 0.0, 0.0) }
        rawQuery("""SELECT mega_combo,count(*),avg(points_earned),avg(m.crystals_cleared)${sql.fromMoves}
            ${selection.where} AND mega_combo IS NOT NULL GROUP BY mega_combo""", selection.args).each {
            val kind = MegaComboKind.valueOf(getString(0))
            combos[kind] = MegaComboStat(kind, getLong(1), getDouble(2), getDouble(3))
        }
        CrystalMastery(colors.values.toList(), combos.values.toList())
    }

    suspend fun runs(f: CrystalStatsFilter = CrystalStatsFilter(), limit: Int = 100, offset: Int = 0): List<CrystalRunSummary> =
        read(f) { selection ->
            require(limit > 0 && offset >= 0)
            val list = mutableListOf<CrystalRunSummary>()
            rawQuery("SELECT $SUMMARY${sql.fromRuns}${selection.where} ORDER BY started_at_ms DESC,run_id DESC LIMIT ? OFFSET ?",
                selection.args + arrayOf(limit.toString(), offset.toString())).each { list += summary() }
            list
        }

    suspend fun postMortem(id: String): CrystalPostMortem? = read {
        val args = arrayOf(id)
        val summary: CrystalRunSummary
        val snapshot: CrystalSnapshot
        rawQuery("SELECT $SUMMARY,end_snapshot FROM crystal_runs WHERE run_id=? AND is_completed=1", args).use {
            if (!it.moveToFirst()) return@read null
            summary = it.summary()
            snapshot = CrystalSnapshotCodec.decode(it.getString(14))
        }
        val records = ArrayList<CrystalMoveRecord>(summary.moves)
        rawQuery("""SELECT move_index,think_time_ms,drag_duration_ms,hesitation_switches,timestamp_ms,from_cell,to_cell,
            lead_color,points_earned,score_after,cleared_mask,cascade_depth,crystals_cleared,specials_created_mask,
            specials_created_count,specials_triggered_mask,specials_triggered_count,mega_combo,valid_swaps_after,
            best_craft_before,missed_special_craft,charge_after,time_bonus_ms,board_shuffled,ability_used
            FROM crystal_moves WHERE run_id=? ORDER BY move_index""", args).each {
            val timing = MoveTiming(getLong(1), getLong(2), getInt(3), getLong(4))
            val metrics = CrystalMetrics(getInt(11), getInt(12), getInt(13), getInt(14), getInt(15), getInt(16),
                getString(17)?.let(MegaComboKind::valueOf) ?: MegaComboKind.NONE, getInt(18), getInt(19), getInt(20) != 0)
            records += CrystalMoveRecord(getInt(0), timing, getInt(5), getInt(6), CrystalColor.valueOf(getString(7)),
                getLong(8), getLong(9), getLong(10).toULong(), metrics, getInt(21), getLong(22), getInt(23) != 0,
                getString(24)?.split(",")?.map(CrystalAbility::valueOf).orEmpty())
        }
        CrystalPostMortem(summary, snapshot, records)
    }

    private fun Cursor.summary() = CrystalRunSummary(getString(0), CrystalMode.valueOf(getString(1)), getString(2),
        getString(3)?.let(LocalDate::parse), getLong(4), getLong(5), getLong(6), getLong(7), getInt(8), getInt(9),
        getInt(10), getInt(11), getInt(12), CrystalEndReason.valueOf(getString(13)))
}

/** Completed runs only. Same formats and guarantees as [TelemetryExporter]. */
class CrystalTelemetryExporter internal constructor(private val repository: CrystalTelemetryRepository) {
    suspend fun json(out: OutputStream, f: CrystalStatsFilter = CrystalStatsFilter()) = json(out.bufferedWriter(), f)
    suspend fun csv(out: OutputStream, f: CrystalStatsFilter = CrystalStatsFilter()) = csv(out.bufferedWriter(), f)

    suspend fun json(out: Writer, f: CrystalStatsFilter = CrystalStatsFilter()) = repository.read(f) { selection ->
        RunExport.stream(this, RunTables.CRYSTAL, selection) { runs, moves -> RunExport.json(out, runs, moves) }
    }

    suspend fun csv(out: Writer, f: CrystalStatsFilter = CrystalStatsFilter()) = repository.read(f) { selection ->
        RunExport.stream(this, RunTables.CRYSTAL, selection) { runs, moves -> RunExport.csv(out, runs, moves) }
    }
}
