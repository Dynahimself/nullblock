package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.words.*
import java.io.OutputStream
import java.io.Writer
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SUMMARY = """run_id,mode,category,seed_code,daily_date,started_at_ms,ended_at_ms,active_play_ms,
    final_score,total_moves,total_waves,false_swipes,hints_used,max_streak,wpm,accuracy_pct,end_reason"""
/** Unaided letters and time. Dividing the sums keeps one lucky glance from swamping the average. */
private const val SKILL = "sum(hint_assisted=0),sum((hint_assisted=0)*think_time_ms),sum((hint_assisted=0)*word_length)"
private val sql = RunQueries(RunTables.WORDS)

/**
 * The word search side of [TelemetryRepository], with the same contract. Checkpoint on start,
 * pause, ability use and any ending without a find: forfeit or an expired clock. Record each
 * [WordSwipe.FOUND] once, before another game action. False swipes ride along with the next write.
 * Give every repository the same [NullBlockDatabase].
 */
class WordTelemetryRepository(private val helper: NullBlockDatabase) {
    private val queue = WriteQueue(helper)
    private val writer = WordTelemetryWriter(queue)
    val exporter = WordTelemetryExporter(this)
    val dataVersion = queue.dataVersion

    fun checkpoint(game: WordEngine, now: Long = System.currentTimeMillis()) =
        writer.enqueue(game, null, now)

    /**
     * Only the length of the swipe comes from outside. The engine measured the find time and the
     * false swipes itself, so history always shows the numbers that were scored.
     */
    fun recordFind(game: WordEngine, dragMs: Long, now: Long = System.currentTimeMillis()) =
        writer.enqueue(game, WordFindRecord.capture(game, dragMs, now), now)

    suspend fun flush() = queue.flush()

    /** Deletes every word run, find and saved session in one transaction. The other games keep theirs. */
    suspend fun resetAllStats() = queue.submit(RunTables.WORDS::clear).await()
    suspend fun close() = queue.close()

    internal suspend fun <T> read(block: SQLiteDatabase.() -> T): T {
        flush()
        return withContext(Dispatchers.IO) { helper.readableDatabase.block() }
    }

    internal suspend fun <T> read(filter: WordStatsFilter, block: SQLiteDatabase.(Selection) -> T): T = read {
        block(Selection("${filter.where} AND r.completion_index<=?", filter.argsThrough(sql.lastFinished(this))))
    }

    suspend fun resume(mode: WordMode): WordEngine? = read {
        sql.session(this, mode.name)?.let { WordEngine.restore(WordSnapshotCodec.decode(it)) }
    }

    suspend fun bestScore(mode: WordMode): Long = read { sql.best(this, mode.name) }

    /** Works for a run in progress, unlike the terminal-only analytics below. */
    suspend fun pace(runId: String): WordPace = read {
        rawQuery("""SELECT count(*),coalesce(sum(think_time_ms),0),
            coalesce((SELECT false_swipes FROM word_runs WHERE run_id=?1),0) FROM word_finds WHERE run_id=?1""", arrayOf(runId)).use {
            check(it.moveToFirst())
            WordPace(it.getInt(0), it.getLong(1), it.getInt(2))
        }
    }

    suspend fun overview(f: WordStatsFilter = WordStatsFilter()): WordOverview = read(f) { selection ->
        val spread = sql.spread(this, selection)
        rawQuery("""SELECT max(final_score),avg(final_score),count(*),sum(active_play_ms),sum(total_moves),sum(total_waves),
            sum(false_swipes),sum(hints_used),sum(bonus_cells_hit),max(max_streak),
            sum(avg_find_ms*total_moves)/nullif(sum(total_moves),0)${sql.fromRuns}${selection.where}""", selection.args).use {
            it.moveToFirst()
            val played = it.getLong(3)
            val words = it.getLong(4)
            val misses = it.getLong(6)
            WordOverview(it.getLong(0), it.getDouble(1), spread.medianScore, it.getLong(2), played, words, it.getLong(5),
                ratio(words * 60_000, played), ratio(words * 100, words + misses), misses, it.getLong(7), it.getLong(8),
                it.getDouble(10), spread.medianThinkMs, spread.p95ThinkMs, it.getInt(9))
        }
    }

