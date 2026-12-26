package dev.dyna.nullblock.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One FIFO consumer per repository, all on the database's single writer thread. Futures
 * acknowledge transaction durability. Fail closed on a write failure so no later checkpoint can
 * skip a lost move. A failure in one game's queue leaves the other game recording.
 */
internal class WriteQueue(private val helper: NullBlockDatabase) {
    /** Returns true when the write changed finished history, so dashboards must reload. */
    private class Entry(val write: (SQLiteDatabase) -> Boolean, val ack: CompletableDeferred<Unit>)
    private val version = MutableStateFlow(0L)
    val dataVersion = version.asStateFlow()
    private val outstanding = AtomicInteger()
    @Volatile private var failed = false
    @Volatile private var closed = false
    private val queue = Channel<Entry>(Channel.UNLIMITED)
    private val worker = CoroutineScope(helper.writer).launch {
        var failure: Exception? = null
        for (entry in queue) {
            try {
                failure?.let { throw it }
                val db = helper.writableDatabase
                db.beginTransactionNonExclusive()
                val changed = try {
                    entry.write(db).also { db.setTransactionSuccessful() }
                } finally {
                    db.endTransaction()
                }
                if (changed) version.value++
                entry.ack.complete(Unit)
            } catch (ex: Exception) {
                failure = ex
                failed = true
                entry.ack.completeExceptionally(ex)
            } finally {
                outstanding.decrementAndGet()
            }
        }
    }

    /** [write] runs inside its own transaction. */
    fun submit(write: (SQLiteDatabase) -> Boolean): Deferred<Unit> {
        val ack = CompletableDeferred<Unit>()
        outstanding.incrementAndGet()
        if (!queue.trySend(Entry(write, ack)).isSuccess) {
            outstanding.decrementAndGet()
            error("Writer closed")
        }
        return ack
    }

    // Dashboard reads normally have nothing to drain. Keep the FIFO barrier
    // for pending writes and propagate a failed writer even after it drains.
    suspend fun flush() {
        check(!closed) { "Writer closed" }
        if (outstanding.get() != 0 || failed) submit { false }.await()
    }

    /** The helper closes on the writer thread, so never under the other game's transaction. */
    suspend fun close() {
        closed = true
        queue.close()
        worker.join()
        withContext(helper.writer) { helper.close() }
    }
}

/** The three tables of one game. All follow the same run life cycle. [pace] names the run's decision time columns. */
internal enum class RunTables(val runs: String, val moves: String, val sessions: String, private val pace: String = "think") {
    BLOCK("runs", "moves", "saved_sessions"),
    CRYSTAL("crystal_runs", "crystal_moves", "crystal_saved_sessions"),
    WORDS("word_runs", "word_finds", "word_saved_sessions", "find");

    /** Children first, although the cascade would cover them. */
    fun clear(db: SQLiteDatabase): Boolean {
        for (table in listOf(sessions, moves, runs)) db.delete(table, null, null)
        return true
    }

    /**
     * Stores the state after [total] moves together with the [move] that led to it. A finished
     * run replaces its saved session. Returns whether this write finished the run.
     */
    fun record(db: SQLiteDatabase, id: String, mode: String, total: Int, run: ContentValues, move: ContentValues?,
        finished: Boolean, snapshot: String, now: Long, summary: (SQLiteDatabase) -> ContentValues): Boolean {
        val expected = total - if (move == null) 0 else 1
        val args = arrayOf(id, expected.toString())
        val updated = db.update(runs, run, "run_id=? AND is_completed=0 AND total_moves=?", args)
        if (updated == 0) {
            // Pause/stop can checkpoint the same game-over screen repeatedly.
            val completed = "SELECT 1 FROM $runs WHERE run_id=? AND is_completed=1 AND total_moves=?"
            if (move == null && finished && db.rawQuery(completed, args).use { it.moveToFirst() }) return false
            check(expected == 0) { "Missing or out-of-order move for $id" }
            db.insertOrThrow(runs, null, run)
        }
        if (move != null) db.insertOrThrow(moves, null, move)
        if (!finished) {
            db.replaceOrThrow(sessions, null, ContentValues().apply {
                put("mode", mode)
                put("run_id", id)
                put("snapshot_json", snapshot)
                put("updated_at_ms", now)
            })
            return false
        }
        val stats = summary(db)
        // Set once in the same transaction as the terminal move. Readers can pin
        // the completed set without holding a database lock across a SAF export.
        db.rawQuery("SELECT coalesce(max(completion_index),0)+1 FROM $runs", null).use {
            check(it.moveToFirst())
            stats.put("completion_index", it.getLong(0))
        }
        db.rawQuery("SELECT think_time_ms FROM $moves WHERE run_id=? ORDER BY think_time_ms", arrayOf(id)).use {
            check(it.count == total)
            stats.put("median_${pace}_ms", it.median(total))
            stats.put("p95_${pace}_ms", it.p95(total))
        }
        db.update(runs, stats, "run_id=?", arrayOf(id))
        db.delete(sessions, "run_id=?", arrayOf(id))
        return true
    }
}
