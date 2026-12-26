package dev.dyna.nullblock.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.words.*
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
@Config(sdk = [26, 35])
class MigrationV3AndWordDbTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Toronto")
    private val today = LocalDate.of(2026, 12, 26)
    private val filter = WordStatsFilter(zone = zone, today = today)

    // Migration

    /**
     * nullblock-v2.db was written by the v2.0.0 code itself at commit 760053c. It opened the file
     * that v1.0.0 had shipped, upgraded it, finished the open runs and played on: at least two
     * finished runs and one unfinished run in each of the ten modes. The open FLUX run was left
     * between a Rotate and its move, the open ARCANE run between a Shatter and its swap.
     */
    private fun shipped(version: Int, name: String): File = context.getDatabasePath(name).apply {
        parentFile!!.mkdirs()
        writeBytes(MigrationV3AndWordDbTest::class.java.getResourceAsStream("/nullblock-v$version.db")!!.readBytes())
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
    private fun SQLiteDatabase.schema() =
        rows("SELECT type,name,tbl_name,replace(sql,'\"','') FROM sqlite_master WHERE name<>'android_metadata' ORDER BY type,name")

    private val blockTables = listOf("runs", "moves", "saved_sessions")
    private val crystalTables = listOf("crystal_runs", "crystal_moves", "crystal_saved_sessions")
    private val wordTables = listOf("word_runs", "word_finds", "word_saved_sessions")
    private fun tables(version: Int) = if (version == 1) blockTables else blockTables + crystalTables

    /** Every table of [version] with its columns and its rows in file order. */
    private fun SQLiteDatabase.contents(version: Int, columns: Map<String, String> = tables(version).associateWith { columns(it).joinToString(",") }) =
        columns.mapValues { (table, names) -> names to rows("SELECT rowid,$names FROM $table ORDER BY rowid") }

    @Test fun everyShippedDatabaseReachesVersion3WithoutLosingAByte() {
        val sizes = mapOf(1 to listOf(18, 500, 3), 2 to listOf(33, 809, 5, 15, 494, 5))
        for (version in 1..2) {
            val file = shipped(version, "update$version.db")
            val (before, objects) = raw(file) {
                assertEquals(version, this.version)
                contents(version) to schema()
            }
            assertEquals(sizes[version], before.values.map { it.second.size })
            opened(file.name) {
                val db = writableDatabase
                assertEquals(3, db.version)
                val columns = before.mapValues { it.value.first }
                for ((table, content) in db.contents(version, columns)) assertEquals(table, before[table], content)
                assertEquals(if (version == 1) listOf("zen_reliefs", "death_reason") else emptyList<String>(),
                    db.columns("runs") - columns["runs"]!!.split(",").toSet())
                // Version 2 to 3 only adds. Every older object keeps its exact definition.
                if (version == 2) assertEquals(objects, db.schema().filter { !it[2]!!.startsWith("3:word_") })
                assertEquals(listOf(0, 0, 0), wordTables.map { db.count(it) })
                assertTrue(db.rows("PRAGMA foreign_key_check").isEmpty())
                assertEquals("1:1", db.rows("PRAGMA foreign_keys").single().single())
                assertEquals("3:ok", db.rows("PRAGMA integrity_check").single().single())
                assertTrue(db.rows("SELECT name FROM sqlite_master WHERE name LIKE '%\\_v2%' ESCAPE '\\' OR name LIKE '%\\_v3%' ESCAPE '\\'").isEmpty())
            }
        }
    }

    /** Every figure below was printed by v2.0.0 from this very file. */
    @Test fun version2HistoryReadsAndExportsExactlyAsBefore() = runBlocking {
        shipped(2, "history.db")
        val helper = NullBlockDatabase(context, "history.db")
        val blocks = TelemetryRepository(helper)
        val crystals = CrystalTelemetryRepository(helper)
        val block = StatsFilter(zone = zone, today = today)
        val crystal = CrystalStatsFilter(zone = zone, today = today)
        suspend fun export(write: suspend (StringWriter) -> Unit) = crc(StringWriter().also { write(it) }.toString())
        assertEquals(1810951948L, export { blocks.exporter.json(it, block) })
        assertEquals(2519857532L, export { blocks.exporter.csv(it, block) })
        assertEquals(778532332L, export { crystals.exporter.json(it, crystal) })
        assertEquals(163412713L, export { crystals.exporter.csv(it, crystal) })
        with(blocks.overview(block)) {
            assertEquals(listOf(1213L, 28L, 1_990_620L, 768L, 214L, 4994L), listOf(highScore, totalRuns, activePlayMs, moves, lines, p95ThinkMs))
            assertEquals(listOf(269.25, 194.5, 2306.8359375, 1733.5), listOf(avgScore, medianScore, avgThinkMs, medianThinkMs))
        }
        with(crystals.overview(crystal)) {
            assertEquals(listOf(19080L, 10L, 651_575L, 433L, 2599L, 6L, 4877L),
                listOf(highScore, totalRuns, activePlayMs, moves, this.crystals, maxDepth.toLong(), p95ThinkMs))
            assertEquals(listOf(8773.5, 7520.0, 2598.3695150115473, 2479.0), listOf(avgScore, medianScore, avgThinkMs, medianThinkMs))
        }
        for (run in blocks.runs(block)) assertEquals(run.moves, blocks.postMortem(run.runId)!!.moves.size)
        for (run in crystals.runs(crystal)) assertEquals(run.moves, crystals.postMortem(run.runId)!!.moves.size)
        assertEquals(0L, WordTelemetryRepository(helper).overview(filter).totalRuns)
        blocks.close()
    }

    private fun swap(game: CrystalEngine, random: Random) {
        val swaps = game.board.findAllValidSwaps()
        var skip = random.nextInt(swaps.count)
        var chosen = 0 to 0
        swaps.forEach { a, b -> if (skip-- == 0) chosen = a to b }
        check(game.swap(chosen.first, chosen.second))
    }

    @Test fun allTenSavedGamesOfVersion2ResumeAndFinish() = runBlocking {
        val file = shipped(2, "sessions.db")
        val snapshots = raw(file) {
            listOf("saved_sessions", "crystal_saved_sessions").map { table ->
                rows("SELECT mode,snapshot_json FROM $table").associate { it[0]!!.drop(2) to it[1]!!.drop(2) }
            }
        }
        val helper = NullBlockDatabase(context, "sessions.db")
        val blocks = TelemetryRepository(helper)
        for (mode in GameMode.entries) {
            val json = snapshots[0].getValue(mode.name)
            val game = blocks.resume(mode)!!
            assertEquals("the v2 encoding is unchanged", json, SnapshotCodec.encode(game.snapshot()))
            val twin = GameEngine.restore(SnapshotCodec.decode(json))
            val moves = game.moves
            repeat(3) {
                assertEquals(play(twin), play(game).also { assertTrue(it) })
                blocks.recordMove(game, MoveTiming(100, 50, 0))
            }
            assertEquals(SnapshotCodec.encode(twin.snapshot()), SnapshotCodec.encode(game.snapshot()))
            game.forfeit()
            blocks.checkpoint(game).await()
            assertNull(blocks.resume(mode))
            val post = blocks.postMortem(game.info.runId)!!
            assertEquals(moves + 3, post.moves.size)
            if (mode == GameMode.FLUX) assertEquals(listOf(Ability.ROTATE), post.moves[moves].abilities)
        }
        val crystals = CrystalTelemetryRepository(helper)
        for (mode in CrystalMode.entries) {
            val json = snapshots[1].getValue(mode.name)
            val game = crystals.resume(mode)!!
            assertEquals("the v2 encoding is unchanged", json, CrystalSnapshotCodec.encode(game.snapshot()))
            val twin = CrystalEngine.restore(CrystalSnapshotCodec.decode(json))
            val moves = game.moves
            repeat(3) {
                if (game.isOver) return@repeat
                swap(game, Random(it))
                swap(twin, Random(it))
                crystals.recordMove(game, MoveTiming(100, 50, 0))
            }
            assertTrue(game.moves > moves)
            assertEquals(CrystalSnapshotCodec.encode(twin.snapshot()), CrystalSnapshotCodec.encode(game.snapshot()))
            game.forfeit()
            crystals.checkpoint(game).await()
            assertNull(crystals.resume(mode))
            val post = crystals.postMortem(game.info.runId)!!
            assertEquals(game.moves, post.moves.size)
            if (mode == CrystalMode.ARCANE) assertEquals(listOf(CrystalAbility.SHATTER), post.moves[moves].abilities)
        }
        assertEquals(listOf(33L, 15L), listOf(blocks.overview().totalRuns, crystals.overview().totalRuns))
        assertEquals(listOf(0, 0), listOf("saved_sessions", "crystal_saved_sessions").map { helper.readableDatabase.count(it) })
        crystals.close()
    }

    @Test fun everyRouteToVersion3EndsInTheSameSchema() {
        val fresh = opened("fresh.db") { readableDatabase.schema() }
        for (version in 1..2) {
            shipped(version, "route$version.db")
            repeat(2) { assertEquals("from version $version", fresh, opened("route$version.db") { readableDatabase.schema() }) }
        }
        assertTrue(fresh.map { it[1] }.containsAll((wordTables + listOf("word_runs_time", "word_runs_mode_time")).map { "3:$it" }))
    }

    @Test fun aFailedUpgradeLeavesTheOldFileIntact() {
        // Neither can come from a shipped build. The first fails the very last statement of the
        // upgrade, the second the check that follows it.
        val breaks = listOf(
            Triple("CREATE TABLE word_saved_sessions(x)", "word_saved_sessions", "DROP TABLE word_saved_sessions"),
            Triple("UPDATE moves SET run_id='gone' WHERE id=1", "orphan 1", "UPDATE moves SET run_id=(SELECT run_id FROM moves WHERE id=2) WHERE id=1"))
        for (version in 1..2) for ((n, broken) in breaks.withIndex()) {
            val file = shipped(version, "broken$version$n.db")
            val before = raw(file) {
                execSQL(broken.first)
                contents(version) to schema()
            }
            val failure = assertThrows(Exception::class.java) { opened(file.name) { writableDatabase } }
            assertTrue("$failure", broken.second in failure.message!!)
            raw(file) {
                assertEquals(version, this.version)
                assertEquals(before, contents(version) to schema())
                assertEquals("3:ok", rows("PRAGMA integrity_check").single().single())
                execSQL(broken.third)
            }
            opened(file.name) {
                assertEquals(3, writableDatabase.version)
                assertEquals(before.first.values.map { it.second.size }, tables(version).map { writableDatabase.count(it) })
            }
        }
    }

    @Test fun longHistoriesMigrateQuickly() {
        for ((version, copies) in listOf(1 to 111, 2 to 65)) {
            val file = shipped(version, "long$version.db")
            val shippedMs = time(shipped(version, "short$version.db").name)
            val counts = raw(file) {
                // Copies of every finished run, each under its own id and place in the history.
                val many = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<$copies)"
                fun copy(table: String, change: Map<String, String>, where: String) {
                    val columns = columns(table).filter { it != "id" }
                    execSQL("$many INSERT INTO $table(${columns.joinToString()}) SELECT ${columns.joinToString { change[it] ?: it }} FROM $table,n WHERE $where")
                }
                val id = mapOf("run_id" to "run_id||'-'||i", "completion_index" to "completion_index+i*100")
                for ((runs, moves) in tables(version).chunked(3)) {
                    copy(runs, id, "is_completed=1")
                    copy(moves, id, "run_id IN (SELECT run_id FROM $runs WHERE is_completed=1)")
                }
                tables(version).map { count(it) }
            }
            assertTrue("$counts", counts[1] >= 49_000)
            val ms = time(file.name)
            println(String.format(Locale.ROOT, "AUDIT SDK %d v%d to v3: shipped file %.1f ms, long history %s %.1f ms",
                Build.VERSION.SDK_INT, version, shippedMs, tables(version).zip(counts), ms))
            opened(file.name) { assertEquals(counts, tables(version).map { writableDatabase.count(it) }) }
            assertTrue("$ms ms", ms < 1000)
        }
    }

    /** Opens a file for the first time and returns how long that took. */
    private fun time(name: String) = opened(name) {
        val start = System.nanoTime()
        writableDatabase
        (System.nanoTime() - start) / 1e6
    }

    // Word search in the database

    private fun encoded(game: WordEngine) = WordSnapshotCodec.encode(game.snapshot())

    @Test fun wordRunsResumeFinishAndReadBackExactly() = runBlocking {
        // On an upgraded file, so the migrated tables are the ones under test.
        shipped(2, "words.db")
        val random = Random(3)
        val games = WordMode.entries.map { mode ->
            WordEngine((if (mode == WordMode.DAILY) WordRunInfo.daily(today) else WordRunInfo(mode, -7, WordCategory.entries[mode.ordinal]))
                .copy(runId = "run,\"${mode.name}\" é"))
        }.toMutableList()
        val records = games.map { mutableListOf<WordFindRecord>() }
        val first = WordTelemetryRepository(NullBlockDatabase(context, "words.db"))
        suspend fun advance(repo: WordTelemetryRepository, n: Int, finds: Int) {
            val game = games[n]
            repeat(finds) {
                game.advanceActiveTime(random.nextLong(300, 6_000))
                if (game.isOver) return
                if (it % 3 == 0) game.miss(4)
                val ability = WordAbility.entries.random(random)
                if (game.affords(ability) && game.use(ability, game.open().filter { i -> game.helps(ability, i) }.random(random))) {
                    repo.checkpoint(game)
                }
                check(game.find(game.open().random(random), random.nextBoolean()) == WordSwipe.FOUND)
                val drag = random.nextLong(80, 900)
                repo.recordFind(game, drag, 5000L + game.words)
                records[n] += WordFindRecord.capture(game, drag, 5000L + game.words)
                if (game.isOver) return
            }
        }
        for (n in games.indices) {
            first.checkpoint(games[n], 1)
            advance(first, n, 6)
        }
        // A miss and a hint alone survive as well.
        games[4].miss()
        first.checkpoint(games[4])
        first.flush()
        assertEquals(0L, first.overview().totalRuns)
        assertEquals(0L, first.dataVersion.value)
        for (n in games.indices) assertEquals(WordPace(6, records[n].sumOf { it.timing.thinkMs }, games[n].falseSwipes), first.pace(games[n].info.runId))
        first.close()

        val repo = WordTelemetryRepository(NullBlockDatabase(context, "words.db"))
        for (n in games.indices) {
            val loaded = repo.resume(games[n].info.mode)!!
            assertEquals(encoded(games[n]), encoded(loaded))
            // Play on with what the database gave back.
            games[n] = loaded
        }
        for (n in games.indices) {
            while (!games[n].isOver) {
                if (games[n].words >= 24) games[n].forfeit() else advance(repo, n, 1)
            }
            val game = games[n]
            repeat(3) { repo.checkpoint(game, 20_000L + it).await() }
            assertNull(repo.resume(game.info.mode))
            assertEquals(n + 1L, repo.dataVersion.value)
            val post = repo.postMortem(game.info.runId)!!
            assertEquals(records[n], post.finds)
            assertEquals(encoded(game), WordSnapshotCodec.encode(post.finalState))
            assertEquals(game.endReason, WordEngine.restore(post.finalState).endReason)
            val totals = game.snapshot().totals
            assertEquals(WordRunSummary(game.info.runId, game.info.mode, game.info.category, game.info.seedCode, game.info.dailyDate,
                game.info.startedAtMs, 20_000L, game.activePlayMs, game.score, game.words, totals.waves, totals.falseSwipes, totals.hints,
                totals.maxStreak, totals.wordsPerMinute, totals.accuracy, game.endReason!!).copy(endedAtMs = post.summary.endedAtMs), post.summary)
            assertEquals(game.score, repo.bestScore(game.info.mode))
            assertEquals(post.finds.last().scoreAfter, game.score)
            assertEquals(game.score, post.finds.sumOf { it.points })
            // Each find can be replayed from its two cells.
            val board = post.finalState.puzzle
            for (find in post.finds.filter { it.wave == games[n].wave && !board.words.none { w -> w.text == it.word } }) {
                val read = board.grid.read(board.grid.resolveLine(find.start, find.end))
                assertEquals(if (find.reversedSwipe) find.word.reversed() else find.word, read)
            }
        }
        assertEquals(listOf(WordEndReason.ALL_FOUND, WordEndReason.ALL_FOUND, WordEndReason.FORFEIT), repo.runs(filter).sortedBy { it.mode }.map { it.endReason }.take(3))
        assertTrue("CIPHER used its Surge", games.last().snapshot().totals.hints > 0)
        assertEquals(games.last().snapshot().totals.hints, records.last().sumOf { it.abilities.size })
        assertNull(repo.postMortem("missing"))
        val late = repo.recordFind(games[0], 1)
        assertTrue(runCatching { late.await() }.exceptionOrNull()?.message.orEmpty().contains("out-of-order"))
        repo.close()
    }

    @Test fun constraintsAndCascadeAreLiveOnFreshAndUpgradedFiles() = runBlocking {
        shipped(1, "rules1.db")
        shipped(2, "rules2.db")
        for (name in listOf("rules0.db", "rules1.db", "rules2.db")) {
            val helper = NullBlockDatabase(context, name)
            val repo = WordTelemetryRepository(helper)
            val game = WordEngine(WordRunInfo(WordMode.ZEN, 1, WordCategory.COSMOS))
            repeat(12) {
                game.advanceActiveTime(500)
                game.find(game.open().first())
                repo.recordFind(game, 100)
            }
            repo.flush()
            val db = helper.writableDatabase
            for (bad in listOf("UPDATE word_runs SET mode='OTHER'", "UPDATE word_runs SET category='OTHER'", "UPDATE word_runs SET is_completed=2",
                "UPDATE word_finds SET move_index=1", "UPDATE word_finds SET move_index=0 WHERE move_index=1", "UPDATE word_finds SET wave_index=0",
                "UPDATE word_finds SET bonus_hit=7", "UPDATE word_finds SET run_id='gone'", "UPDATE word_saved_sessions SET run_id='gone'")) {
                assertThrows(bad, SQLiteConstraintException::class.java) { db.execSQL(bad) }
            }
            assertEquals(listOf(1, 12, 1), wordTables.map { db.count(it) })
            db.execSQL("DELETE FROM word_runs")
            assertEquals(listOf(0, 0, 0), wordTables.map { db.count(it) })
            repo.close()
        }
    }

    @Test fun threeGamesShareOneFileWithoutSharingHistoryOrFailures() = runBlocking {
        shipped(2, "shared.db")
        val helper = NullBlockDatabase(context, "shared.db")
        val blocks = TelemetryRepository(helper)
        val crystals = CrystalTelemetryRepository(helper)
        val words = WordTelemetryRepository(helper)
        val db = helper.writableDatabase
        val shipped = blockTables + crystalTables
        val block = GameEngine(RunInfo(GameMode.ZEN, 2))
        val crystal = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 2))
        val word = WordEngine(WordRunInfo(WordMode.ZEN, 2, WordCategory.ARCANA))
        val before = shipped.map { db.count(it) }
        // Three busy queues, one database. Nothing may be lost, reordered or locked out.
        listOf(async(Dispatchers.Default) {
            repeat(150) {
                check(play(block))
                blocks.recordMove(block, MoveTiming(1, 1, 0))
            }
        }, async(Dispatchers.Default) {
            val random = Random(1)
            repeat(150) {
                swap(crystal, random)
                crystals.recordMove(crystal, MoveTiming(1, 1, 0))
            }
        }, async(Dispatchers.Default) {
            repeat(150) {
                word.advanceActiveTime(10)
                check(word.find(word.open().first()) == WordSwipe.FOUND)
                words.recordFind(word, 1)
            }
        }).awaitAll()
        for (flush in listOf(blocks::flush, crystals::flush, words::flush)) flush()
        // Each ZEN session replaced the shipped one. That run stays behind unfinished, as in v2.0.0.
        assertEquals(before.zip(listOf(1, 150, 0, 1, 150, 0)) { a, b -> a + b }, shipped.map { db.count(it) })
        assertEquals(listOf(1, 150, 1), wordTables.map { db.count(it) })
        assertEquals(encoded(word), encoded(words.resume(WordMode.ZEN)!!))

        fun content(tables: List<String>) = tables.map { db.rows("SELECT * FROM $it ORDER BY rowid") }
        val others = content(shipped)
        words.resetAllStats()
        assertEquals(listOf(0, 0, 0), wordTables.map { db.count(it) })
        assertEquals("Block and Crystal are untouched, byte for byte", others, content(shipped))
        assertNull(words.resume(WordMode.ZEN))
        assertEquals(SnapshotCodec.encode(block.snapshot()), SnapshotCodec.encode(blocks.resume(GameMode.ZEN)!!.snapshot()))
        assertEquals(CrystalSnapshotCodec.encode(crystal.snapshot()), CrystalSnapshotCodec.encode(crystals.resume(CrystalMode.ZEN)!!.snapshot()))

        // And the other way round.
        val done = WordEngine(WordRunInfo(WordMode.CLASSIC, 5, WordCategory.NATURE))
        done.forfeit()
        words.checkpoint(done).await()
        val open = WordEngine(WordRunInfo(WordMode.CIPHER, 5))
        open.find(0)
        words.recordFind(open, 5).await()
        val mine = content(wordTables)
        blocks.resetAllStats()
        crystals.resetAllStats()
        assertEquals(List(6) { 0 }, shipped.map { db.count(it) })
        assertEquals(mine, content(wordTables))

        // A run without a single find still counts, and divides by nothing.
        with(words.overview()) {
            assertEquals(1L, totalRuns)
            assertEquals(listOf(0.0, 0.0, 0.0, 0.0), listOf(avgFindMs, medianFindMs, wordsPerMinute, accuracy))
        }
        assertTrue(words.postMortem(done.info.runId)!!.finds.isEmpty())
        assertTrue(words.directions().all { it.found == 0L && it.sharePct == 0.0 && it.avgCharsPerSec == 0.0 })

        // A failed write stops its own queue only, and rolls back whole.
        db.execSQL("CREATE TRIGGER jam BEFORE INSERT ON word_finds BEGIN SELECT RAISE(ABORT,'jammed'); END")
        open.find(1)
        assertTrue(runCatching { words.recordFind(open, 1).await() }.exceptionOrNull()!!.message!!.contains("jammed"))
        assertNotNull(runCatching { words.flush() }.exceptionOrNull())
        assertEquals(mine, content(wordTables))
        blocks.checkpoint(GameEngine(RunInfo(GameMode.PURE, 1))).await()
        crystals.checkpoint(CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, 1))).await()
        assertNotNull(blocks.resume(GameMode.PURE))
        assertNotNull(crystals.resume(CrystalMode.CLASSIC))
        words.close()
    }

    @Test fun theAppGraphOwnsTheWordHistory() = runBlocking {
        val graph = AppGraph(context, "graph.db")
        val game = WordEngine(WordRunInfo(WordMode.CLASSIC, 8, WordCategory.PHILOSOPHY))
        game.find(3)
        graph.wordTelemetry.recordFind(game, 40)
        graph.close()
        assertThrows(IllegalStateException::class.java) { graph.wordTelemetry.checkpoint(game) }
        val reopened = AppGraph(context, "graph.db")
        assertEquals(encoded(game), encoded(reopened.wordTelemetry.resume(WordMode.CLASSIC)!!))
        reopened.close()
    }

    @Test fun wordFxDensityPersistsAndFallsBack() {
        val settings = SettingsRepository(context)
        assertEquals(WordFxDensity.RICH, settings.settings.value.wordFx)
        assertEquals(listOf("OFF", "SUBTLE", "RICH", "HYPER"), WordFxDensity.entries.map { it.name })
        for (density in WordFxDensity.entries) {
            settings.update { it.copy(wordFx = density) }
            val stored = SettingsRepository(context).settings.value
            assertEquals(density, stored.wordFx)
            assertEquals("the other game's setting stays", CrystalFxDensity.RICH, stored.crystalFx)
        }
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("word_fx", "NUCLEAR").apply()
        assertEquals(WordFxDensity.RICH, SettingsRepository(context).settings.value.wordFx)
    }

    // Analytics

    /** Players with one habit each. The tables must give that habit back exactly. */
    @Test fun blindSpotsLengthCurveAndMasteryReadBackThePlayer() = runBlocking {
        suspend fun history(name: String, mode: WordMode, category: WordCategory, finds: Int, play: (WordEngine, Int) -> Unit): WordTelemetryRepository {
            val repo = WordTelemetryRepository(NullBlockDatabase(context, name))
            var seed = 0L
            var left = finds
            while (left > 0) {
                val game = WordEngine(WordRunInfo(mode, seed++, category))
                while (!game.isOver && left-- > 0) {
                    play(game, game.open().first())
                    repo.recordFind(game, 50)
                }
                game.forfeit()
                repo.checkpoint(game).await()
            }
            return repo
        }
        // Reads south-west at a third of the pace of anything else.
        val slow = history("blind.db", WordMode.ZEN, WordCategory.MIXED, 400) { game, word ->
            game.advanceActiveTime(if (game.puzzle.words[word].direction == WordDirection.SW) 9_000 else 3_000)
            game.find(word)
        }
        val directions = slow.directions()
        assertEquals(WordDirection.entries.toList(), directions.map { it.direction })
        assertEquals(400L, directions.sumOf { it.found })
        assertEquals(100.0, directions.sumOf { it.sharePct }, 1e-9)
        for (stat in directions) {
            val ms = if (stat.direction == WordDirection.SW) 9_000.0 else 3_000.0
            assertEquals(ms, stat.avgFindMs, .0)
            assertEquals(ms, stat.medianFindMs, .0)
            assertTrue("$stat", stat.found >= 30)
        }
        assertEquals(WordDirection.SW, directions.minBy { it.avgCharsPerSec }.direction)
        slow.close()

        // Reads four letters a second, whatever the length.
        val steady = history("length.db", WordMode.ZEN, WordCategory.NATURE, 300) { game, word ->
            game.advanceActiveTime(250L * game.puzzle.words[word].text.length)
            game.find(word)
        }
        val lengths = steady.lengthsAndCategories().lengths
        assertEquals((4..10).toList(), lengths.map { it.length })
        for (stat in lengths) {
            assertTrue("$stat", stat.found > 0)
            assertEquals(250.0 * stat.length, stat.avgFindMs, 1e-9)
            assertEquals(4.0, stat.avgCharsPerSec, 1e-9)
        }
        steady.close()

        // Slower and wilder with every theme.
        val mixed = history("themes.db", WordMode.ZEN, WordCategory.MIXED, 300) { game, word ->
            val theme = game.puzzle.words[word].category.ordinal
            game.advanceActiveTime(1_000L * (theme + 1))
            repeat(theme) { game.miss() }
            game.find(word)
        }
        for (stat in mixed.lengthsAndCategories().categories) {
            assertTrue("$stat", stat.found >= 30)
            assertEquals(1_000.0 * (stat.category.ordinal + 1), stat.avgFindMs, 1e-9)
            assertEquals(100.0 / (stat.category.ordinal + 1), stat.accuracy, 1e-9)
        }
        assertEquals(WordCategory.themes, mixed.lengthsAndCategories().categories.map { it.category })
        mixed.close()

        // Buys help whenever there is any, and finds those words at once. That must not look like skill.
        var bought = 0L
        val helped = history("helped.db", WordMode.CIPHER, WordCategory.SYSTEMS, 300) { game, word ->
            if (game.use(WordAbility.HINT_FIRST, word)) {
                bought++
                game.advanceActiveTime(1)
            } else {
                game.advanceActiveTime(4_000)
            }
            game.find(word)
        }
        assertTrue("$bought", bought > 30)
        val help = helped.directions()
        assertEquals(bought, help.sumOf { it.hintAssisted })
        assertEquals(300L, help.sumOf { it.found })
        for (stat in help) assertEquals("$stat", 4_000.0, stat.avgFindMs, .0)
        val systems = helped.lengthsAndCategories().categories.first()
        assertEquals(bought * 100.0 / 300, systems.hintSharePct, 1e-9)
        assertEquals(4_000.0, systems.avgFindMs, .0)
        helped.close()
    }

    private val measured = mutableListOf<Pair<String, Double>>()

    private suspend fun measure(name: String, samples: Int = 7, action: suspend () -> Unit) {
        repeat(2) { action() }
        val times = List(samples) {
            val start = System.nanoTime()
            action()
            (System.nanoTime() - start) / 1e6
        }.sorted()
        println(String.format(Locale.ROOT, "AUDIT SDK %d words %s median %.3f ms (n=%d, max %.3f)",
            Build.VERSION.SDK_INT, name, times[samples / 2], samples, times.last()))
        measured += name to times[samples / 2]
    }

    @Test fun tenThousandFinds() = runBlocking {
        val helper = NullBlockDatabase(context, "wordperf.db")
        val repo = WordTelemetryRepository(helper)
        val random = Random(2026)
        val games = mutableListOf<WordEngine>()
        val byRun = linkedMapOf<String, MutableList<WordFindRecord>>()
        var count = 0
        while (count < 10_000) {
            val n = games.size
            val mode = WordMode.entries[n % 5]
            val day = today.minusDays((n % 60).toLong())
            val at = day.atTime(n % 24, 5).atZone(zone).toInstant().toEpochMilli()
            val game = WordEngine((if (mode == WordMode.DAILY) WordRunInfo.daily(day) else WordRunInfo(mode, n.toLong(), WordCategory.entries[n % 7]))
                .copy(runId = "fixture-$n", startedAtMs = at))
            val mine = byRun.getOrPut(game.info.runId) { mutableListOf() }
            repo.checkpoint(game, at)
            while (!game.isOver) {
                // Slow enough to run out of time now and then.
                if (mode == WordMode.BLITZ) game.advanceActiveTime(random.nextLong(9_000))
                if (game.words == 60 || count == 10_000 || random.nextInt(200) == 0) {
                    game.forfeit()
                } else if (step(game, random)) {
                    count++
                    val drag = random.nextLong(80, 900)
                    repo.recordFind(game, drag, at + game.activePlayMs)
                    mine += WordFindRecord.capture(game, drag, at + game.activePlayMs)
                }
            }
            repo.checkpoint(game, at + game.activePlayMs + 10)
            games += game
        }
        repo.flush()
        val finds = byRun.values.flatten()
        assertEquals(10_000, finds.size)
        assertEquals(WordEndReason.entries.toSet(), games.map { it.endReason }.toSet())

        // Every figure, recomputed from the live objects.
        suspend fun check(f: WordStatsFilter, chosen: List<WordEngine>) {
            val totals = chosen.map { it.snapshot().totals }
            val own = chosen.flatMap { byRun.getValue(it.info.runId) }
            val stats = repo.overview(f)
            assertEquals(chosen.size.toLong(), stats.totalRuns)
            assertEquals(own.size.toLong(), stats.words)
            assertEquals(totals.maxOf { it.score }, stats.highScore)
            assertEquals(totals.map { it.score }.average(), stats.avgScore, 1e-6)
            val scores = totals.map { it.score }.sorted()
            assertEquals((scores[(scores.size - 1) / 2] + scores[scores.size / 2]) / 2.0, stats.medianScore, .0)
            assertEquals(totals.sumOf { it.activePlayMs }, stats.activePlayMs)
            assertEquals(totals.sumOf { it.waves.toLong() }, stats.waves)
            assertEquals(totals.sumOf { it.falseSwipes.toLong() }, stats.falseSwipes)
            assertEquals(totals.sumOf { it.hints.toLong() }, stats.hintsUsed)
            assertEquals(totals.sumOf { it.bonusCells.toLong() }, stats.bonusCells)
            assertEquals(totals.maxOf { it.maxStreak }, stats.bestStreak)
            assertEquals(own.size * 60_000.0 / totals.sumOf { it.activePlayMs }, stats.wordsPerMinute, 1e-9)
            assertEquals(own.size * 100.0 / (own.size + totals.sumOf { it.falseSwipes }), stats.accuracy, 1e-9)
            val times = own.map { it.timing.thinkMs }.sorted()
            assertEquals(times.average(), stats.avgFindMs, 1e-6)
            assertEquals((times[(times.size - 1) / 2] + times[times.size / 2]) / 2.0, stats.medianFindMs, .0)
            assertEquals(times[(95 * times.size - 1) / 100], stats.p95FindMs)

            for (stat in repo.directions(f)) {
                val here = own.filter { it.direction == stat.direction }
                val alone = here.filter { !it.hintAssisted }
                assertEquals(here.size.toLong(), stat.found)
                assertEquals(here.size * 100.0 / own.size, stat.sharePct, 1e-9)
                assertEquals(here.count { it.reversedSwipe }.toLong(), stat.reversedSwipes)
                assertEquals((here.size - alone.size).toLong(), stat.hintAssisted)
                assertEquals(alone.map { it.timing.thinkMs }.average(), stat.avgFindMs, 1e-6)
                assertEquals(alone.map { it.timing.thinkMs }.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 }, stat.medianFindMs, .0)
                assertEquals(alone.sumOf { it.word.length } * 1000.0 / alone.sumOf { it.timing.thinkMs }, stat.avgCharsPerSec, 1e-9)
            }
            val mastery = repo.lengthsAndCategories(f)
            for (stat in mastery.lengths) {
                val here = own.filter { it.word.length == stat.length }
                val alone = here.filter { !it.hintAssisted }
                assertEquals(here.size.toLong(), stat.found)
                if (alone.isEmpty()) assertEquals(0.0, stat.avgFindMs, .0) else {
                    assertEquals(alone.map { it.timing.thinkMs }.average(), stat.avgFindMs, 1e-6)
                    assertEquals(alone.sumOf { it.word.length } * 1000.0 / alone.sumOf { it.timing.thinkMs }, stat.avgCharsPerSec, 1e-9)
                }
            }
            for (stat in mastery.categories) {
                val here = own.filter { it.category == stat.category }
                assertEquals(here.size.toLong(), stat.found)
                if (here.isEmpty()) continue
                assertEquals(here.size * 100.0 / (here.size + here.sumOf { it.timing.hesitationSwitches }), stat.accuracy, 1e-9)
                assertEquals(here.count { it.hintAssisted } * 100.0 / here.size, stat.hintSharePct, 1e-9)
            }
            assertEquals(chosen.sortedWith(compareBy({ it.info.startedAtMs }, { it.info.runId })).map { it.info.runId to it.score },
                repo.trend(f).map { it.runId to it.score })
            assertEquals(chosen.groupingBy { it.score / 1000 * 1000 }.eachCount().toSortedMap().map { (from, n) -> HistogramBucket(from, from + 1000, n.toLong()) },
                repo.histogram(f))
            val hours = repo.hours(f)
            for (hour in 0..23) {
                assertEquals(chosen.count { f.hour(it.info.startedAtMs) == hour }.toLong(), hours[hour].runs)
                assertEquals(own.count { f.hour(it.timing.timestampMs) == hour }.toLong(), hours[hour].moves)
            }
        }
        check(filter, games)
        for (mode in WordMode.entries) check(filter.copy(mode = WordModeFilter.valueOf(mode.name)), games.filter { it.info.mode == mode })
        for (category in WordCategory.entries) check(filter.copy(category = WordCategoryFilter.valueOf(category.name)), games.filter { it.info.category == category })
        check(filter.copy(window = TimeWindow.DAYS_7), games.filterIndexed { n, _ -> n % 60 < 7 })
        check(filter.copy(mode = WordModeFilter.CIPHER, category = WordCategoryFilter.MIXED, window = TimeWindow.DAYS_30),
            games.filterIndexed { n, it -> n % 60 < 30 && it.info.mode == WordMode.CIPHER && it.info.category == WordCategory.MIXED })
        for (id in listOf("fixture-2", "fixture-3", "fixture-4")) assertEquals(byRun[id], repo.postMortem(id)!!.finds)
        assertEquals(games.sortedWith(compareByDescending<WordEngine> { it.info.startedAtMs }.thenByDescending { it.info.runId }).map { it.info.runId }.subList(20, 50),
            repo.runs(filter, 30, 20).map { it.runId })

        measure("overview") { repo.overview(filter) }
        measure("trend") { repo.trend(filter) }
        measure("histogram") { repo.histogram(filter) }
        measure("hours") { repo.hours(filter) }
        measure("directions") { repo.directions(filter) }
        measure("lengthsAndCategories") { repo.lengthsAndCategories(filter) }
        measure("runs") { repo.runs(filter) }
        measure("postMortem") { repo.postMortem("fixture-2") }
        measure("bestScore") { repo.bestScore(WordMode.ZEN) }
        measure("pace") { repo.pace("fixture-2") }
        measure("resume") { repo.resume(WordMode.ZEN) }
        val narrow = filter.copy(mode = WordModeFilter.ZEN, category = WordCategoryFilter.NATURE, window = TimeWindow.DAYS_30)
        measure("overview, narrow filter") { repo.overview(narrow) }
        measure("directions, narrow filter") { repo.directions(narrow) }
        for ((name, ms) in measured) assertTrue("$name took $ms ms", ms < 30)

        fun plan(sql: String, vararg args: String) = helper.readableDatabase.rawQuery("EXPLAIN QUERY PLAN $sql", args).use {
            List(it.count) { _ -> it.moveToNext(); it.getString(3) }.joinToString()
        }
        val history = "SELECT run_id,started_at_ms,final_score FROM word_runs r WHERE r.is_completed=1"
        val all = plan("$history AND r.completion_index<=? ORDER BY started_at_ms,run_id", "9")
        assertTrue(all, "COVERING INDEX word_runs_time" in all && "TEMP B-TREE" !in all)
        val one = plan("$history AND r.mode=? AND r.completion_index<=? ORDER BY started_at_ms,run_id", "ZEN", "9")
        assertTrue(one, "COVERING INDEX word_runs_mode_time" in one && "TEMP B-TREE" !in one)

        val json = StringWriter()
        val csv = StringWriter()
        measure("JSON", 1) { json.buffer.setLength(0); repo.exporter.json(json, filter) }
        measure("CSV", 1) { csv.buffer.setLength(0); repo.exporter.csv(csv, filter) }
        val data = JSONArray(json.toString())
        assertEquals(games.size, data.length())
        val order = games.sortedWith(compareBy({ it.info.startedAtMs }, { it.info.runId }))
        for ((i, game) in order.withIndex()) {
            val run = data.getJSONObject(i)
            assertEquals(game.info.runId, run.getString("run_id"))
            assertEquals(game.score, run.getLong("final_score"))
            assertEquals(encoded(game), run.getString("end_snapshot"))
            val moves = run.getJSONArray("moves")
            assertEquals(byRun.getValue(game.info.runId).map { it.word to it.points },
                List(moves.length()) { moves.getJSONObject(it).let { m -> m.getString("word") to m.getLong("points_earned") } })
        }
        val empty = byRun.count { it.value.isEmpty() }
        val lines = csv.toString().trimEnd().split("\r\n")
        assertEquals(10_000 + empty + 1, lines.size)
        assertEquals(helper.readableDatabase.columns("word_runs").map { "\"runs.$it\"" } + helper.readableDatabase.columns("word_finds").map { "\"moves.$it\"" },
            lines[0].split(","))
        println("AUDIT words JSON CRC32 ${crc(json.toString())} CSV CRC32 ${crc(csv.toString())}, ${games.size} runs")
        assertEquals(JSON_CRC to CSV_CRC, crc(json.toString()) to crc(csv.toString()))
        repo.close()
    }

    private companion object {
        // Frozen output of this deterministic history: rules, telemetry and export format in one figure.
        const val JSON_CRC = 104396244L
        const val CSV_CRC = 467742670L
    }
}