    suspend fun trend(f: WordStatsFilter = WordStatsFilter()): List<ScoreTrendPoint> = read(f) { sql.trend(this, it) }

    /** Sparse half-open buckets. */
    suspend fun histogram(f: WordStatsFilter = WordStatsFilter(), width: Int = 1000): List<HistogramBucket> =
        read(f) { sql.histogram(this, it, width) }

    suspend fun hours(f: WordStatsFilter = WordStatsFilter()): List<HourOfDayStats> =
        read(f) { sql.hours(this, it, f::hour) }

    /** The blind-spot table: all eight directions in declaration order, zeroes included. */
    suspend fun directions(f: WordStatsFilter = WordStatsFilter()): List<WordDirectionStat> = read(f) { selection ->
        val stats = WordDirection.entries.associateWithTo(mutableMapOf()) { WordDirectionStat(it, 0, 0.0, 0.0, 0.0, 0.0, 0, 0) }
        // One sorted cursor holds every unaided time, direction after direction.
        rawQuery("""SELECT think_time_ms${sql.fromMoves}${selection.where} AND hint_assisted=0
            ORDER BY direction,think_time_ms""", selection.args).use { times ->
            var from = 0
            rawQuery("""SELECT direction,count(*),sum(reversed_swipe),$SKILL${sql.fromMoves}${selection.where}
                GROUP BY direction ORDER BY direction""", selection.args).each {
                val direction = WordDirection.valueOf(getString(0))
                val found = getLong(1)
                val unaided = getInt(3)
                stats[direction] = WordDirectionStat(direction, found, 0.0, ratio(getLong(4), unaided.toLong()),
                    times.median(unaided, from), ratio(getLong(5) * 1000, getLong(4)), getLong(2), found - unaided)
                from += unaided
            }
            check(from == times.count)
        }
        val all = stats.values.sumOf { it.found }
        stats.values.map { it.copy(sharePct = ratio(it.found * 100, all)) }
    }

    /** Every length and every category that owns words, zeroes included. */
    suspend fun lengthsAndCategories(f: WordStatsFilter = WordStatsFilter()): WordMastery = read(f) { selection ->
        val lengths = (WordDictionary.MIN_LENGTH..WordDictionary.MAX_LENGTH)
            .associateWithTo(mutableMapOf()) { WordLengthStat(it, 0, 0.0, 0.0) }
        val categories = WordCategory.themes.associateWithTo(mutableMapOf()) { WordCategoryStat(it, 0, 0.0, 0.0, 0.0, 0.0) }
        // Both tables add up the same few groups, so one pass over the finds feeds them.
        class Sum(var found: Long = 0, var unaided: Long = 0, var ms: Long = 0, var letters: Long = 0, var misses: Long = 0)
        val byLength = mutableMapOf<Int, Sum>()
        val byCategory = mutableMapOf<String, Sum>()
        rawQuery("""SELECT word_length,m.category,count(*),$SKILL,sum(hesitation_switches)${sql.fromMoves}${selection.where}
            GROUP BY word_length,m.category""", selection.args).each {
            for (sum in listOf(byLength.getOrPut(getInt(0), ::Sum), byCategory.getOrPut(getString(1), ::Sum))) {
                sum.found += getLong(2)
                sum.unaided += getLong(3)
                sum.ms += getLong(4)
                sum.letters += getLong(5)
                sum.misses += getLong(6)
            }
        }
        for ((length, s) in byLength) {
            lengths[length] = WordLengthStat(length, s.found, ratio(s.ms, s.unaided), ratio(s.letters * 1000, s.ms))
        }
        for ((name, s) in byCategory) WordCategory.valueOf(name).let {
            categories[it] = WordCategoryStat(it, s.found, ratio(s.ms, s.unaided), ratio(s.letters * 1000, s.ms),
                ratio(s.found * 100, s.found + s.misses), ratio((s.found - s.unaided) * 100, s.found))
        }
        WordMastery(lengths.values.toList(), categories.values.toList())
    }

