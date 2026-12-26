package dev.dyna.nullblock.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build

class NullBlockDatabase(context: Context, name: String = "nullblock.db",
    cursorFactory: SQLiteDatabase.CursorFactory? = null) :
    SQLiteOpenHelper(context.applicationContext, name, cursorFactory, 1) {

    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        // Keep Android's bounded busy timeout and automatic checkpoints. NORMAL
        // syncs at WAL checkpoints, so abrupt power loss can lose recent commits.
        if (db.isWriteAheadLoggingEnabled) {
            val sql = "PRAGMA synchronous = NORMAL"
            if (Build.VERSION.SDK_INT >= 30) db.execPerConnectionSQL(sql, null)
            else db.execSQL(sql)
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE runs (
                run_id TEXT PRIMARY KEY NOT NULL,
                mode TEXT NOT NULL CHECK(mode IN ('PURE','PURE_DAILY','FLUX')),
                seed_code TEXT NOT NULL,
                seed_long INTEGER NOT NULL,
                daily_date TEXT,
                started_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER,
                active_play_ms INTEGER NOT NULL,
                is_completed INTEGER NOT NULL CHECK(is_completed IN (0,1)),
                completion_index INTEGER UNIQUE,
                final_score INTEGER NOT NULL,
                total_moves INTEGER NOT NULL,
                total_blocks_placed INTEGER NOT NULL,
                total_lines_cleared INTEGER NOT NULL,
                max_combo_streak INTEGER NOT NULL,
                max_multi_clear INTEGER NOT NULL,
                perfect_clears INTEGER NOT NULL,
                avg_think_ms REAL NOT NULL DEFAULT 0,
                median_think_ms REAL NOT NULL DEFAULT 0,
                p95_think_ms INTEGER NOT NULL DEFAULT 0,
                avg_occupancy REAL NOT NULL DEFAULT 0,
                peak_occupancy INTEGER NOT NULL DEFAULT 0,
                avg_holes REAL NOT NULL DEFAULT 0,
                avg_roughness REAL NOT NULL DEFAULT 0,
                missed_clear_count INTEGER NOT NULL DEFAULT 0,
                hesitation_switches_total INTEGER NOT NULL DEFAULT 0,
                death_piece_id TEXT,
                death_board_bitmask INTEGER,
                death_snapshot TEXT,
                flux_abilities_used INTEGER NOT NULL,
                flux_specials_triggered INTEGER NOT NULL,
                draw_counts TEXT NOT NULL,
                rules_version INTEGER NOT NULL
            )
        """.trimIndent())
        // Match both ordering keys in either direction. Only completed rows enter
        // these covering indexes, so ordinary moves never rewrite them.
        val history = "started_at_ms,run_id,completion_index,final_score"
        db.execSQL("CREATE INDEX runs_time ON runs($history) WHERE is_completed=1")
        db.execSQL("CREATE INDEX runs_mode_time ON runs(mode,$history) WHERE is_completed=1")
        db.execSQL("""
            CREATE TABLE moves (
                id INTEGER PRIMARY KEY,
                run_id TEXT NOT NULL REFERENCES runs(run_id) ON DELETE CASCADE,
                move_index INTEGER NOT NULL CHECK(move_index > 0),
                timestamp_ms INTEGER NOT NULL,
                think_time_ms INTEGER NOT NULL,
                drag_duration_ms INTEGER NOT NULL,
                hesitation_switches INTEGER NOT NULL,
                piece_id TEXT NOT NULL,
                piece_cells INTEGER NOT NULL,
                placed_row INTEGER NOT NULL,
                placed_col INTEGER NOT NULL,
                rows_cleared_mask INTEGER NOT NULL,
                cols_cleared_mask INTEGER NOT NULL,
                total_lines_cleared INTEGER NOT NULL,
                points_earned INTEGER NOT NULL,
                score_after INTEGER NOT NULL,
                combo_streak_after INTEGER NOT NULL,
                perfect_clear INTEGER NOT NULL,
                occupancy_after INTEGER NOT NULL,
                isolated_holes_after INTEGER NOT NULL,
                surface_roughness_after INTEGER NOT NULL,
                max_empty_square_after INTEGER NOT NULL,
                valid_placements_after INTEGER NOT NULL,
                max_possible_lines INTEGER NOT NULL,
                missed_clear INTEGER NOT NULL,
                specials_triggered_mask INTEGER NOT NULL,
                ability_used TEXT,
                UNIQUE(run_id, move_index)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE saved_sessions (
                mode TEXT PRIMARY KEY NOT NULL,
                run_id TEXT NOT NULL REFERENCES runs(run_id) ON DELETE CASCADE,
                snapshot_json TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Missing migration from $oldVersion to $newVersion")
    }
}
