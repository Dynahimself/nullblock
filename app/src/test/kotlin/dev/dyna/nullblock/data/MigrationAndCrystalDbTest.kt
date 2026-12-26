package dev.dyna.nullblock.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import java.io.File
import java.io.StringWriter
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class MigrationAndCrystalDbTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Toronto")
    private val today = LocalDate.of(2026, 12, 20)
    private val filter = CrystalStatsFilter(zone = zone, today = today)

    // Migration

    /**
     * nullblock-v1.db was written by the v1.0.0 code itself at commit 63869dc: 15 finished runs
     * played by bots over all three modes, and one unfinished run in each. The FLUX one was left
     * between a Rotate and the move it belongs to.
     */
    private fun shipped(name: String): File = context.getDatabasePath(name).apply {
        parentFile!!.mkdirs()
        writeBytes(MigrationAndCrystalDbTest::class.java.getResourceAsStream("/nullblock-v1.db")!!.readBytes())
    }

    private fun <T> raw(file: File, block: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use(block)

    // The helper is not AutoCloseable before API 29.
    private fun <T> opened(name: String, block: NullBlockDatabase.() -> T): T {
        val helper = NullBlockDatabase(context, name)
        try {
            return helper.block()
        } finally {
            helper.close()
        }
    }

    private fun SQLiteDatabase.rows(sql: String): List<List<String?>> = rawQuery(sql, null).use {
        List(it.count) { _ ->
            it.moveToNext()
            // The type is part of the value: a REAL must not come back as INTEGER.
            List(it.columnCount) { c -> "${it.getType(c)}:${it.getString(c)}" }
        }
    }

    private fun SQLiteDatabase.columns(table: String) = rawQuery("SELECT * FROM $table LIMIT 0", null).use { it.columnNames.toList() }
    private fun SQLiteDatabase.count(table: String) = rows("SELECT count(*) FROM $table").single().single()!!.drop(2).toInt()

    private val v1Tables = mapOf("runs" to "run_id", "moves" to "id", "saved_sessions" to "mode")

    @Config(sdk = [26, 35])
    @Test fun shippedDatabaseMigratesWithoutLosingAByte() = runBlocking {
        val file = shipped("update.db")
        val before = mutableMapOf<String, List<List<String?>>>()
        val columns = mutableMapOf<String, String>()
        raw(file) {
            assertEquals(1, version)
            for ((table, key) in v1Tables) {
                columns[table] = columns(table).joinToString(",")
                before[table] = rows("SELECT ${columns[table]} FROM $table ORDER BY $key")
            }
        }
        assertEquals(listOf(18, 500, 3), before.values.map { it.size })

        val helper = NullBlockDatabase(context, "update.db")
        val repo = TelemetryRepository(helper)
        val db = helper.writableDatabase
        assertEquals(2, db.version)
        for ((table, key) in v1Tables) {
            assertEquals(table, before[table], db.rows("SELECT ${columns[table]} FROM $table ORDER BY $key"))
        }
        assertEquals(listOf("zen_reliefs", "death_reason"), db.columns("runs") - columns["runs"]!!.split(",").toSet())
        assertEquals(listOf(listOf("1:0", "0:null", "1:18")), db.rows("SELECT zen_reliefs,death_reason,count(*) FROM runs GROUP BY 1,2"))
        assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
        assertEquals("1:1", db.rows("PRAGMA foreign_keys").single().single())
        assertEquals("3:ok", db.rows("PRAGMA integrity_check").single().single())
        assertTrue(db.rows("SELECT name FROM sqlite_master WHERE name LIKE '%v2%'").isEmpty())

        // CRC32 of both exports as v1.0.0 wrote them from this file.
        val old = StatsFilter(zone = zone, today = today)
        for ((json, expected) in listOf(true to 2323214683L, false to 305765036L)) {
            val text = StringWriter()
            if (json) repo.exporter.json(text, old) else repo.exporter.csv(text, old)
            assertEquals(expected, crc(withoutV2Columns(text.toString(), json)))
        }
        val stats = repo.overview(old)
        assertEquals(listOf(1213L, 15L, 442L, 132L), listOf(stats.highScore, stats.totalRuns, stats.moves, stats.lines))
        assertEquals(228.0, stats.medianScore, .0)
        assertEquals(2150.7963800904977, stats.avgThinkMs, 1e-9)
        for (run in repo.runs(old)) {
            assertNull("v1 kept no reason", run.deathReason)
            val post = repo.postMortem(run.runId)!!
            assertEquals(run.moves, post.moves.size)
            // The final board still tells a lock from a forfeit.
            assertNotNull(GameEngine.restore(post.finalState).deathReason)
        }
        assertEquals(481L, repo.postMortem("v1,\"quoted\"")!!.summary.score)
        repo.close()
    }

    @Config(sdk = [26, 35])
    @Test fun savedSessionsResumeAndFinishAfterTheUpdate() = runBlocking {
        val file = shipped("sessions.db")
        val snapshots = raw(file) {
            rawQuery("SELECT mode,snapshot_json FROM saved_sessions", null).use {
                List(it.count) { _ -> it.moveToNext(); it.getString(0) to it.getString(1) }.toMap()
            }
        }
        val helper = NullBlockDatabase(context, "sessions.db")
        val repo = TelemetryRepository(helper)
        for (mode in listOf(GameMode.PURE, GameMode.PURE_DAILY, GameMode.FLUX)) {
            val json = snapshots.getValue(mode.name)
            val game = repo.resume(mode)!!
            assertEquals("the v1 encoding is unchanged", json, SnapshotCodec.encode(game.snapshot()))
            val twin = GameEngine.restore(SnapshotCodec.decode(json))
            val moves = game.moves
            repeat(3) {
                assertTrue(play(game))
                assertTrue(play(twin))
                repo.recordMove(game, MoveTiming(100, 50, 0))
            }
            assertEquals(SnapshotCodec.encode(twin.snapshot()), SnapshotCodec.encode(game.snapshot()))
            game.forfeit()
            repo.checkpoint(game).await()
            assertNull(repo.resume(mode))
            val post = repo.postMortem(game.info.runId)!!
            assertEquals(moves + 3, post.moves.size)
            assertEquals(DeathReason.FORFEIT, post.summary.deathReason)
            if (mode == GameMode.FLUX) assertEquals(listOf(dev.dyna.nullblock.flux.Ability.ROTATE), post.moves[moves].abilities)
        }
        assertEquals(18L, repo.overview().totalRuns)
        // Both the widened CHECK and the cascade are live on a migrated file.
        val zen = GameEngine(RunInfo(GameMode.ZEN, 1))
        repo.checkpoint(zen).await()
        assertEquals(zen.info, repo.resume(GameMode.ZEN)!!.info)
        val db = helper.writableDatabase
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) { db.execSQL("UPDATE runs SET mode='OTHER'") }
        val left = db.count("moves") - 35
        db.execSQL("DELETE FROM runs WHERE run_id=?", arrayOf("v1,\"quoted\""))
        assertEquals(left, db.count("moves"))
        repo.close()
    }

    @Test fun migratedAndFreshSchemasAreIdentical() {
        fun schema(name: String) = opened(name) {
            readableDatabase.rows("SELECT type,name,tbl_name,replace(sql,'\"','') FROM sqlite_master WHERE name<>'android_metadata' ORDER BY type,name")
        }
        shipped("migrated.db")
        val migrated = schema("migrated.db")
        assertEquals(schema("fresh.db"), migrated)
        assertTrue(migrated.map { it[1] }.containsAll(listOf("3:runs_time", "3:runs_mode_time", "3:crystal_runs_time",
            "3:crystal_runs_mode_time", "3:crystal_moves", "3:crystal_saved_sessions")))
        shipped("reopened.db")
        repeat(2) { assertEquals(migrated, schema("reopened.db")) }
    }

    @Config(sdk = [26, 35])
    @Test fun failedMigrationLeavesTheOldFileIntact() {
        val file = shipped("broken.db")
        val before = raw(file) {
            // No shipped build can write an orphan. It stands in for any failure late in the upgrade.
            execSQL("UPDATE moves SET run_id='gone' WHERE id=1")
            v1Tables.map { (table, key) -> rows("SELECT * FROM $table ORDER BY $key") }
        }
        val failure = assertThrows(IllegalStateException::class.java) { opened("broken.db") { writableDatabase } }
        assertTrue(failure.message!!.contains("orphan 1"))
        raw(file) {
            assertEquals(1, version)
            assertEquals(before, v1Tables.map { (table, key) -> rows("SELECT * FROM $table ORDER BY $key") })
            assertTrue(rows("SELECT name FROM sqlite_master WHERE name LIKE 'crystal%' OR name='runs_v2'").isEmpty())
            execSQL("UPDATE moves SET run_id=(SELECT run_id FROM moves WHERE id=2) WHERE id=1")
        }
        opened("broken.db") { assertEquals(500, writableDatabase.count("moves")) }
    }

    @Test fun aLongHistoryMigratesQuickly() {
        val file = shipped("long.db")
        val counts = raw(file) {
            // 111 copies of every finished run, each under its own id and place in the history.
            val copies = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<111)"
            fun copy(table: String, change: Map<String, String>, where: String) {
                val columns = columns(table).filter { it != "id" }
                execSQL("$copies INSERT INTO $table(${columns.joinToString()}) SELECT ${columns.joinToString { change[it] ?: it }} FROM $table,n WHERE $where")
            }
            val id = mapOf("run_id" to "run_id||'-'||i", "completion_index" to "completion_index+i*100")
            copy("runs", id, "is_completed=1")
            copy("moves", id, "run_id IN (SELECT run_id FROM runs WHERE is_completed=1)")
            v1Tables.keys.map { count(it) }
        }
        assertEquals(listOf(18 + 15 * 111, 500 + 442 * 111, 3), counts)
        opened("long.db") {
            val start = System.nanoTime()
            val db = writableDatabase
            val ms = (System.nanoTime() - start) / 1e6
            println(String.format(Locale.ROOT, "AUDIT migration of %d runs and %d moves: %.1f ms", counts[0], counts[1], ms))
            assertEquals(counts, v1Tables.keys.map { db.count(it) })
            assertTrue("$ms ms", ms < 1000)
        }
    }

    // Block modes in the database

    @Test fun zenAndBlitzKeepTheirOwnSessionsScoresAndReasons() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "modes.db"))
        val zen = GameEngine(RunInfo(GameMode.ZEN, 6))
        val blitz = GameEngine(RunInfo(GameMode.BLITZ, 6))
        val pure = GameEngine(RunInfo(GameMode.PURE, 6))
        for (game in listOf(zen, blitz, pure)) repo.checkpoint(game)
        while (zen.zenReliefs < 2) {
            check(play(zen))
            repo.recordMove(zen, MoveTiming(100, 20, 0))
        }
        repeat(5) {
            blitz.advanceActiveTime(700)
            check(play(blitz))
            repo.recordMove(blitz, MoveTiming(500, 200, 0))
        }
        for (game in listOf(zen, blitz, pure)) {
            val loaded = repo.resume(game.info.mode)!!
            assertEquals(SnapshotCodec.encode(game.snapshot()), SnapshotCodec.encode(loaded.snapshot()))
        }
        zen.forfeit()
        blitz.advanceActiveTime(Long.MAX_VALUE / 2)
        while (pure.death == null) {
            check(play(pure))
            repo.recordMove(pure, MoveTiming(100, 20, 0))
        }
        repeat(2) { for (game in listOf(zen, blitz, pure)) repo.checkpoint(game).await() }
        for ((game, reason) in listOf(zen to DeathReason.FORFEIT, blitz to DeathReason.TIME_UP, pure to DeathReason.NO_SPACE)) {
            val mode = game.info.mode
            assertNull(repo.resume(mode))
            assertEquals(game.score, repo.bestScore(mode))
            val run = repo.runs(StatsFilter(ModeFilter.valueOf(mode.name))).single()
            assertEquals(reason, run.deathReason)
            assertEquals(game.zenReliefs, run.zenReliefs)
            assertEquals(game.death, GameEngine.restore(repo.postMortem(run.runId)!!.finalState).death)
        }
        assertEquals(3L, repo.overview().totalRuns)
        // Only the PURE run was ended by a piece.
        assertEquals(mapOf(pure.death!!.pieceId to 1L), repo.mastery().filter { it.killerCount > 0 }.associate { it.pieceId to it.killerCount })
        repo.close()
    }

    @Test fun crystalFxDensityPersistsAndFallsBack() {
        val settings = SettingsRepository(context)
        assertEquals(CrystalFxDensity.RICH, settings.settings.value.crystalFx)
        for (density in CrystalFxDensity.entries) {
            settings.update { it.copy(crystalFx = density) }
            assertEquals(density, SettingsRepository(context).settings.value.crystalFx)
        }
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("crystal_fx", "NUCLEAR").apply()
        assertEquals(CrystalFxDensity.RICH, SettingsRepository(context).settings.value.crystalFx)
    }

    // Crystal telemetry

    private fun swap(game: CrystalEngine, random: Random) {
        val swaps = game.board.findAllValidSwaps()
        var skip = random.nextInt(swaps.count)
        var chosen = 0 to 0
        swaps.forEach { a, b -> if (skip-- == 0) chosen = if (random.nextBoolean()) a to b else b to a }
        check(game.swap(chosen.first, chosen.second))
    }

    @Config(sdk = [26, 35])
    @Test fun crystalRunsResumeFinishAndReadBackExactly() = runBlocking {
        val repo = CrystalTelemetryRepository(NullBlockDatabase(context, "crystal.db"))
        val random = Random(3)
        val games = CrystalMode.entries.map { mode ->
            CrystalEngine((if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(today) else CrystalRunInfo(mode, -7))
                .copy(runId = "run,\"${mode.name}\""))
        }
        val records = games.map { mutableListOf<CrystalMoveRecord>() }
        suspend fun advance(n: Int, moves: Int) {
            val game = games[n]
            repeat(moves) {
                if (game.isOver) return
                game.advanceActiveTime(400)
                if (game.affords(CrystalAbility.SHATTER)) {
                    check(game.shatter(random.nextInt(64)))
                    repo.checkpoint(game)
                }
                swap(game, random)
                val timing = MoveTiming(300L + it, 100, it % 3, 5000L + game.moves)
                repo.recordMove(game, timing)
                records[n] += CrystalMoveRecord.capture(game, timing)
            }
        }
        for (n in games.indices) {
            repo.checkpoint(games[n], 1)
            advance(n, 12)
        }
        repo.flush()
        assertEquals(0L, repo.overview().totalRuns)
        assertEquals(0L, repo.dataVersion.value)
        repo.close()

        val reopened = CrystalTelemetryRepository(NullBlockDatabase(context, "crystal.db"))
        for (game in games) {
            val loaded = reopened.resume(game.info.mode)!!
            assertEquals(CrystalSnapshotCodec.encode(game.snapshot()), CrystalSnapshotCodec.encode(loaded.snapshot()))
        }
        for ((n, game) in games.withIndex()) {
            while (!game.isOver) {
                if (game.moves == 28) game.forfeit() else {
                    swap(game, random)
                    val timing = MoveTiming(40, 10, 0, 9000L + game.moves)
                    reopened.recordMove(game, timing)
                    records[n] += CrystalMoveRecord.capture(game, timing)
                }
            }
            repeat(3) { reopened.checkpoint(game, 20_000L + it).await() }
            assertNull(reopened.resume(game.info.mode))
            assertEquals(n + 1L, reopened.dataVersion.value)
            val post = reopened.postMortem(game.info.runId)!!
            assertEquals(records[n], post.moves)
            assertEquals(CrystalSnapshotCodec.encode(game.snapshot()), CrystalSnapshotCodec.encode(post.finalState))
            assertEquals(game.endReason, post.summary.endReason)
            assertEquals(20_000L, post.summary.endedAtMs)
            assertEquals(game.score, reopened.bestScore(game.info.mode))
            assertEquals(game.info.dailyDate, post.summary.dailyDate)
        }
        assertTrue("ARCANE used its Surge", games.last().snapshot().totals.abilities > 0)
        assertEquals(games.last().snapshot().totals.abilities, records.last().sumOf { it.abilities.size })
        assertNull(reopened.postMortem("missing"))
        val late = reopened.recordMove(games[0], MoveTiming(1, 1, 0))
        assertTrue(runCatching { late.await() }.exceptionOrNull()?.message.orEmpty().contains("out-of-order"))
        reopened.close()
    }

    @Test fun gamesShareOneFileWithoutSharingHistoryOrFailures() = runBlocking {
        val helper = NullBlockDatabase(context, "shared.db")
        val blocks = TelemetryRepository(helper)
        val crystals = CrystalTelemetryRepository(helper)
        val block = GameEngine(RunInfo(GameMode.ZEN, 2))
        val crystal = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 2))
        // Two busy queues, one database. Nothing may be lost, reordered or locked out.
        listOf(async(Dispatchers.Default) {
            blocks.checkpoint(block)
            repeat(200) {
                check(play(block))
                blocks.recordMove(block, MoveTiming(1, 1, 0))
            }
        }, async(Dispatchers.Default) {
            crystals.checkpoint(crystal)
            val random = Random(1)
            repeat(200) {
                swap(crystal, random)
                crystals.recordMove(crystal, MoveTiming(1, 1, 0))
            }
        }).awaitAll()
        val crystalJson = CrystalSnapshotCodec.encode(crystal.snapshot())
        assertEquals(crystalJson, CrystalSnapshotCodec.encode(crystals.resume(CrystalMode.ZEN)!!.snapshot()))
        assertEquals(SnapshotCodec.encode(block.snapshot()), SnapshotCodec.encode(blocks.resume(GameMode.ZEN)!!.snapshot()))
        assertEquals(listOf(200, 200), listOf("moves", "crystal_moves").map { helper.readableDatabase.count(it) })

        blocks.resetAllStats()
        assertNull(blocks.resume(GameMode.ZEN))
        assertEquals(listOf(0, 0, 0), RunTables.BLOCK.let { listOf(it.runs, it.moves, it.sessions) }.map { helper.readableDatabase.count(it) })
        assertEquals("the other game is untouched", crystalJson, CrystalSnapshotCodec.encode(crystals.resume(CrystalMode.ZEN)!!.snapshot()))

        // A failed write stops its own queue only, and rolls back whole.
        helper.writableDatabase.execSQL("CREATE TRIGGER jam BEFORE INSERT ON crystal_moves BEGIN SELECT RAISE(ABORT,'jammed'); END")
        swap(crystal, Random(9))
        assertTrue(runCatching { crystals.recordMove(crystal, MoveTiming(1, 1, 0)).await() }.exceptionOrNull()!!.message!!.contains("jammed"))
        assertNotNull(runCatching { crystals.flush() }.exceptionOrNull())
        assertEquals(crystalJson, helper.readableDatabase.rows("SELECT snapshot_json FROM crystal_saved_sessions").single().single()!!.drop(2))
        val next = GameEngine(RunInfo(GameMode.PURE, 1))
        blocks.checkpoint(next).await()
        assertNotNull(blocks.resume(GameMode.PURE))
        crystals.close()
        blocks.close()

        val after = NullBlockDatabase(context, "shared.db").also { it.writableDatabase.execSQL("DROP TRIGGER jam") }
        val fresh = CrystalTelemetryRepository(after)
        fresh.resetAllStats()
        assertEquals(listOf(0, 0, 0), RunTables.CRYSTAL.let { listOf(it.runs, it.moves, it.sessions) }.map { after.readableDatabase.count(it) })
        assertEquals(1, after.readableDatabase.count("saved_sessions"))
        val done = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, 1))
        done.forfeit()
        fresh.checkpoint(done).await()
        assertEquals("a run without a swap still counts", 1L, fresh.overview().totalRuns)
        assertEquals(0.0, fresh.overview().avgDepth, .0)
        assertTrue(fresh.postMortem(done.info.runId)!!.moves.isEmpty())
        fresh.close()
    }

    private val measured = mutableListOf<Pair<String, Double>>()

    private suspend fun measure(name: String, samples: Int = 7, action: suspend () -> Unit) {
        repeat(2) { action() }
        val times = List(samples) {
            val start = System.nanoTime()
            action()
            (System.nanoTime() - start) / 1e6
        }.sorted()
        println(String.format(Locale.ROOT, "AUDIT crystal %s median %.3f ms (n=%d, max %.3f)", name, times[samples / 2], samples, times.last()))
        measured += name to times[samples / 2]
    }

    @Test fun tenThousandSwaps() = runBlocking {
        val helper = NullBlockDatabase(context, "crystalperf.db")
        val repo = CrystalTelemetryRepository(helper)
        val random = Random(2026)
        val games = mutableListOf<CrystalEngine>()
        val moves = mutableListOf<CrystalMoveRecord>()
        val byRun = mutableMapOf<String, MutableList<CrystalMoveRecord>>()
        var swaps = 0
        var n = 0
        while (swaps < 10_000) {
            val mode = CrystalMode.entries[n % 5]
            val day = today.minusDays((n % 60).toLong())
            val at = day.atTime(n % 24, 5).atZone(zone).toInstant().toEpochMilli()
            val game = CrystalEngine((if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(day) else CrystalRunInfo(mode, n.toLong()))
                .copy(runId = "fixture-$n", startedAtMs = at))
            val mine = byRun.getOrPut(game.info.runId) { mutableListOf() }
            repo.checkpoint(game, at)
            while (!game.isOver) {
                if (game.moves == 60 || swaps == 10_000) {
                    game.forfeit()
                    repo.checkpoint(game, at + 90_000)
                    break
                }
                game.advanceActiveTime(1500)
                if (game.isOver) {
                    repo.checkpoint(game, at + 90_000)
                    break
                }
                if (game.affords(CrystalAbility.TRANSMUTE) && game.transmute(random.nextInt(64))) repo.checkpoint(game, at)
                swap(game, random)
                swaps++
                val timing = MoveTiming(random.nextLong(200, 6000), random.nextLong(60, 400), random.nextInt(3), at + game.moves * 1500L)
                repo.recordMove(game, timing)
                CrystalMoveRecord.capture(game, timing).let { moves += it; mine += it }
            }
            games += game
            n++
        }
        repo.flush()
        assertEquals(10_000, moves.size)

        // Every figure, recomputed from the live objects.
        val stats = repo.overview(filter)
        val totals = games.map { it.snapshot().totals }
        assertEquals(games.size.toLong(), stats.totalRuns)
        assertEquals(10_000L, stats.moves)
        assertEquals(games.maxOf { it.score }, stats.highScore)
        assertEquals(totals.sumOf { it.crystals.toLong() }, stats.crystals)
        assertEquals(moves.maxOf { it.metrics.cascadeDepth }, stats.maxDepth)
        assertEquals(moves.map { it.metrics.cascadeDepth }.average(), stats.avgDepth, 1e-9)
        assertEquals(totals.sumOf { it.beams }.toLong(), stats.beams)
        assertEquals(totals.sumOf { it.novas }.toLong(), stats.novas)
        assertEquals(totals.sumOf { it.prisms }.toLong(), stats.prisms)
        assertEquals(moves.sumOf { it.metrics.specialsTriggeredCount }.toLong(), stats.triggered)
        assertEquals(moves.count { it.metrics.megaComboKind != MegaComboKind.NONE }.toLong(), stats.megaCombos)
        assertEquals(moves.count { it.shuffled }.toLong(), stats.shuffles)
        assertEquals(moves.count { it.metrics.missedSpecialCraft } / 100.0, stats.missedCraftRate, 1e-9)
        assertEquals(moves.map { it.metrics.validSwapsAfter }.average(), stats.avgValidSwaps, 1e-6)
        val thinks = moves.map { it.timing.thinkMs }.sorted()
        assertEquals(thinks.average(), stats.avgThinkMs, 1e-6)
        assertEquals((thinks[4999] + thinks[5000]) / 2.0, stats.medianThinkMs, .0)
        assertEquals(thinks[9499], stats.p95ThinkMs)
        assertEquals(moves.map { it.timing.hesitationSwitches }.average(), stats.avgHesitationSwitches, 1e-9)

        val map = repo.heatmap(filter)
        for (cell in 0..63) {
            assertEquals(moves.count { it.from == cell || it.to == cell }, map.swaps[cell])
            assertEquals(moves.count { (it.clearedMask shr cell) and 1uL != 0uL }, map.clears[cell])
        }
        val mastery = repo.mastery(filter)
        assertEquals(CrystalColor.entries.toList(), mastery.colors.map { it.color })
        for (stat in mastery.colors) {
            val led = moves.filter { it.leadColor == stat.color }
            assertEquals(led.size.toLong(), stat.swaps)
            assertEquals(games.sumOf { it.snapshot().colorCounts[stat.color.ordinal].toLong() }, stat.cleared)
            assertEquals(led.map { it.points }.average(), stat.avgPoints, 1e-6)
            assertEquals(led.count { it.metrics.specialsCreatedCount > 0 } * 100.0 / led.size, stat.craftRate, 1e-9)
        }
        assertEquals(MegaComboKind.entries.drop(1), mastery.combos.map { it.kind })
        for (stat in mastery.combos) {
            val made = moves.filter { it.metrics.megaComboKind == stat.kind }
            assertEquals(made.size.toLong(), stat.count)
            if (made.isNotEmpty()) assertEquals(made.map { it.metrics.crystalsCleared }.average(), stat.avgCleared, 1e-9)
        }
        val hours = repo.hours(filter)
        assertEquals(10_000L, hours.sumOf { it.moves })
        assertEquals(games.count { it.info.startedAtMs.let(filter::hour) == 7 }.toLong(), hours[7].runs)
        assertEquals(games.size, repo.trend(filter).size)
        assertEquals(games.size.toLong(), repo.histogram(filter).sumOf { it.count })
        for (mode in CrystalMode.entries) {
            val slice = filter.copy(mode = CrystalModeFilter.valueOf(mode.name))
            assertEquals(games.count { it.info.mode == mode }.toLong(), repo.overview(slice).totalRuns)
        }
        val week = repo.overview(filter.copy(window = TimeWindow.DAYS_7))
        assertEquals((0 until n).count { it % 60 < 7 }.toLong(), week.totalRuns)
        assertEquals(byRun["fixture-3"], repo.postMortem("fixture-3")!!.moves)

        measure("overview") { repo.overview(filter) }
        measure("trend") { repo.trend(filter) }
        measure("histogram") { repo.histogram(filter) }
        measure("heatmap") { repo.heatmap(filter) }
        measure("hours") { repo.hours(filter) }
        measure("mastery") { repo.mastery(filter) }
        measure("runs") { repo.runs(filter) }
        measure("postMortem") { repo.postMortem("fixture-3") }
        measure("bestScore") { repo.bestScore(CrystalMode.ZEN) }
        measure("resume") { repo.resume(CrystalMode.ZEN) }
        for ((name, ms) in measured) assertTrue("$name took $ms ms", ms < 30)

        fun plan(sql: String, vararg args: String) = helper.readableDatabase.rawQuery("EXPLAIN QUERY PLAN $sql", args).use {
            List(it.count) { _ -> it.moveToNext(); it.getString(3) }.joinToString()
        }
        val history = "SELECT run_id,started_at_ms,final_score FROM crystal_runs r WHERE r.is_completed=1"
        val all = plan("$history AND r.completion_index<=? ORDER BY started_at_ms,run_id", "9")
        assertTrue(all, "COVERING INDEX crystal_runs_time" in all && "TEMP B-TREE" !in all)
        val one = plan("$history AND r.mode=? AND r.completion_index<=? ORDER BY started_at_ms,run_id", "ZEN", "9")
        assertTrue(one, "COVERING INDEX crystal_runs_mode_time" in one && "TEMP B-TREE" !in one)

        val json = StringWriter()
        val csv = StringWriter()
        measure("JSON", 1) { json.buffer.setLength(0); repo.exporter.json(json, filter) }
        measure("CSV", 1) { csv.buffer.setLength(0); repo.exporter.csv(csv, filter) }
        val data = JSONArray(json.toString())
        assertEquals(games.size, data.length())
        assertEquals(10_000, (0 until data.length()).sumOf { data.getJSONObject(it).getJSONArray("moves").length() })
        val order = games.sortedWith(compareBy({ it.info.startedAtMs }, { it.info.runId }))
        assertEquals(order.map { it.info.runId }, List(data.length()) { data.getJSONObject(it).getString("run_id") })
        val empty = byRun.count { it.value.isEmpty() }
        assertEquals(10_000 + empty + 1, csv.toString().trimEnd().split("\r\n").size)
        println("AUDIT crystal JSON CRC32 ${crc(json.toString())} CSV CRC32 ${crc(csv.toString())}, ${games.size} runs")
        assertEquals(JSON_CRC to CSV_CRC, crc(json.toString()) to crc(csv.toString()))
        repo.close()
    }

    private companion object {
        // Frozen output of this deterministic history: rules, telemetry and export format in one figure.
        const val JSON_CRC = 1319053699L
        const val CSV_CRC = 1526189935L
    }
}