    suspend fun runs(f: WordStatsFilter = WordStatsFilter(), limit: Int = 100, offset: Int = 0): List<WordRunSummary> =
        read(f) { selection ->
            require(limit > 0 && offset >= 0)
            val list = mutableListOf<WordRunSummary>()
            rawQuery("SELECT $SUMMARY${sql.fromRuns}${selection.where} ORDER BY started_at_ms DESC,run_id DESC LIMIT ? OFFSET ?",
                selection.args + arrayOf(limit.toString(), offset.toString())).each { list += summary() }
            list
        }

    suspend fun postMortem(id: String): WordPostMortem? = read {
        val args = arrayOf(id)
        val summary: WordRunSummary
        val snapshot: WordSnapshot
        rawQuery("SELECT $SUMMARY,end_snapshot FROM word_runs WHERE run_id=? AND is_completed=1", args).use {
            if (!it.moveToFirst()) return@read null
            summary = it.summary()
            snapshot = WordSnapshotCodec.decode(it.getString(17))
        }
        val records = ArrayList<WordFindRecord>(summary.words)
        rawQuery("""SELECT move_index,think_time_ms,drag_duration_ms,hesitation_switches,timestamp_ms,word,category,direction,
            start_cell,end_cell,reversed_swipe,bonus_hit,hint_assisted,wave_index,points_earned,score_after,streak_after,
            charge_after,time_bonus_ms,ability_used FROM word_finds WHERE run_id=? ORDER BY move_index""", args).each {
            val timing = MoveTiming(getLong(1), getLong(2), getInt(3), getLong(4))
            records += WordFindRecord(getInt(0), timing, getString(5), WordCategory.valueOf(getString(6)),
                WordDirection.valueOf(getString(7)), getInt(8), getInt(9), getInt(10) != 0, getInt(11) != 0, getInt(12) != 0,
                getInt(13), getLong(14), getLong(15), getInt(16), getInt(17), getLong(18),
                getString(19)?.split(",")?.map(WordAbility::valueOf).orEmpty())
        }
        WordPostMortem(summary, snapshot, records)
    }

    private fun Cursor.summary() = WordRunSummary(getString(0), WordMode.valueOf(getString(1)),
        WordCategory.valueOf(getString(2)), getString(3), getString(4)?.let(LocalDate::parse), getLong(5), getLong(6),
        getLong(7), getLong(8), getInt(9), getInt(10), getInt(11), getInt(12), getInt(13), getDouble(14), getDouble(15),
        WordEndReason.valueOf(getString(16)))
}

/** Completed runs only. Same formats and guarantees as [TelemetryExporter]. Finds are listed under "moves". */
class WordTelemetryExporter internal constructor(private val repository: WordTelemetryRepository) {
    suspend fun json(out: OutputStream, f: WordStatsFilter = WordStatsFilter()) = json(out.bufferedWriter(), f)
    suspend fun csv(out: OutputStream, f: WordStatsFilter = WordStatsFilter()) = csv(out.bufferedWriter(), f)

    suspend fun json(out: Writer, f: WordStatsFilter = WordStatsFilter()) = repository.read(f) { selection ->
        RunExport.stream(this, RunTables.WORDS, selection) { runs, moves -> RunExport.json(out, runs, moves) }
    }

    suspend fun csv(out: Writer, f: WordStatsFilter = WordStatsFilter()) = repository.read(f) { selection ->
        RunExport.stream(this, RunTables.WORDS, selection) { runs, moves -> RunExport.csv(out, runs, moves) }
    }
}
