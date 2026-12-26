package dev.dyna.nullblock.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import kotlinx.coroutines.Dispatchers

/**
 * Version 1 shipped in v1.0.0. Version 2 (v2.0.0) widens the block modes and adds the crystal tables.
 * Version 3 adds the word search tables and touches nothing older.
 * All games share this file and its one [writer] thread.
 */
class NullBlockDatabase(context: Context, name: String = "nullblock.db",
    cursorFactory: SQLiteDatabase.CursorFactory? = null) :
    SQLiteOpenHelper(context.applicationContext, name, cursorFactory, VERSION) {
    internal val writer = Dispatchers.IO.limitedParallelism(1)

    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        // Rebuilding `runs` drops the old table. With enforcement on, that would first delete its
        // rows and cascade into every move and saved session, and the setting cannot change inside
        // the upgrade transaction. So an old file starts unenforced until onOpen, and the upgrade
        // proves its own integrity before it commits.
        db.setForeignKeyConstraintsEnabled(db.version !in 1 until VERSION)
        // Keep Android's bounded busy timeout and automatic checkpoints. NORMAL
        // syncs at WAL checkpoints, so abrupt power loss can lose recent commits.
        if (db.isWriteAheadLoggingEnabled) {
            val sql = "PRAGMA synchronous = NORMAL"
            if (Build.VERSION.SDK_INT >= 30) db.execPerConnectionSQL(sql, null)
            else db.execSQL(sql)
        }
    }

    override fun onOpen(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    /** New columns go last, so the v1 export columns keep their order. */
    private fun createRuns(db: SQLiteDatabase, name: String) = db.execSQL("""
            CREATE TABLE $name (
                run_id TEXT PRIMARY KEY NOT NULL,
                mode TEXT NOT NULL CHECK(mode IN ('PURE','PURE_DAILY','FLUX','ZEN','BLITZ')),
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
                rules_version INTEGER NOT NULL,
                zen_reliefs INTEGER NOT NULL DEFAULT 0,
                death_reason TEXT
            )
        """.trimIndent())

    /**
     * Match both ordering keys in either direction. Only completed rows enter
     * these covering indexes, so ordinary moves never rewrite them.
     */
    private fun createHistoryIndexes(db: SQLiteDatabase, table: String) {
        val history = "started_at_ms,run_id,completion_index,final_score"
        db.execSQL("CREATE INDEX ${table}_time ON $table($history) WHERE is_completed=1")
        db.execSQL("CREATE INDEX ${table}_mode_time ON $table(mode,$history) WHERE is_completed=1")
    }

    private fun createSessions(db: SQLiteDatabase, name: String, runs: String) = db.execSQL("""
            CREATE TABLE $name (
                mode TEXT PRIMARY KEY NOT NULL,
                run_id TEXT NOT NULL REFERENCES $runs(run_id) ON DELETE CASCADE,
                snapshot_json TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL
            )
        """.trimIndent())

    override fun onCreate(db: SQLiteDatabase) {
        createRuns(db, "runs")
        createHistoryIndexes(db, "runs")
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
        createSessions(db, "saved_sessions", "runs")
        createCrystalTables(db)
        createWordTables(db)
    }

    private fun createCrystalTables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE crystal_runs (
                run_id TEXT PRIMARY KEY NOT NULL,
                mode TEXT NOT NULL CHECK(mode IN ('CLASSIC','DAILY','ZEN','BLITZ','ARCANE')),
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
                crystals_cleared INTEGER NOT NULL,
                total_cascades INTEGER NOT NULL,
                max_cascade_depth INTEGER NOT NULL,
                beams_crafted INTEGER NOT NULL,
                novas_crafted INTEGER NOT NULL,
                prisms_crafted INTEGER NOT NULL,
                specials_triggered INTEGER NOT NULL,
                mega_combos INTEGER NOT NULL,
                board_shuffles INTEGER NOT NULL,
                abilities_used INTEGER NOT NULL,
                avg_think_ms REAL NOT NULL DEFAULT 0,
                median_think_ms REAL NOT NULL DEFAULT 0,
                p95_think_ms INTEGER NOT NULL DEFAULT 0,
                avg_valid_swaps REAL NOT NULL DEFAULT 0,
                missed_craft_count INTEGER NOT NULL DEFAULT 0,
                hesitation_switches_total INTEGER NOT NULL DEFAULT 0,
                end_reason TEXT,
                end_snapshot TEXT,
                color_counts TEXT NOT NULL,
                rules_version INTEGER NOT NULL
            )
        """.trimIndent())
        createHistoryIndexes(db, "crystal_runs")
        db.execSQL("""
            CREATE TABLE crystal_moves (
                id INTEGER PRIMARY KEY,
                run_id TEXT NOT NULL REFERENCES crystal_runs(run_id) ON DELETE CASCADE,
                move_index INTEGER NOT NULL CHECK(move_index > 0),
                timestamp_ms INTEGER NOT NULL,
                think_time_ms INTEGER NOT NULL,
                drag_duration_ms INTEGER NOT NULL,
                hesitation_switches INTEGER NOT NULL,
                from_cell INTEGER NOT NULL CHECK(from_cell BETWEEN 0 AND 63),
                to_cell INTEGER NOT NULL CHECK(to_cell BETWEEN 0 AND 63),
                lead_color TEXT NOT NULL,
                points_earned INTEGER NOT NULL,
                score_after INTEGER NOT NULL,
                cascade_depth INTEGER NOT NULL,
                crystals_cleared INTEGER NOT NULL,
                cleared_mask INTEGER NOT NULL,
                specials_created_mask INTEGER NOT NULL,
                specials_created_count INTEGER NOT NULL,
                specials_triggered_mask INTEGER NOT NULL,
                specials_triggered_count INTEGER NOT NULL,
                mega_combo TEXT,
                valid_swaps_after INTEGER NOT NULL,
                best_craft_before INTEGER NOT NULL,
                missed_special_craft INTEGER NOT NULL,
                charge_after INTEGER NOT NULL,
                time_bonus_ms INTEGER NOT NULL,
                board_shuffled INTEGER NOT NULL,
                ability_used TEXT,
                UNIQUE(run_id, move_index)
            )
        """.trimIndent())
        createSessions(db, "crystal_saved_sessions", "crystal_runs")
    }

    /**
     * `total_moves` and `think_time_ms` keep their names from the other games, so [RunTables] and
     * [RunQueries] read all three alike. Here a move is a find, and its think time is the find time.
     */
    private fun createWordTables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE word_runs (
                run_id TEXT PRIMARY KEY NOT NULL,
                mode TEXT NOT NULL CHECK(mode IN ('CLASSIC','DAILY','ZEN','BLITZ','CIPHER')),
                category TEXT NOT NULL CHECK(category IN
                    ('SYSTEMS','COSMOS','NATURE','PHILOSOPHY','ARCANA','EVERYDAY','MIXED')),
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
                total_waves INTEGER NOT NULL,
                false_swipes INTEGER NOT NULL,
                hints_used INTEGER NOT NULL,
                bonus_cells_hit INTEGER NOT NULL,
                max_streak INTEGER NOT NULL,
                avg_find_ms REAL NOT NULL DEFAULT 0,
                median_find_ms REAL NOT NULL DEFAULT 0,
                p95_find_ms INTEGER NOT NULL DEFAULT 0,
                wpm REAL NOT NULL,
                accuracy_pct REAL NOT NULL,
                end_reason TEXT,
                end_snapshot TEXT,
                direction_counts TEXT NOT NULL,
                length_counts TEXT NOT NULL,
                rules_version INTEGER NOT NULL
            )
        """.trimIndent())
        createHistoryIndexes(db, "word_runs")
        db.execSQL("""
            CREATE TABLE word_finds (
                id INTEGER PRIMARY KEY,
                run_id TEXT NOT NULL REFERENCES word_runs(run_id) ON DELETE CASCADE,
                move_index INTEGER NOT NULL CHECK(move_index > 0),
                timestamp_ms INTEGER NOT NULL,
                think_time_ms INTEGER NOT NULL,
                drag_duration_ms INTEGER NOT NULL,
                hesitation_switches INTEGER NOT NULL,
                word TEXT NOT NULL,
                category TEXT NOT NULL,
                direction TEXT NOT NULL,
                word_length INTEGER NOT NULL,
                start_cell INTEGER NOT NULL,
                end_cell INTEGER NOT NULL,
                reversed_swipe INTEGER NOT NULL CHECK(reversed_swipe IN (0,1)),
                bonus_hit INTEGER NOT NULL CHECK(bonus_hit IN (0,1)),
                hint_assisted INTEGER NOT NULL CHECK(hint_assisted IN (0,1)),
                wave_index INTEGER NOT NULL CHECK(wave_index > 0),
                points_earned INTEGER NOT NULL,
                score_after INTEGER NOT NULL,
                streak_after INTEGER NOT NULL,
                charge_after INTEGER NOT NULL,
                time_bonus_ms INTEGER NOT NULL,
                ability_used TEXT,
                UNIQUE(run_id, move_index)
            )
        """.trimIndent())
        createSessions(db, "word_saved_sessions", "word_runs")
    }

    /** One transaction, opened by the framework. Any failure leaves the old file untouched. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1 until VERSION && newVersion == VERSION) { "Missing migration from $oldVersion to $newVersion" }
        if (oldVersion < 2) upgradeBlocks(db)
        createWordTables(db)
        db.rawQuery("PRAGMA foreign_key_check", null).use {
            check(it.count == 0) { "Migration would orphan ${it.count} rows" }
        }
    }

    /** Version 1 to 2. */
    private fun upgradeBlocks(db: SQLiteDatabase) {
        // A CHECK cannot be altered in place. Fill a copy and rename that: renaming `runs` itself
        // would drag the references in moves and saved_sessions along with it.
        val columns = db.rawQuery("SELECT * FROM runs LIMIT 0", null).use { it.columnNames.joinToString(",") }
        createRuns(db, "runs_v2")
        db.execSQL("INSERT INTO runs_v2($columns) SELECT $columns FROM runs")
        db.execSQL("DROP TABLE runs")
        db.execSQL("ALTER TABLE runs_v2 RENAME TO runs")
        createHistoryIndexes(db, "runs")
        createCrystalTables(db)
    }

    private companion object {
        const val VERSION = 3
    }
}
