package dev.dyna.nullblock.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

/** The median averages the middle pair, p95 uses nearest rank. Input must be sorted. */
internal fun Cursor.median(n: Int): Double {
    if (n == 0) return 0.0
    check(moveToPosition((n - 1) / 2))
    val first = getDouble(0)
    check(moveToPosition(n / 2))
    return (first + getDouble(0)) / 2
}

internal fun Cursor.p95(n: Int): Long {
    if (n == 0) return 0
    check(moveToPosition(((95L * n - 1) / 100).toInt()))
    return getLong(0)
}

/** One FIFO consumer per repository. Futures acknowledge transaction durability.
 * Fail closed on a write failure so no later checkpoint can skip a lost move.
 */
internal class TelemetryWriter(private val helper: NullBlockDatabase) {
    private class Entry(val write: (SQLiteDatabase) -> Unit, val ack: CompletableDeferred<Unit>)
    private val version = MutableStateFlow(0L)
    val dataVersion = version.asStateFlow()
    private val outstanding = AtomicInteger()
    @Volatile private var failed = false
    @Volatile private var closed = false
    private val queue = Channel<Entry>(Channel.UNLIMITED)
    private val worker = CoroutineScope(Dispatchers.IO.limitedParallelism(1)).launch {
        var failure: Exception? = null
        for (entry in queue) {
            try {
                failure?.let { throw it }
                entry.write(helper.writableDatabase)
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

    private fun submit(write: (SQLiteDatabase) -> Unit): Deferred<Unit> {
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
        if (outstanding.get() != 0 || failed) submit {}.await()
    }

    suspend fun close() {
        closed = true
        queue.close()
        worker.join()
        withContext(Dispatchers.IO) { helper.close() }
    }

    /** Children first, although the cascade would cover them. Queued behind every earlier write. */
    fun reset(): Deferred<Unit> = submit { db ->
        db.beginTransactionNonExclusive()
        try {
            for (table in listOf("saved_sessions", "moves", "runs")) db.delete(table, null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        version.value++
    }

    fun enqueue(game: GameEngine, timing: MoveTiming?, now: Long): Deferred<Unit> {
        val state = game.snapshot()
        val move = timing?.let { MoveRecord.capture(game, it) }
        val death = game.death
        return submit { db ->
            val snapshot = SnapshotCodec.encode(state)
            db.beginTransactionNonExclusive()
            try {
                val id = state.info.runId
                val expected = state.totals.moves - if (move == null) 0 else 1
                val run = runValues(state, death, now, snapshot)
                val args = arrayOf(id, expected.toString())
                val updated = db.update("runs", run, "run_id=? AND is_completed=0 AND total_moves=?", args)
                if (updated == 0) {
                    // Pause/stop can checkpoint the same game-over screen repeatedly.
                    val completed = "SELECT 1 FROM runs WHERE run_id=? AND is_completed=1 AND total_moves=?"
                    if (move == null && death != null && db.rawQuery(completed, args).use { it.moveToFirst() }) {
                        db.setTransactionSuccessful()
                        return@submit
                    }
                    check(expected == 0) { "Missing or out-of-order move for $id" }
                    db.insertOrThrow("runs", null, run)
                }
                if (move != null) db.insertOrThrow("moves", null, moveValues(id, move))
                if (death == null) {
                    db.replaceOrThrow("saved_sessions", null, ContentValues().apply {
                        put("mode", state.info.mode.name)
                        put("run_id", id)
                        put("snapshot_json", snapshot)
                        put("updated_at_ms", now)
                    })
                } else {
                    finishStats(db, id, state.totals.moves)
                    db.delete("saved_sessions", "run_id=?", arrayOf(id))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (death != null) version.value++
        }
    }

    private fun runValues(s: GameSnapshot, death: Death?, now: Long, snapshot: String) = ContentValues(24).apply {
        put("run_id", s.info.runId)
        put("mode", s.info.mode.name)
        put("seed_code", s.info.seedCode)
        put("seed_long", s.info.seed)
        put("daily_date", s.info.dailyDate?.toString())
        put("started_at_ms", s.info.startedAtMs)
        put("is_completed", death != null)
        put("rules_version", FairnessSpec.version)
        put("draw_counts", JSONObject().apply {
            s.drawCounts.forEachIndexed { i, n -> if (n > 0) put(PieceCatalog.dealt[i].id, n) }
        }.toString())
        if (death != null) {
            put("ended_at_ms", now)
            put("death_piece_id", death.pieceId)
            put("death_board_bitmask", death.board.bits.toLong())
            put("death_snapshot", snapshot)
        }
        with(s.totals) {
            put("active_play_ms", activePlayMs)
            put("final_score", score)
            put("total_moves", moves)
            put("total_blocks_placed", blocks)
            put("total_lines_cleared", lines)
            put("max_combo_streak", maxStreak)
            put("max_multi_clear", maxMulti)
            put("perfect_clears", perfectClears)
            put("flux_abilities_used", abilities)
            put("flux_specials_triggered", specials)
        }
    }

    private fun moveValues(id: String, m: MoveRecord) = ContentValues(26).apply {
        put("run_id", id)
        put("move_index", m.index)
        put("timestamp_ms", m.timing.timestampMs)
        put("think_time_ms", m.timing.thinkMs)
        put("drag_duration_ms", m.timing.dragMs)
        put("hesitation_switches", m.timing.hesitationSwitches)
        put("piece_id", m.pieceId)
        put("piece_cells", m.pieceCells)
        put("placed_row", m.row)
        put("placed_col", m.col)
        put("rows_cleared_mask", m.lines.rows)
        put("cols_cleared_mask", m.lines.cols)
        put("total_lines_cleared", m.lines.count)
        put("points_earned", m.points)
        put("score_after", m.scoreAfter)
        put("combo_streak_after", m.comboAfter)
        put("perfect_clear", m.perfect)
        put("occupancy_after", m.metrics.occupancyCount)
        put("isolated_holes_after", m.metrics.isolatedHoles)
        put("surface_roughness_after", m.metrics.surfaceRoughness)
        put("max_empty_square_after", m.metrics.maxEmptySquare)
        put("valid_placements_after", m.metrics.validCatalogPlacements)
        put("max_possible_lines", m.metrics.maxPossibleLinesForPiece)
        put("missed_clear", m.metrics.missedClear)
        put("specials_triggered_mask", m.specialsMask)
        put("ability_used", m.abilities.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name })
    }

    private fun finishStats(db: SQLiteDatabase, id: String, moves: Int) {
        val args = arrayOf(id)
        val stats = ContentValues()
        // Set once in the same transaction as the terminal move. Readers can pin
        // the completed set without holding a database lock across a SAF export.
        db.rawQuery("SELECT coalesce(max(completion_index),0)+1 FROM runs", null).use {
            check(it.moveToFirst())
            stats.put("completion_index", it.getLong(0))
        }
        db.rawQuery("""SELECT avg(think_time_ms),avg(occupancy_after),max(occupancy_after),
            avg(isolated_holes_after),avg(surface_roughness_after),sum(missed_clear),sum(hesitation_switches)
            FROM moves WHERE run_id=?""", args).use {
            check(it.moveToFirst())
            stats.put("avg_think_ms", it.getDouble(0))
            stats.put("avg_occupancy", it.getDouble(1))
            stats.put("peak_occupancy", it.getInt(2))
            stats.put("avg_holes", it.getDouble(3))
            stats.put("avg_roughness", it.getDouble(4))
            stats.put("missed_clear_count", it.getInt(5))
            stats.put("hesitation_switches_total", it.getLong(6))
        }
        db.rawQuery("SELECT think_time_ms FROM moves WHERE run_id=? ORDER BY think_time_ms", args).use {
            check(it.count == moves)
            stats.put("median_think_ms", it.median(moves))
            stats.put("p95_think_ms", it.p95(moves))
        }
        db.update("runs", stats, "run_id=?", args)
    }
}
