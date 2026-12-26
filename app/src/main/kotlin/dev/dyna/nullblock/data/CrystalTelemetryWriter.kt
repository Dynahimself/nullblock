package dev.dyna.nullblock.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.telemetry.*
import kotlinx.coroutines.Deferred
import org.json.JSONObject

/** Detaches the live game on the caller's thread, then encodes and stores it on the writer's. */
internal class CrystalTelemetryWriter(private val queue: WriteQueue) {
    fun enqueue(game: CrystalEngine, timing: MoveTiming?, now: Long): Deferred<Unit> {
        val state = game.snapshot()
        val move = timing?.let { CrystalMoveRecord.capture(game, it) }
        val end = game.endReason
        return queue.submit { db ->
            val id = state.info.runId
            val snapshot = CrystalSnapshotCodec.encode(state)
            RunTables.CRYSTAL.record(db, id, state.info.mode.name, state.totals.moves,
                runValues(state, end, now, snapshot), move?.let { moveValues(id, it) },
                end != null, snapshot, now) { summary(it, id) }
        }
    }

    private fun runValues(s: CrystalSnapshot, end: CrystalEndReason?, now: Long, snapshot: String) = ContentValues(26).apply {
        put("run_id", s.info.runId)
        put("mode", s.info.mode.name)
        put("seed_code", s.info.seedCode)
        put("seed_long", s.info.seed)
        put("daily_date", s.info.dailyDate?.toString())
        put("started_at_ms", s.info.startedAtMs)
        put("is_completed", end != null)
        put("rules_version", CrystalFairnessSpec.version)
        put("color_counts", JSONObject().apply {
            for (color in CrystalColor.entries) put(color.name, s.colorCounts[color.ordinal])
        }.toString())
        if (end != null) {
            put("ended_at_ms", now)
            put("end_reason", end.name)
            put("end_snapshot", snapshot)
        }
        with(s.totals) {
            put("active_play_ms", activePlayMs)
            put("final_score", score)
            put("total_moves", moves)
            put("crystals_cleared", crystals)
            put("total_cascades", cascades)
            put("max_cascade_depth", maxDepth)
            put("beams_crafted", beams)
            put("novas_crafted", novas)
            put("prisms_crafted", prisms)
            put("specials_triggered", triggered)
            put("mega_combos", megaCombos)
            put("board_shuffles", shuffles)
            put("abilities_used", abilities)
        }
    }

    private fun moveValues(id: String, m: CrystalMoveRecord) = ContentValues(26).apply {
        put("run_id", id)
        put("move_index", m.index)
        put("timestamp_ms", m.timing.timestampMs)
        put("think_time_ms", m.timing.thinkMs)
        put("drag_duration_ms", m.timing.dragMs)
        put("hesitation_switches", m.timing.hesitationSwitches)
        put("from_cell", m.from)
        put("to_cell", m.to)
        put("lead_color", m.leadColor.name)
        put("points_earned", m.points)
        put("score_after", m.scoreAfter)
        put("cascade_depth", m.metrics.cascadeDepth)
        put("crystals_cleared", m.metrics.crystalsCleared)
        put("cleared_mask", m.clearedMask.toLong())
        put("specials_created_mask", m.metrics.specialsCreatedMask)
        put("specials_created_count", m.metrics.specialsCreatedCount)
        put("specials_triggered_mask", m.metrics.specialsTriggeredMask)
        put("specials_triggered_count", m.metrics.specialsTriggeredCount)
        put("mega_combo", m.metrics.megaComboKind.takeIf { it != MegaComboKind.NONE }?.name)
        put("valid_swaps_after", m.metrics.validSwapsAfter)
        put("best_craft_before", m.metrics.bestAvailableCraftBefore)
        put("missed_special_craft", m.metrics.missedSpecialCraft)
        put("charge_after", m.chargeAfter)
        put("time_bonus_ms", m.timeBonusMs)
        put("board_shuffled", m.shuffled)
        put("ability_used", m.abilities.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name })
    }

    private fun summary(db: SQLiteDatabase, id: String) = ContentValues().apply {
        db.rawQuery("""SELECT avg(think_time_ms),avg(valid_swaps_after),sum(missed_special_craft),
            sum(hesitation_switches) FROM crystal_moves WHERE run_id=?""", arrayOf(id)).use {
            check(it.moveToFirst())
            put("avg_think_ms", it.getDouble(0))
            put("avg_valid_swaps", it.getDouble(1))
            put("missed_craft_count", it.getInt(2))
            put("hesitation_switches_total", it.getLong(3))
        }
    }
}
