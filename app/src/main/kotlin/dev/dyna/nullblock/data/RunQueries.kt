package dev.dyna.nullblock.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.JsonReader
import dev.dyna.nullblock.telemetry.*
import java.io.StringReader

internal inline fun Cursor.each(block: Cursor.() -> Unit) = use {
    while (moveToNext()) block()
}

internal fun ratio(total: Long, n: Long) = if (n == 0L) 0.0 else total.toDouble() / n

/** The median averages the middle pair, p95 uses nearest rank. Input must be sorted.
 * [from] is where the group begins when one cursor holds several.
 */
internal fun Cursor.median(n: Int, from: Int = 0): Double {
    if (n == 0) return 0.0
    check(moveToPosition(from + (n - 1) / 2))
    val first = getDouble(0)
    check(moveToPosition(from + n / 2))
    return (first + getDouble(0)) / 2
}

internal fun Cursor.p95(n: Int): Long {
    if (n == 0) return 0
    check(moveToPosition(((95L * n - 1) / 100).toInt()))
    return getLong(0)
}

/** Adds a stored {"NAME":count} object to [totals]. */
internal fun addCounts(json: String, totals: MutableMap<String, Long>) = JsonReader(StringReader(json)).use { counts ->
    counts.beginObject()
    while (counts.hasNext()) {
        val key = counts.nextName()
        totals[key] = (totals[key] ?: 0) + counts.nextLong()
    }
    counts.endObject()
}

/** A filter pinned to the runs that had finished when the read began. */
internal class Selection(val where: String, val args: Array<String>)

/** Medians need every score and think time in order. */
internal class Spread(val medianScore: Double, val medianThinkMs: Double, val p95ThinkMs: Long)

/** Queries that mean the same thing in every game. */
internal class RunQueries(tables: RunTables) {
    val fromRuns = " FROM ${tables.runs} r WHERE "
    val fromMoves = " FROM ${tables.runs} r JOIN ${tables.moves} m ON m.run_id=r.run_id WHERE "
    private val savedSession = "SELECT snapshot_json FROM ${tables.sessions} WHERE mode=?"
    private val bestScore = "SELECT coalesce(max(final_score),0) FROM ${tables.runs} WHERE is_completed=1 AND mode=?"
    private val lastFinished = "SELECT coalesce(max(completion_index),0) FROM ${tables.runs}"

    fun session(db: SQLiteDatabase, mode: String): String? = db.rawQuery(savedSession, arrayOf(mode)).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    fun best(db: SQLiteDatabase, mode: String): Long = db.rawQuery(bestScore, arrayOf(mode)).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    fun lastFinished(db: SQLiteDatabase): Long = db.rawQuery(lastFinished, null).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    fun spread(db: SQLiteDatabase, s: Selection): Spread {
        val median = db.rawQuery("SELECT final_score$fromRuns${s.where} ORDER BY final_score", s.args).use { it.median(it.count) }
        return db.rawQuery("SELECT think_time_ms$fromMoves${s.where} ORDER BY think_time_ms", s.args).use {
            Spread(median, it.median(it.count), it.p95(it.count))
        }
    }

    fun trend(db: SQLiteDatabase, s: Selection): List<ScoreTrendPoint> {
        val points = mutableListOf<ScoreTrendPoint>()
        var sum = 0L
        db.rawQuery("SELECT run_id,started_at_ms,final_score$fromRuns${s.where} ORDER BY started_at_ms,run_id", s.args).each {
            if (points.size >= 10) sum -= points[points.size - 10].score
            val score = getLong(2)
            sum += score
            points += ScoreTrendPoint(getString(0), getLong(1), score, sum.toDouble() / minOf(10, points.size + 1))
        }
        return points
    }

    /** Sparse half-open buckets. */
    fun histogram(db: SQLiteDatabase, s: Selection, width: Int): List<HistogramBucket> {
        require(width > 0)
        val buckets = mutableListOf<HistogramBucket>()
        db.rawQuery("SELECT (final_score/$width)*$width AS bucket,count(*)$fromRuns${s.where} GROUP BY bucket ORDER BY bucket",
            s.args).each { buckets += HistogramBucket(getLong(0), getLong(0) + width, getLong(1)) }
        return buckets
    }

    /** Runs and moves each use their own timestamp, including sessions crossing midnight. */
    fun hours(db: SQLiteDatabase, s: Selection, hour: (Long) -> Int): List<HourOfDayStats> {
        val runs = LongArray(24)
        val scores = LongArray(24)
        val moves = LongArray(24)
        val thinks = LongArray(24)
        db.rawQuery("SELECT started_at_ms,final_score$fromRuns${s.where}", s.args).each {
            val at = hour(getLong(0))
            runs[at]++
            scores[at] += getLong(1)
        }
        db.rawQuery("SELECT timestamp_ms,think_time_ms$fromMoves${s.where}", s.args).each {
            val at = hour(getLong(0))
            moves[at]++
            thinks[at] += getLong(1)
        }
        return List(24) { HourOfDayStats(it, runs[it], moves[it], ratio(scores[it], runs[it]), ratio(thinks[it], moves[it])) }
    }
}
