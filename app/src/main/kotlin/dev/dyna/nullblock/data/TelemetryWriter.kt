package dev.dyna.nullblock.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.Deferred
import org.json.JSONObject

/** Detaches the live game on the caller's thread, then encodes and stores it on the writer's. */
internal class TelemetryWriter(private val queue: WriteQueue) {
    fun enqueue(game: GameEngine, timing: MoveTiming?, now: Long): Deferred<Unit> {
        val state = game.snapshot()
        val move = timing?.let { MoveRecord.capture(game, it) }
        val death = game.death
        return queue.submit { db ->
            val id = state.info.runId
            val snapshot = SnapshotCodec.encode(state)
            RunTables.BLOCK.record(db, id, state.info.mode.name, state.totals.moves,
                runValues(state, death, now, snapshot), move?.let { moveValues(id, it) },
                death != null, snapshot, now) { summary(it, id) }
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
            put("death_reason", death.reason.name)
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
            put("zen_reliefs", zenReliefs)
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

    private fun summary(db: SQLiteDatabase, id: String) = ContentValues().apply {
        db.rawQuery("""SELECT avg(think_time_ms),avg(occupancy_after),max(occupancy_after),
            avg(isolated_holes_after),avg(surface_roughness_after),sum(missed_clear),sum(hesitation_switches)
            FROM moves WHERE run_id=?""", arrayOf(id)).use {
            check(it.moveToFirst())
            put("avg_think_ms", it.getDouble(0))
            put("avg_occupancy", it.getDouble(1))
            put("peak_occupancy", it.getInt(2))
            put("avg_holes", it.getDouble(3))
            put("avg_roughness", it.getDouble(4))
            put("missed_clear_count", it.getInt(5))
            put("hesitation_switches_total", it.getLong(6))
        }
    }
}
