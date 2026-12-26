package dev.dyna.nullblock.data

import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.GraphTest
import dev.dyna.nullblock.ui.onPhone
import dev.dyna.nullblock.ui.stats.*
import dev.dyna.nullblock.ui.theme.NullBlockTheme
import java.io.OutputStream
import java.io.StringWriter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Drops the columns added by schema 2 from an export whose runs carry only their defaults. */
internal fun withoutV2Columns(export: String, json: Boolean): String {
    if (json) return export.replace(",\"zen_reliefs\":0,\"death_reason\":null", "")
    val row = Regex("^(.*),\"(?:0|runs\\.zen_reliefs)\",\"(?:|runs\\.death_reason)\"((?:,\"[^\"]*+(?:\"\"[^\"]*+)*+\"){27})$")
    return export.split("\r\n").joinToString("\r\n") { row.replace(it, "$1$2") }
}

internal fun crc(text: String): Long = CRC32().apply { update(text.toByteArray()) }.value

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class PerformanceAuditTest : GraphTest() {
    // Observe the actual prepared statements, including nested reads, without copying SQL into tests.
    private class Trace : SQLiteDatabase.CursorFactory {
        val statements = linkedMapOf<String, Array<String>?>()
        var recording = false
        @Volatile var count = 0

        override fun newCursor(db: SQLiteDatabase, driver: android.database.sqlite.SQLiteCursorDriver,
            editTable: String?, query: android.database.sqlite.SQLiteQuery): SQLiteCursor {
            count++
            if (recording) {
                val sql = query.toString().substringAfter("SQLiteQuery: ")
                if (sql !in statements) {
                    // API 35 test only. Replay the identical values for parameter-sensitive plans.
                    val field = SQLiteProgram::class.java.getDeclaredField("mBindArgs").apply { isAccessible = true }
                    statements[sql] = (field.get(query) as Array<*>?)?.map { it.toString() }?.toTypedArray()
                }
            }
            return SQLiteCursor(driver, editTable, query)
        }

        fun explain(db: SQLiteDatabase) {
            assertTrue(statements.size >= 15)
            for ((sql, args) in statements) {
                val plan = mutableListOf<String>()
                db.rawQuery("EXPLAIN QUERY PLAN $sql", args).use {
                    while (it.moveToNext()) plan += it.getString(3)
                }
                assertTrue(sql, plan.isNotEmpty())
                println("PLAN ${sql.replace(Regex("\\s+"), " ")} => ${plan.joinToString()}")
            }
        }
    }

    private val filter = StatsFilter(zone = ZoneId.of("America/Toronto"), today = LocalDate.of(2026, 11, 3))

    /** Fixed dates spanning the fall DST change, all modes, all shapes and varied think times. */
    private fun populate(db: SQLiteDatabase) {
        db.beginTransactionNonExclusive()
        try {
            val pieces = PieceCatalog.dealt
            val draws = pieces.joinToString(",", "{", "}") { "\"${it.id}\":${it.tier.copies}" }
            repeat(200) { n ->
                val date = filter.today.minusDays((199 - n) / 4L)
                val at = date.atStartOfDay(filter.zone).toInstant().toEpochMilli() + (n % 24) * 3_600_000L
                val mode = GameMode.entries[n % 3]
                val info = (if (mode == GameMode.PURE_DAILY) RunInfo.daily(date) else RunInfo(mode, n.toLong()))
                    .copy(runId = "fixture-$n", startedAtMs = at)
                val game = GameEngine(info)
                game.forfeit()
                val snapshot = SnapshotCodec.encode(game.snapshot().apply { totals.moves = 50 })
                db.execSQL("""INSERT INTO runs(run_id,mode,seed_code,seed_long,daily_date,started_at_ms,
                    ended_at_ms,active_play_ms,is_completed,completion_index,final_score,total_moves,
                    total_blocks_placed,total_lines_cleared,max_combo_streak,max_multi_clear,perfect_clears,
                    death_piece_id,death_snapshot,flux_abilities_used,flux_specials_triggered,draw_counts,rules_version)
                    VALUES(?,?,?,?,?,?,?,85000,1,?,?,50,157,7,3,2,0,?,?,0,0,?,1)""",
                    arrayOf<Any?>(info.runId, mode.name, SeedCode.encode(info.seed), info.seed, info.dailyDate?.toString(),
                        at, at + 85000, n + 1, n * 37 % 3100, pieces[n % pieces.size].id, snapshot, draws))
                repeat(50) { i ->
                    val p = pieces[(n + i) % pieces.size]
                    db.execSQL("""INSERT INTO moves VALUES(NULL,?,?,?,?,320,1,?,?,?,?,?,?,?,10,?,1,0,?,2,6,3,42,1,?,0,NULL)""",
                        arrayOf<Any?>(info.runId, i + 1, at + 1700 * i, (n * 311 + i * 313) % 5000, p.id, p.cellCount,
                            (n + i) % (9 - p.height), (n + 3 * i) % (9 - p.width),
                            if (i % 11 == 0) 1 shl (n % 8) else 0, if (i % 19 == 0) 1 else 0,
                            if (i % 11 == 0 || i % 19 == 0) 1 else 0, i * 10, i + 1, i % 2))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private suspend fun measure(name: String, samples: Int = 7, action: suspend () -> Unit) {
        repeat(2) { action() }
        val times = DoubleArray(samples)
        for (i in times.indices) {
            val start = System.nanoTime()
            action()
            times[i] = (System.nanoTime() - start) / 1e6
        }
        times.sort()
        println(String.format(Locale.ROOT, "AUDIT %s median %.3f ms (n=%d, min %.3f, max %.3f)",
            name, times[samples / 2], samples, times.first(), times.last()))
        if (name != "JSON" && name != "CSV") {
            assertTrue("$name exceeded the 50 ms dashboard budget", times[samples / 2] < 50)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    fun labLoadsOnDemandReusesResultsAndInvalidatesAfterCommit() {
        val trace = Trace()
        val helper = NullBlockDatabase(RuntimeEnvironment.getApplication(), "cache.db", trace)
        val repo = TelemetryRepository(helper)
        val lab = LabState()
        try {
            populate(helper.writableDatabase)
            trace.recording = true
            onPhone({
                NullBlockTheme(AppSettings()) {
                    TelemetryLab(lab, repo, { _, _ -> }, {}, {})
                }
            }) {
                await("Score distribution")
                val first = trace.count
                assertFalse(trace.statements.keys.any {
                    "placed_row" in it || "timestamp_ms" in it || "draw_counts" in it || "death_piece_id" in it
                })
                val tabs = listOf("BOARD" to "Where blocks land", "CADENCE" to "Your day",
                    "PIECES" to "Nemesis pieces", "RUNS" to "streak", "OVERVIEW" to "Score distribution")
                for ((tab, text) in tabs) {
                    click(tab)
                    await(text)
                    val start = frames.requested
                    idle(4000)
                    assertEquals("idle $tab", start, frames.requested)
                }
                assertTrue(trace.count > first)
                val loaded = trace.count
                for ((tab, text) in tabs) {
                    click(tab)
                    await(text)
                }
                println("AUDIT second tour of five tabs: ${trace.count - loaded} SQLite cursors")
                assertEquals(loaded, trace.count)
                lab.mode = ModeFilter.PURE
                await("Score distribution")
                assertTrue(trace.count > loaded)
                val game = GameEngine(RunInfo(GameMode.PURE, 123))
                val before = repo.dataVersion.value
                runBlocking { repo.checkpoint(game).await() }
                assertEquals(before, repo.dataVersion.value)
                game.forfeit()
                runBlocking { repo.checkpoint(game).await() }
                assertEquals(before + 1, repo.dataVersion.value)
                val committed = trace.count
                await("Score distribution")
                assertTrue(trace.count > committed)
                runBlocking { repo.checkpoint(game).await() }
                assertEquals(before + 1, repo.dataVersion.value)
                runBlocking { repo.resetAllStats() }
                assertEquals(before + 2, repo.dataVersion.value)
                await("No finished runs here")
            }
        } finally {
            runBlocking { repo.close() }
        }
    }

    @Test fun cachedRunPagesRequestOnlyTheMissingSuffix() = runBlocking {
        val trace = Trace()
        val db = NullBlockDatabase(RuntimeEnvironment.getApplication(), "pages.db", trace)
        val repo = TelemetryRepository(db)
        try {
            populate(db.writableDatabase)
            val queries = LabQueries(repo, filter, this)
            trace.recording = true
            val first = queries.runs(51)
            trace.statements.clear()
            val second = queries.runs(101)
            assertEquals(first, second.take(51))
            assertEquals(101, second.size)
            val args = trace.statements.entries.single { "LIMIT ? OFFSET ?" in it.key }.value!!
            assertEquals(listOf("50", "51"), args.takeLast(2))
            val count = trace.count
            assertEquals(first, queries.runs(51))
            assertEquals(second, queries.runs(101))
            assertEquals(count, trace.count)
            assertEquals(repo.runs(filter, 250), queries.runs(251))
        } finally {
            repo.close()
        }
    }

    @Test fun orderedExportsPreserveEmptyRunsQuotesAndTies() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(RuntimeEnvironment.getApplication(), "stream.db"))
        try {
            val ids = listOf("a,\"quoted\"", "b", "c")
            for (id in ids.reversed()) {
                val game = GameEngine(RunInfo(GameMode.PURE, 7, runId = id, startedAtMs = 100))
                repo.checkpoint(game, 100)
                if (id == "b") {
                    repeat(2) {
                        check(play(game))
                        repo.recordMove(game, MoveTiming(50, 20, 0, 110L + it))
                    }
                }
                game.forfeit()
                repo.checkpoint(game, 200)
            }
            val json = StringWriter()
            repo.exporter.json(json, filter)
            val array = JSONArray(json.toString())
            assertEquals(ids, List(array.length()) { array.getJSONObject(it).getString("run_id") })
            assertEquals(listOf(0, 2, 0), List(3) { array.getJSONObject(it).getJSONArray("moves").length() })
            val csv = StringWriter()
            repo.exporter.csv(csv, filter)
            val rows = csv.toString().trimEnd().split("\r\n")
            assertEquals(5, rows.size)
            assertTrue(rows[1].startsWith("\"a,\"\"quoted\"\"\""))
            assertTrue(rows[1].endsWith(",\"\"".repeat(27)))
            assertTrue(rows[2].contains(",\"b\",\"1\",\"110\""))
            assertTrue(rows[3].contains(",\"b\",\"2\",\"111\""))
            assertTrue(rows[4].endsWith(",\"\"".repeat(27)))
        } finally {
            repo.close()
        }
    }

    @Test fun localHoursMatchAcrossDstFractionalOffsetsAndNegativeEpochs() {
        val times = listOf(-1L, -3600001L, 0L, Instant.parse("2026-11-01T05:59:59Z").toEpochMilli(),
            Instant.parse("2026-11-01T06:00:00Z").toEpochMilli(), Instant.parse("2026-03-08T07:00:00Z").toEpochMilli())
        for (zone in listOf("America/Toronto", "Asia/Kathmandu", "Pacific/Chatham")) {
            val local = filter.copy(zone = ZoneId.of(zone))
            for (ms in times) assertEquals(Instant.ofEpochMilli(ms).atZone(local.zone).hour, local.hour(ms))
        }
    }

    @Test fun tenThousandMoves() = runBlocking {
        val trace = Trace()
        val helper = NullBlockDatabase(RuntimeEnvironment.getApplication(), "perf.db", trace)
        val repo = TelemetryRepository(helper)
        try {
            val db = helper.writableDatabase
            populate(db)
            for (pragma in listOf("journal_mode", "synchronous", "busy_timeout", "wal_autocheckpoint", "page_count")) {
                db.rawQuery("PRAGMA $pragma", null).use {
                    check(it.moveToFirst())
                    println("AUDIT $pragma = ${it.getString(0)}")
                    when (pragma) {
                        "journal_mode" -> assertEquals("wal", it.getString(0))
                        "synchronous" -> assertEquals(1, it.getInt(0))
                        else -> assertTrue(it.getInt(0) > 0)
                    }
                }
            }
            suspend fun queries(f: StatsFilter) {
                repo.resume(GameMode.PURE)
                repo.bestScore(GameMode.PURE)
                repo.pace("fixture-1")
                repo.overview(f)
                repo.trend(f)
                repo.histogram(f)
                repo.heatmap(f)
                repo.hours(f)
                repo.depthCurve(f)
                repo.mastery(f)
                repo.runs(f)
                repo.postMortem("fixture-1")
            }
            trace.recording = true
            queries(filter)
            val narrow = filter.copy(mode = ModeFilter.FLUX, window = TimeWindow.DAYS_7)
            queries(narrow)
            suspend fun export(json: Boolean, f: StatsFilter): Long {
                val out = CheckedOutputStream(OutputStream.nullOutputStream(), CRC32())
                if (json) repo.exporter.json(out, f) else repo.exporter.csv(out, f)
                return out.checksum.value
            }
            export(true, filter)
            export(false, filter)
            export(true, narrow)
            export(false, narrow)
            trace.recording = false
            trace.explain(db)
            val stats = repo.overview(filter)
            assertEquals(200L, stats.totalRuns)
            assertEquals(10000L, stats.moves)
            assertEquals(10000L, repo.hours(filter).sumOf { it.moves })
            assertEquals(10000L, repo.mastery(filter).sumOf { it.placements })
            assertEquals(50, repo.postMortem("fixture-1")!!.moves.size)
            measure("overview") { repo.overview(filter) }
            measure("trend") { repo.trend(filter) }
            measure("histogram") { repo.histogram(filter) }
            measure("heatmap") { repo.heatmap(filter) }
            measure("hours") { repo.hours(filter) }
            measure("depthCurve") { repo.depthCurve(filter) }
            measure("mastery") { repo.mastery(filter) }
            measure("runs") { repo.runs(filter) }
            measure("postMortem") { repo.postMortem("fixture-1") }
            for (json in listOf(true, false)) {
                val name = if (json) "JSON" else "CSV"
                val expected = export(json, filter)
                println("AUDIT $name CRC32 $expected")
                // Recorded before changing the exporter. Preserve field order, quoting and numeric types.
                // Schema 2 appends two run columns. Without them every v1.0.0 byte is still there.
                val text = StringWriter()
                if (json) repo.exporter.json(text, filter) else repo.exporter.csv(text, filter)
                assertEquals(if (json) 2763925775L else 2444948851L, crc(withoutV2Columns(text.toString(), json)))
                assertEquals(crc(text.toString()), expected)
                measure(name, 3) { assertEquals(expected, export(json, filter)) }
            }
        } finally {
            repo.close()
        }
    }
}
