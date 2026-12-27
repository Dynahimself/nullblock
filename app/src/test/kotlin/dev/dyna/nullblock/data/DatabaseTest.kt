package dev.dyna.nullblock.data

import android.content.Context
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.flux.Ability
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.time.*

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class DatabaseTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Toronto")
    private val today = LocalDate.of(2026, 11, 1)

    @Test fun settingsPersistAndUnknownValuesFallBack() {
        val settings = SettingsRepository(context)
        settings.update { AppSettings(AppTheme.NORD_SLATE, BlockStyle.MINIMAL_FLAT, FxIntensity.REDUCED,
            HapticLevel.OFF, AudioVolume.HIGH, ThumbLift.LOW, GhostPreview.FOOTPRINT,
            LiveHudMode.NERD, TrayLayout.COMPACT) }
        assertEquals(settings.settings.value, SettingsRepository(context).settings.value)
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("hud", "FUTURE").apply()
        assertEquals(LiveHudMode.MINIMAL, SettingsRepository(context).settings.value.liveHud)
    }

    @Test fun processDeathResumeAndModeSeparation() = runBlocking {
        val db = NullBlockDatabase(context, "resume.db")
        val repo = TelemetryRepository(db)
        val games = listOf(RunInfo.daily(today), RunInfo(GameMode.FLUX, -1), RunInfo(GameMode.PURE, Long.MIN_VALUE))
            .map(::GameEngine)
        for (g in games) {
            repo.checkpoint(g)
            repeat(4) {
                check(play(g))
                g.advanceActiveTime(210)
                repo.recordMove(g, MoveTiming(150, 60, 1))
            }
        }
        repo.flush()
        assertTrue(db.readableDatabase.isWriteAheadLoggingEnabled)
        assertEquals(0L, repo.overview().totalRuns)
        repo.close()
        val reopened = TelemetryRepository(NullBlockDatabase(context, "resume.db"))
        for (g in games) {
            val restored = reopened.resume(g.info.mode)!!
            assertEquals(SnapshotCodec.encode(g.snapshot()), SnapshotCodec.encode(restored.snapshot()))
            assertTrue(play(g))
            assertTrue(play(restored))
            assertEquals(SnapshotCodec.encode(g.snapshot()), SnapshotCodec.encode(restored.snapshot()))
        }
        reopened.close()
    }

    @Test fun midTransactionFailureKeepsPreviousCheckpoint() = runBlocking {
        val helper = NullBlockDatabase(context, "rollback.db")
        val repo = TelemetryRepository(helper)
        val game = GameEngine(RunInfo(GameMode.PURE, 10))
        repo.checkpoint(game).await()
        val initial = SnapshotCodec.encode(game.snapshot())
        helper.writableDatabase.execSQL("""CREATE TRIGGER fail_checkpoint BEFORE INSERT ON saved_sessions
            BEGIN SELECT RAISE(ABORT, 'test rollback'); END""")
        check(play(game))
        val receipt = repo.recordMove(game, MoveTiming(100, 0, 0))
        val failure = runCatching { receipt.await() }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("test rollback"))
        repo.close()

        val reopened = NullBlockDatabase(context, "rollback.db")
        val after = TelemetryRepository(reopened)
        assertEquals(initial, SnapshotCodec.encode(after.resume(GameMode.PURE)!!.snapshot()))
        reopened.readableDatabase.rawQuery("SELECT count(*) FROM moves", null).use {
            check(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        reopened.readableDatabase.rawQuery("SELECT total_moves FROM runs", null).use {
            check(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        after.close()
    }

    @Test fun concurrentCompletionIsInvisibleToPinnedRead() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "snapshot.db"))
        val g = GameEngine(RunInfo(GameMode.PURE, 8))
        repo.checkpoint(g).await()
        val pinned = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        withTimeout(10000) {
            val query = async(Dispatchers.IO) {
                repo.read(StatsFilter()) { filter ->
                    pinned.complete(Unit)
                    runBlocking { withTimeout(8000) { done.await() } }
                    rawQuery("SELECT count(*) FROM runs r WHERE ${filter.where}", filter.args).use {
                        check(it.moveToFirst())
                        it.getLong(0)
                    }
                }
            }
            pinned.await()
            while (g.death == null) {
                check(play(g))
                repo.recordMove(g, MoveTiming(1, 1, 0))
            }
            repo.flush()
            done.complete(Unit)
            assertEquals(0L, query.await())
            assertEquals(1L, repo.overview().totalRuns)
        }
        repo.close()
    }

    @Test fun aRunIsStoredWithTheRulesItWasDealtUnder() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "dealing.db"))
        for (dealing in BlockDealing.entries) {
            val game = GameEngine(RunInfo(GameMode.PURE, 8, dealing = dealing))
            check(play(game))
            repo.recordMove(game, MoveTiming(1, 1, 0)).await()
            assertEquals(dealing, repo.resume(GameMode.PURE)!!.info.dealing)
            game.forfeit()
            repo.checkpoint(game).await()
            val post = repo.postMortem(game.info.runId)!!
            assertEquals(dealing, SeedCode.dealing(post.summary.seedCode))
            assertEquals(game.info, post.finalState.info)
            val stored = repo.read {
                rawQuery("SELECT rules_version,seed_code,seed_long FROM runs WHERE run_id=?", arrayOf(game.info.runId)).use {
                    it.moveToFirst()
                    Triple(it.getInt(0), it.getString(1), it.getLong(2))
                }
            }
            assertEquals(if (dealing == BlockDealing.WEIGHTED) Triple(2, "NW-0000-0000-0000-0008", 8L) else Triple(1, "NB-0000-0000-0000-0008", 8L), stored)
        }
        assertEquals("one history", 2L, repo.overview().totalRuns)
        repo.close()
    }

    @Test fun repeatedDeathCheckpointsPreserveHistoryAndNextSession() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "completed.db"))
        val game = GameEngine(RunInfo(GameMode.PURE, 8))
        while (game.death == null) {
            check(play(game))
            repo.recordMove(game, MoveTiming(10, 5, 0, 1000L + game.moves))
        }
        repeat(2) { repo.checkpoint(game, 2000L + it).await() }
        assertNull(repo.resume(GameMode.PURE))
        val next = GameEngine(RunInfo(GameMode.PURE, 9))
        repo.checkpoint(next)
        check(play(next))
        repo.recordMove(next, MoveTiming(1, 2, 0))
        repo.checkpoint(game).await()
        assertEquals(SnapshotCodec.encode(next.snapshot()),
            SnapshotCodec.encode(repo.resume(GameMode.PURE)!!.snapshot()))
        val post = repo.postMortem(game.info.runId)!!
        assertEquals(1000L + game.moves, post.summary.endedAtMs)
        assertEquals(game.moves, post.moves.size)
        assertEquals(1L, repo.overview().totalRuns)
        assertEquals(game.moves.toLong(), repo.overview().moves)
        val export = StringWriter()
        repo.exporter.json(export)
        assertEquals(1, JSONArray(export.toString()).length())
        repo.close()
    }

    private fun checkerboard(seed: Long): GameSnapshot {
        val initial = GameEngine(RunInfo(GameMode.FLUX, seed)).snapshot()
        // Checkerboard with bit 63 occupied. Only the dot can be placed.
        for (i in 0..63) {
            if ((i / 8 + i % 8) % 2 == 0) initial.board.setCell(i, 0, SpecialTileType.NONE, 0)
        }
        return initial
    }

    @Test fun rescueResumesAndRepeatedAbilityDeathOrForfeitClearsSession() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "rescue.db"))
        val tray = listOf(null, TrayPiece(PieceCatalog["SQUARE_2x2"]), null)
        for (forfeit in listOf(false, true)) {
            val game = GameEngine.restore(checkerboard(0).copy(charge = 50, tray = tray))
            assertTrue(game.isSurgeRescueRequired)
            repo.checkpoint(game).await()
            val loaded = repo.resume(GameMode.FLUX)!!
            assertTrue(loaded.isSurgeRescueRequired)
            assertEquals(game.info, loaded.info)
            loaded.advanceActiveTime(420)
            if (forfeit) loaded.forfeit() else assertTrue(loaded.reroll())
            val death = checkNotNull(loaded.death)
            repo.checkpoint(loaded, 600).await()
            assertNull(repo.resume(GameMode.FLUX))
            repeat(2) { repo.checkpoint(loaded, 700L + it).await() }
            assertNull(repo.resume(GameMode.FLUX))
            val post = repo.postMortem(game.info.runId)!!
            assertEquals(600L, post.summary.endedAtMs)
            assertEquals(420L, post.summary.activePlayMs)
            assertEquals(death.pieceId, post.summary.deathPieceId)
            assertEquals(death, GameEngine.restore(post.finalState).death)
            assertTrue(post.moves.isEmpty())
        }
        assertEquals(2L, repo.overview().totalRuns)
        repo.close()
    }

    @Test fun completedRunRejectsWrongMoveCountAndLateMove() = runBlocking {
        for (lateMove in listOf(false, true)) {
            val repo = TelemetryRepository(NullBlockDatabase(context, "late-$lateMove.db"))
            val game = GameEngine(RunInfo(GameMode.PURE, 1))
            val stale = GameEngine.restore(game.snapshot())
            check(play(game))
            repo.recordMove(game, MoveTiming(1, 2, 0)).await()
            game.forfeit()
            repo.checkpoint(game).await()
            check(play(stale))
            check(play(stale))
            stale.forfeit()
            val receipt = if (lateMove) repo.recordMove(stale, MoveTiming(2, 1, 0)) else repo.checkpoint(stale)
            val failure = runCatching { receipt.await() }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message.orEmpty().contains("out-of-order"))
            repo.close()
        }
    }

    @Test fun abilityAndSignedDeathBoardSurviveResume() = runBlocking {
        val repo = TelemetryRepository(NullBlockDatabase(context, "ability.db"))
        val initial = checkerboard(-83)
        val slots = listOf(TrayPiece(PieceCatalog["DOT_1x1"]),
            TrayPiece(PieceCatalog["L_3x2_A"], SpecialTileType.ARMOR, 1), null)
        val game = GameEngine.restore(initial.copy(charge = 35, tray = slots))
        assertTrue(game.rotate(1))
        repo.checkpoint(game)
        val loaded = repo.resume(GameMode.FLUX)!!
        assertEquals(0, loaded.charge)
        assertTrue(loaded.place(0, 0, 1))
        assertNotNull(loaded.death)
        repo.recordMove(loaded, MoveTiming(250, 90, 3))
        val post = repo.postMortem(game.info.runId)!!
        assertEquals(listOf(Ability.ROTATE), post.moves.single().abilities)
        assertEquals(1, post.finalState.totals.abilities)
        assertEquals(loaded.death, GameEngine.restore(post.finalState).death)
        val buf = StringWriter()
        repo.exporter.json(buf)
        val row = JSONArray(buf.toString()).getJSONObject(0)
        assertTrue(row.getLong("death_board_bitmask") < 0)
        assertEquals(loaded.board.mask.bits, row.getLong("death_board_bitmask").toULong())
        repo.close()
    }

    @Test fun realGamesQueriesAndStreamingExports() = runBlocking {
        val helper = NullBlockDatabase(context, "history.db")
        val repo = TelemetryRepository(helper)
        val filter = StatsFilter(zone = zone, today = today)
        assertTrue(repo.runs(filter).isEmpty())
        assertEquals(0.0, repo.overview(filter).medianThinkMs, .0)
        val games = mutableListOf<GameEngine>()
        val timings = mutableListOf<Long>()
        val expectedCells = IntArray(64)
        val expectedRows = IntArray(8)
        val expectedCols = IntArray(8)
        var missed = 0
        repeat(12) { n ->
            val daysAgo = if (n == 11) 35 else n
            val date = today.minusDays(daysAgo.toLong())
            val at = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            val info = when (n % 3) {
                0 -> RunInfo(GameMode.PURE, Long.MIN_VALUE + n, runId = "run,\"$n\"", startedAtMs = at)
                1 -> RunInfo.daily(date).copy(startedAtMs = at)
                else -> RunInfo(GameMode.FLUX, n.toLong(), startedAtMs = at)
            }
            val g = GameEngine(info)
            games += g
            repo.checkpoint(g, at)
            while (g.death == null) {
                check(g.moves < 500)
                g.advanceActiveTime(300)
                check(play(g))
                val m = g.lastMove
                for (i in 0 until m.piece.def.cellCount) {
                    expectedCells[m.row * 8 + m.col + m.piece.def.offset(i)]++
                }
                for (i in 0..7) {
                    if (m.lines.rows and (1 shl i) != 0) expectedRows[i]++
                    if (m.lines.cols and (1 shl i) != 0) expectedCols[i]++
                }
                if (m.metrics.missedClear) missed++
                val think = 3L * g.moves + n
                timings += think
                repo.recordMove(g, MoveTiming(think, 60, 2, at + g.moves * 300L))
                // This placement-only player declines Surge when the tray is blocked.
                if (g.isSurgeRescueRequired) {
                    g.forfeit()
                    repo.checkpoint(g, at + g.moves * 300L)
                }
            }
        }
        repo.flush()
        for (mode in GameMode.entries) assertNull(repo.resume(mode))
        val stats = repo.overview(filter)
        assertEquals(12L, stats.totalRuns)
        assertEquals(games.maxOf { it.score }, stats.highScore)
        assertEquals(games.sumOf { it.activePlayMs }, stats.activePlayMs)
        assertEquals(timings.size.toLong(), stats.moves)
        assertEquals(games.map { it.score }.sorted().subList(5, 7).average(), stats.medianScore, .0)
        assertEquals(100.0 * missed / timings.size, stats.missedClearRate, 1e-6)
        assertEquals(2.0, stats.avgHesitationSwitches, .0)
        timings.sort()
        assertEquals(timings.average(), stats.avgThinkMs, 1e-6)
        assertEquals(timings[(timings.size * 95 - 1) / 100], stats.p95ThinkMs)
        assertEquals((timings[(timings.size - 1) / 2] + timings[timings.size / 2]) / 2.0, stats.medianThinkMs, .0)
        for (mode in ModeFilter.entries.drop(1)) {
            val played = if (mode == ModeFilter.ZEN || mode == ModeFilter.BLITZ) 0L else 4L
            assertEquals(played, repo.overview(filter.copy(mode = mode)).totalRuns)
        }
        assertEquals(1L, repo.overview(filter.copy(window = TimeWindow.TODAY)).totalRuns)
        assertEquals(7L, repo.overview(filter.copy(window = TimeWindow.DAYS_7)).totalRuns)
        assertEquals(11L, repo.overview(filter.copy(window = TimeWindow.DAYS_30)).totalRuns)
        val trend = repo.trend(filter)
        assertEquals(games.reversed().map { it.score }, trend.map { it.score })
        assertEquals(games.take(10).map { it.score }.average(), trend.last().rollingAvg, 1e-6)
        assertEquals(12L, repo.histogram(filter, 20).sumOf { it.count })
        val map = repo.heatmap(filter)
        assertArrayEquals(expectedCells, map.cells)
        assertArrayEquals(expectedRows, map.rowClears)
        assertArrayEquals(expectedCols, map.colClears)
        assertEquals(stats.lines.toInt(), expectedRows.sum() + expectedCols.sum())
        val hours = repo.hours(filter)
        assertEquals(24, hours.size)
        assertEquals(12L, hours[12].runs)
        assertEquals(stats.moves, hours[12].moves)
        assertEquals(1, repo.depthCurve(filter).first().first)
        assertEquals(10, repo.depthCurve(filter).first().last)
        val mastery = repo.mastery(filter)
        assertEquals(12L, mastery.sumOf { it.killerCount })
        assertEquals(games.sumOf { it.snapshot().generator.draws }, mastery.sumOf { it.draws })
        assertEquals(stats.moves, mastery.sumOf { it.placements })
        assertEquals(games[3].info.runId, repo.runs(filter, 2, 3).first().runId)
        assertNull(repo.postMortem("missing"))
        for (g in games) {
            val post = repo.postMortem(g.info.runId)!!
            assertEquals(g.info.seed, SeedCode.decode(post.summary.seedCode))
            assertEquals(g.moves, post.moves.size)
            assertEquals(g.score, post.moves.last().scoreAfter)
            assertEquals(g.lastMove.metrics, post.moves.last().metrics)
            assertEquals(g.death, GameEngine.restore(post.finalState).death)
        }

        val json = ByteArrayOutputStream()
        repo.exporter.json(json, filter)
        val data = JSONArray(json.toString("UTF-8"))
        assertEquals(12, data.length())
        val last = data.getJSONObject(11)
        assertEquals(Long.MIN_VALUE, last.getLong("seed_long"))
        assertEquals(games.first().board.mask.bits.toLong(), last.getLong("death_board_bitmask"))
        assertEquals(games.first().moves, last.getJSONArray("moves").length())
        val csv = StringWriter()
        repo.exporter.csv(csv, filter.copy(window = TimeWindow.TODAY))
        val rows = csv.toString().trim().split("\r\n")
        assertEquals(games.first().moves + 1, rows.size)
        assertTrue(rows.first().contains("\"moves.move_index\""))
        assertTrue(rows[1].contains("\"run,\"\"0\"\"\""))
        repo.close()
    }

    @Test fun resetAllStatsIsAtomicAndRecordingContinues() = runBlocking {
        val helper = NullBlockDatabase(context, "reset.db")
        val repo = TelemetryRepository(helper)
        fun count(table: String) = helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
            it.moveToFirst()
            it.getInt(0)
        }
        suspend fun fill(seed: Long) {
            val done = GameEngine(RunInfo(GameMode.PURE, seed))
            repo.checkpoint(done)
            repeat(3) {
                check(play(done))
                repo.recordMove(done, MoveTiming(100, 50, 0))
            }
            done.forfeit()
            repo.checkpoint(done)
            val open = GameEngine(RunInfo(GameMode.FLUX, seed))
            repo.checkpoint(open)
            check(play(open))
            repo.recordMove(open, MoveTiming(100, 50, 0)).await()
        }
        fill(1)
        assertEquals(listOf(1, 4, 2), listOf("saved_sessions", "moves", "runs").map(::count))

        // A failure on the last table must bring the first two back.
        helper.writableDatabase.execSQL("CREATE TRIGGER keep_runs BEFORE DELETE ON runs BEGIN SELECT RAISE(ABORT, 'test rollback'); END")
        assertNotNull(runCatching { repo.resetAllStats() }.exceptionOrNull())
        assertEquals(listOf(1, 4, 2), listOf("saved_sessions", "moves", "runs").map(::count))
        repo.close()

        val reopened = TelemetryRepository(NullBlockDatabase(context, "reset.db").also {
            it.writableDatabase.execSQL("DROP TRIGGER keep_runs")
        })
        reopened.resetAllStats()
        assertEquals(0L, reopened.overview().totalRuns)
        assertTrue(reopened.runs().isEmpty())
        assertNull(reopened.resume(GameMode.FLUX))
        val next = GameEngine(RunInfo(GameMode.PURE, 9))
        reopened.checkpoint(next)
        check(play(next))
        reopened.recordMove(next, MoveTiming(100, 50, 0))
        next.forfeit()
        reopened.checkpoint(next).await()
        assertEquals(1L, reopened.overview().totalRuns)
        assertEquals(next.score, reopened.bestScore(GameMode.PURE))
        reopened.close()
    }
}
