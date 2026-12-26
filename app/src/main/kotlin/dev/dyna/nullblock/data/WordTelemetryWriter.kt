package dev.dyna.nullblock.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.telemetry.WordFindRecord
import dev.dyna.nullblock.words.*
import kotlinx.coroutines.Deferred
import org.json.JSONObject

/** Detaches the live game on the caller's thread, then encodes and stores it on the writer's. */
internal class WordTelemetryWriter(private val queue: WriteQueue) {
    fun enqueue(game: WordEngine, find: WordFindRecord?, now: Long): Deferred<Unit> {
        val state = game.snapshot()
        val end = game.endReason
        return queue.submit { db ->
            val id = state.info.runId
            val snapshot = WordSnapshotCodec.encode(state)
            RunTables.WORDS.record(db, id, state.info.mode.name, state.totals.words,
                runValues(state, end, now, snapshot), find?.let { findValues(id, it) },
                end != null, snapshot, now) { summary(it, id) }
        }
    }

    private fun runValues(s: WordSnapshot, end: WordEndReason?, now: Long, snapshot: String) = ContentValues(26).apply {
        put("run_id", s.info.runId)
        put("mode", s.info.mode.name)
        put("category", s.info.category.name)
        put("seed_code", s.info.seedCode)
        put("seed_long", s.info.seed)
        put("daily_date", s.info.dailyDate?.toString())
        put("started_at_ms", s.info.startedAtMs)
        put("is_completed", end != null)
        put("rules_version", WordFairnessSpec.version)
        put("direction_counts", JSONObject().apply {
            for (direction in WordDirection.entries) put(direction.name, s.directionCounts[direction.ordinal])
        }.toString())
        put("length_counts", JSONObject().apply {
            s.lengthCounts.forEachIndexed { i, n -> put((WordDictionary.MIN_LENGTH + i).toString(), n) }
        }.toString())
        if (end != null) {
            put("ended_at_ms", now)
            put("end_reason", end.name)
            put("end_snapshot", snapshot)
        }
        with(s.totals) {
            put("active_play_ms", activePlayMs)
            put("final_score", score)
            put("total_moves", words)
            put("total_waves", waves)
            put("false_swipes", falseSwipes)
            put("hints_used", hints)
            put("bonus_cells_hit", bonusCells)
            put("max_streak", maxStreak)
            put("wpm", wordsPerMinute)
            put("accuracy_pct", accuracy)
        }
    }

    private fun findValues(id: String, f: WordFindRecord) = ContentValues(22).apply {
        put("run_id", id)
        put("move_index", f.index)
        put("timestamp_ms", f.timing.timestampMs)
        put("think_time_ms", f.timing.thinkMs)
        put("drag_duration_ms", f.timing.dragMs)
        put("hesitation_switches", f.timing.hesitationSwitches)
        put("word", f.word)
        put("category", f.category.name)
        put("direction", f.direction.name)
        put("word_length", f.word.length)
        put("start_cell", f.start)
        put("end_cell", f.end)
        put("reversed_swipe", f.reversedSwipe)
        put("bonus_hit", f.bonusHit)
        put("hint_assisted", f.hintAssisted)
        put("wave_index", f.wave)
        put("points_earned", f.points)
        put("score_after", f.scoreAfter)
        put("streak_after", f.streakAfter)
        put("charge_after", f.chargeAfter)
        put("time_bonus_ms", f.timeBonusMs)
        put("ability_used", f.abilities.takeIf { it.isNotEmpty() }?.joinToString(",") { it.name })
    }

    private fun summary(db: SQLiteDatabase, id: String) = ContentValues().apply {
        db.rawQuery("SELECT avg(think_time_ms) FROM word_finds WHERE run_id=?", arrayOf(id)).use {
            check(it.moveToFirst())
            put("avg_find_ms", it.getDouble(0))
        }
    }
}
