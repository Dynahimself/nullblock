package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.SnapshotCodec
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.telemetry.RunPostMortem
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.game.Targeting
import dev.dyna.nullblock.ui.game.formatSeed
import dev.dyna.nullblock.ui.game.parseSeed
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** The live session without any UI, on a hand-cranked clock. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class SessionTest : GraphTest() {
    private var now = 5_000L
    private val feedback = RecordingFeedback()
    private val bot = Bot(3, 1.0)

    private fun graph(name: String) = testGraph(name, feedback) { now }.apply {
        session.setResumed(true)
        session.start()
        settle()
    }

    private fun AppGraph.settle() = pumpUntil("the session") { session.engine != null && !session.busy }

    private fun AppGraph.move(thinkMs: Long = 900, dragMs: Long = 300, switches: Int = 0) {
        val (slot, at) = bot.choose(session.engine!!)!!
        now += thinkMs
        assertNotNull(session.grab(slot))
        now += dragMs
        assertTrue(session.drop(slot, at / 8, at % 8, switches))
    }

    private fun AppGraph.finish(): RunPostMortem {
        val id = session.engine!!.info.runId
        session.forfeit()
        return runBlocking {
            telemetry.flush()
            telemetry.postMortem(id)!!
        }
    }

    @Test fun onlyForegroundPlayCountsAsThinkingOrActiveTime() {
        val g = graph("timing")
        g.move(1000, 400, 2)
        now += 500
        g.session.setVisible(false)
        now += 60_000
        g.session.setVisible(true)
        g.move(700, 100)
        now += 50
        g.session.setResumed(false)
        now += 3_600_000
        g.session.setResumed(true)
        now += 25
        val run = g.finish()
        assertEquals(listOf(1000L, 700L), run.moves.map { it.timing.thinkMs })
        assertEquals(listOf(400L, 100L), run.moves.map { it.timing.dragMs })
        assertEquals(listOf(2, 0), run.moves.map { it.timing.hesitationSwitches })
        assertEquals(1000L + 400 + 500 + 700 + 100 + 50 + 25, run.summary.activePlayMs)
        assertEquals(850.0, g.session.report!!.avgThinkMs, 0.0)
        assertNull(g.session.notice)
    }

    @Test fun eachModeKeepsItsOwnBoard() {
        val g = graph("modes")
        val boards = GameMode.entries.map { mode ->
            g.session.switchMode(mode)
            g.settle()
            assertEquals(mode, g.session.engine!!.info.mode)
            repeat(3 + mode.ordinal) { g.move() }
            SnapshotCodec.encode(g.session.engine!!.snapshot())
        }
        for ((mode, board) in GameMode.entries.zip(boards)) {
            g.session.switchMode(mode)
            g.settle()
            assertEquals(board, SnapshotCodec.encode(g.session.engine!!.snapshot()))
            assertEquals("pace is restored", 900.0, g.session.hud.avgThinkMs, 0.0)
        }
        assertEquals(GameMode.entries.last(), ModeMemory(RuntimeEnvironment.getApplication()).mode)
        assertEquals(0L, runBlocking { g.telemetry.overview().totalRuns })
    }

    @Test fun restartingLogsTheUnfinishedRunAndReplayDealsTheSamePieces() {
        val g = graph("replay")
        val first = g.session.engine!!
        val deal = (0..2).map { first.piece(it) }
        repeat(4) { g.move() }
        g.session.replay(first.info)
        g.settle()
        val again = g.session.engine!!
        assertNotEquals(first.info.runId, again.info.runId)
        assertEquals(first.info.seed, again.info.seed)
        assertEquals(deal, (0..2).map { again.piece(it) })
        assertEquals(0, again.moves)
        assertEquals("best counts the abandoned run", first.score, g.session.best)
        assertEquals(1L, runBlocking { g.telemetry.flush(); g.telemetry.overview().totalRuns })

        // Nothing was played, so there is nothing to log.
        g.session.playAgain()
        g.settle()
        assertEquals(1L, runBlocking { g.telemetry.flush(); g.telemetry.overview().totalRuns })
        assertNull(g.session.notice)
    }

    @Test fun theDealingSettingGovernsTheNextRunOnly() {
        val g = graph("dealing")
        fun run() = g.session.engine!!
        fun deal() = (0..2).map { run().piece(it) }
        assertEquals(BlockDealing.WEIGHTED, run().info.dealing)
        val weighted = run().info
        val opening = deal()
        g.move()
        val board = SnapshotCodec.encode(run().snapshot())
        g.settings.update { it.copy(dealing = BlockDealing.RANDOM) }
        assertEquals("the board in play is not touched", board, SnapshotCodec.encode(run().snapshot()))
        g.session.switchMode(GameMode.ZEN)
        g.settle()
        assertEquals("a mode opened for the first time follows the setting", BlockDealing.RANDOM, run().info.dealing)
        g.session.switchMode(GameMode.PURE)
        g.settle()
        assertEquals("and a saved one keeps its deal", board, SnapshotCodec.encode(run().snapshot()))
        g.session.playAgain()
        g.settle()
        assertEquals(BlockDealing.RANDOM, run().info.dealing)
        // A replay is the same challenge, whatever the setting says now.
        val logged = runBlocking { g.telemetry.flush(); g.telemetry.runs().single() }
        assertEquals(weighted.seedCode, logged.seedCode)
        for (replay in listOf({ g.session.replay(logged) }, { g.session.replay(weighted) })) {
            replay()
            g.settle()
            assertEquals(weighted.seedCode, run().info.seedCode)
            assertEquals(opening, deal())
        }
        for (dealing in BlockDealing.entries) {
            g.settings.update { it.copy(dealing = dealing) }
            assertEquals(dealing, g.session.fresh(GameMode.BLITZ).dealing)
            assertEquals("one Daily for everyone", RunInfo.daily(java.time.LocalDate.now()).seedCode, g.session.fresh(GameMode.PURE_DAILY).seedCode)
        }
        assertNull(g.session.notice)
    }

    @Test fun aRunFromBeforeTheUpdateIsFinishedUnderItsOwnRules() {
        val golden = javaClass.getResource("/block-ruleset-1.txt")!!.readText().lines()
        val g = testGraph("upgrade", feedback) { now }
        val old = golden.filter { it.startsWith("SAVE ") }.map { it.drop(5) }.first { "\"PURE\"" in it }
        val later = golden.filter { it.startsWith("LATER ") }.map { it.drop(6) }.first { "\"PURE\"" in it }
        val saved = SnapshotCodec.decode(old)
        val game = GameEngine(saved.info)
        g.telemetry.checkpoint(game)
        repeat(saved.totals.moves) {
            game.advanceActiveTime(400)
            check(play(game))
            g.telemetry.recordMove(game, MoveTiming(300, 100, 0))
        }
        // The very text v4.0.1 wrote. Android orders JSON keys its own way, so what follows compares the content.
        runBlocking { g.telemetry.read { execSQL("UPDATE saved_sessions SET snapshot_json=? WHERE mode='PURE'", arrayOf(old)) } }
        fun content(json: String) = SnapshotCodec.encode(SnapshotCodec.decode(json))
        g.session.start()
        g.settle()
        val run = g.session.engine!!
        assertEquals(content(old), SnapshotCodec.encode(run.snapshot()))
        repeat(40) { if (run.death == null) play(run) }
        assertEquals(content(later), SnapshotCodec.encode(run.snapshot()))
        g.session.playAgain()
        g.settle()
        assertEquals(BlockDealing.WEIGHTED, g.session.engine!!.info.dealing)
    }

    @Test fun resettingStatsLeavesAPlayableRecordingSession() {
        val g = graph("reset")
        repeat(3) { g.move() }
        g.finish()
        assertTrue(g.session.report!!.newBest)
        var result: Boolean? = null
        g.session.resetAll { result = it }
        pumpUntil("the reset") { result != null }
        g.settle()
        assertEquals(true, result)
        assertNull(g.session.report)
        assertEquals(0L, g.session.best)
        assertEquals(0L, runBlocking { g.telemetry.overview().totalRuns })
        repeat(2) { g.move() }
        assertEquals(2, g.finish().moves.size)
        assertNull(g.session.notice)
    }

    @Test fun surgeAbilitiesSpendChargeAndSurviveARestart() {
        val g = graph("surge")
        g.session.switchMode(GameMode.FLUX)
        g.settle()
        g.session.replay(RunInfo(GameMode.FLUX, seedOf(17)))
        g.settle()
        repeat(9) { g.move() }
        runBlocking { g.telemetry.flush() }
        rewriteSession(g, g.session.engine!!) { it.copy(charge = 100, tray = listOf(TrayPiece(PieceCatalog["LINE_1x4"]),
            TrayPiece(PieceCatalog["SQUARE_2x2"]), null)) }
        g.session.switchMode(GameMode.PURE)
        g.settle()
        // Leaving wrote the live board back, so plant the edited one again before returning.
        rewriteSession(g, GameEngine(RunInfo(GameMode.FLUX, 1))) { s ->
            runBlocking { g.telemetry.resume(GameMode.FLUX) }!!.snapshot().copy(charge = 100,
                tray = listOf(TrayPiece(PieceCatalog["LINE_1x4"]), TrayPiece(PieceCatalog["SQUARE_2x2"]), null))
        }
        g.session.switchMode(GameMode.FLUX)
        g.settle()
        val s = g.session
        assertEquals(100, s.hud.charge)

        s.aim(Targeting.ROTATE)
        assertEquals(Targeting.ROTATE, s.targeting)
        assertNull("aiming blocks drags", s.grab(0))
        s.rotate(1)
        assertEquals("a square has nothing to turn", 100, s.hud.charge)
        assertEquals(Haptic.DENIED, feedback.haptics.last())
        s.rotate(0)
        assertEquals("LINE_4x1", s.engine!!.piece(0)!!.def.id)
        assertEquals(65, s.hud.charge)
        assertEquals(Targeting.NONE, s.targeting)

        s.aim(Targeting.PURGE)
        s.aimPurge(Axis.COLUMN)
        assertEquals((0..7).maxOf { s.fill(Axis.COLUMN, it) }, s.fill(Axis.COLUMN, s.purgeIndex))
        val aimed = s.purgeIndex
        (0..7).firstOrNull { s.fill(Axis.COLUMN, it) == 0 }?.let(s::selectPurge)
        assertEquals("an empty line is not a target", aimed, s.purgeIndex)
        val boardBeforePurge = s.engine!!.board
        val survivingArmor = (0..7).count { r ->
            val i = r * 8 + aimed
            boardBeforePurge.special(i) == SpecialTileType.ARMOR && boardBeforePurge.armorHp(i).toInt() == 2
        }
        s.firePurge()
        assertEquals(survivingArmor, s.fill(Axis.COLUMN, aimed))
        assertTrue(s.hud.charge < 65)
        assertTrue(Sfx.ABILITY_USE in feedback.sounds)
        assertFalse(s.canReroll)
        val tray = (0..2).map { s.engine!!.piece(it) }
        s.reroll()
        assertEquals("not affordable, not granted", tray, (0..2).map { s.engine!!.piece(it) })

        val saved = SnapshotCodec.encode(s.engine!!.snapshot())
        runBlocking { g.telemetry.flush() }
        assertEquals(saved, SnapshotCodec.encode(runBlocking { g.telemetry.resume(GameMode.FLUX) }!!.snapshot()))
    }

    private fun AppGraph.blitz() {
        session.switchMode(GameMode.BLITZ)
        settle()
        repeat(2) { move() }
    }

    private fun AppGraph.assertTimedOutOnce(game: GameEngine) {
        assertEquals(DeathReason.TIME_UP, game.deathReason)
        assertEquals(game.score, session.report!!.score)
        assertEquals(1, this@SessionTest.feedback.sounds.count { it == Sfx.GAME_OVER })
        assertNull(session.grab(0))
        session.checkpoint()
        session.forfeit()
        val run = runBlocking {
            telemetry.flush()
            assertNull(telemetry.resume(GameMode.BLITZ))
            telemetry.runs().single()
        }
        assertEquals(DeathReason.TIME_UP, run.deathReason)
        assertEquals(2, run.moves)
        // The full bank plus all time won back, and not a millisecond of the overrun.
        val won = 90_000L - game.activePlayMs
        assertTrue("$won", won <= 0)
        assertEquals(game.activePlayMs, run.activePlayMs)
        assertNull(session.notice)
    }

    @Test fun blitzEndsWhenTheClockRunsOutDuringADrag() {
        val g = graph("blitzdrag")
        g.blitz()
        val game = g.session.engine!!
        val left = game.blitzRemainingMs
        now += left - 200
        val (slot, at) = bot.choose(game)!!
        val before = SnapshotCodec.encode(game.snapshot().copy(totals = RunTotals(), blitzRemainingMs = 0, completed = false))
        assertNotNull(g.session.grab(slot))
        now += 5_000
        assertFalse("too late", g.session.drop(slot, at / 8, at % 8, 0))
        val after = game.snapshot().copy(totals = RunTotals(), blitzRemainingMs = 0, completed = false)
        assertEquals("the board is as it was", before, SnapshotCodec.encode(after))
        g.assertTimedOutOnce(game)
    }

    @Test fun blitzClockStopsWhilePausedAndExpiresOnTheWayOut() {
        val g = graph("blitzpause")
        g.blitz()
        val game = g.session.engine!!
        now += 1_000
        g.session.setResumed(false)
        val left = game.blitzRemainingMs
        now += 3_600_000
        g.session.setResumed(true)
        now += left - 1
        g.session.setVisible(false)
        assertEquals("one tick to go", 1L, game.blitzRemainingMs)
        assertNull(g.session.report)
        g.session.setVisible(true)
        now += 60_000
        g.session.setResumed(false)
        g.assertTimedOutOnce(game)
    }

    @Test fun everyEndingReportsItsReason() {
        val g = graph("endings")
        g.move()
        g.session.forfeit()
        with(g.session.report!!) {
            assertEquals(DeathReason.FORFEIT, reason)
            assertNull(killer)
            assertEquals(0, zenReliefs)
        }

        g.session.replay(RunInfo(GameMode.PURE, 8))
        g.settle()
        val careless = Bot(1, .0)
        while (g.session.report == null) {
            val (slot, at) = careless.choose(g.session.engine!!)!!
            assertNotNull(g.session.grab(slot))
            assertTrue(g.session.drop(slot, at / 8, at % 8, 0))
        }
        with(g.session.report!!) {
            assertEquals(DeathReason.NO_SPACE, reason)
            assertEquals(g.session.engine!!.death!!.blocked.first(), killer)
        }

        g.session.replay(RunInfo(GameMode.ZEN, 8))
        g.settle()
        while (g.session.hud.zenReliefs == 0) {
            val (slot, at) = careless.choose(g.session.engine!!)!!
            assertNotNull(g.session.grab(slot))
            assertTrue(g.session.drop(slot, at / 8, at % 8, 0))
        }
        assertNull("Zen never ends by itself", g.session.report)
        g.session.forfeit()
        with(g.session.report!!) {
            assertEquals(DeathReason.FORFEIT, reason)
            assertEquals(1, zenReliefs)
            assertNull(killer)
        }
        assertNull(g.session.notice)
    }

    /** Plays the last move's effects through to the end, as the screen would, and returns how many fanfares are heard so far. */
    private fun AppGraph.hear(): Int = runBlocking {
        val clock = BroadcastFrameClock()
        val loop = launch(clock, start = CoroutineStart.UNDISPATCHED) { session.fx.run() }
        var nanos = 0L
        while (loop.isActive) {
            clock.sendFrame(nanos)
            nanos += 16_000_000
            yield()
        }
        assertEquals("at rest", -1f, session.fx.clockMs, 0f)
        assertFalse(clock.hasAwaiters)
        this@SessionTest.feedback.sounds.count { it == Sfx.NEW_BEST }
    }

    /** Moves until the run is ahead of its prior best. Every move before that must pass in silence. */
    private fun AppGraph.passBest(heard: Int) {
        while (session.hud.score <= session.priorBest) {
            assertFalse(session.bestCelebrated)
            assertEquals("not ahead yet, ${session.hud.score} of ${session.priorBest}", heard, hear())
            this@SessionTest.feedback.haptics.clear()
            move()
        }
    }

    @Test fun aNewBestIsCelebratedOnceAndOnlyIfThereWasOneToBeat() {
        val g = graph("newbest")
        val s = g.session
        s.replay(RunInfo(GameMode.PURE, seedOf(3)))
        g.settle()
        assertEquals(0L, s.priorBest)
        repeat(6) {
            g.move()
            assertTrue(s.hud.score > 0)
            assertNotEquals("NEW BEST!", s.fx.callout?.title)
            assertEquals("a first run beats nothing", 0, g.hear())
        }
        val first = s.hud.score
        s.forfeit()
        assertTrue(s.report!!.newBest)

        s.replay(RunInfo(GameMode.PURE, seedOf(4)))
        g.settle()
        assertEquals(first, s.priorBest)
        assertFalse("reset by a new run", s.bestCelebrated)
        g.passBest(0)
        assertTrue(s.bestCelebrated)
        assertEquals("NEW BEST!", s.fx.callout!!.title)
        assertEquals(1, g.hear())
        assertTrue("felt as well as heard", Haptic.CLEAR in feedback.haptics)
        repeat(6) {
            g.move()
            assertNotEquals("NEW BEST!", s.fx.callout?.title)
            assertEquals("once is enough", 1, g.hear())
        }

        // Away and back again, which reads the board from its snapshot.
        val ahead = s.engine!!
        s.switchMode(GameMode.ZEN)
        g.settle()
        assertEquals("every mode has a best of its own", 0L, s.priorBest)
        g.move()
        assertEquals(1, g.hear())
        s.switchMode(GameMode.PURE)
        g.settle()
        assertNotSame(ahead, s.engine)
        assertEquals(ahead.info.runId, s.engine!!.info.runId)
        assertEquals(first, s.priorBest)
        assertTrue("a resumed run had its moment", s.bestCelebrated)
        repeat(3) {
            g.move()
            assertEquals(1, g.hear())
        }

        // The same after the process has died.
        s.checkpoint()
        runBlocking { g.telemetry.flush() }
        val later = graph("newbest")
        assertEquals(s.hud.score, later.session.hud.score)
        assertTrue(later.session.hud.score > later.session.priorBest)
        later.move()
        assertEquals("nor after a restart", 1, later.hear())

        // The next run has the abandoned one to beat, and may celebrate that again.
        later.session.replay(RunInfo(GameMode.PURE, seedOf(5)))
        later.settle()
        assertTrue(later.session.priorBest > first)
        later.passBest(1)
        assertEquals(2, later.hear())

        var done = false
        later.session.resetAll { done = it }
        pumpUntil("the reset") { done }
        later.settle()
        assertEquals(0L, later.session.priorBest)
        assertFalse(later.session.bestCelebrated)
        later.move()
        assertEquals("nothing left to beat", 2, later.hear())
        assertNull(later.session.notice)
    }

    @Test fun aNewBestIsHeardAtEveryEffectAndJuiceLevel() {
        val g = graph("bestlevels")
        val s = g.session
        s.replay(RunInfo(GameMode.PURE, seedOf(3)))
        g.settle()
        repeat(3) { g.move() }
        s.forfeit()
        var heard = 0
        for (fx in FxIntensity.entries) for (juice in JuiceLevel.entries) {
            g.settings.update { it.copy(fxIntensity = fx, juice = juice) }
            s.replay(RunInfo(GameMode.PURE, seedOf(4L + heard)))
            g.settle()
            g.passBest(heard)
            assertEquals("$fx shows words", fx != FxIntensity.MINIMAL, s.fx.callout?.title == "NEW BEST!")
            assertEquals("$fx $juice", ++heard, g.hear())
        }
    }

    @Test fun seedFieldAcceptsPastesAndRejectsHalfCodes() {
        val code = SeedCode.encode(seedOf(77))
        assertEquals(code, formatSeed(code))
        assertEquals(code, formatSeed("  ${code.lowercase()}\n"))
        assertEquals(code, formatSeed(code.removePrefix("NB-").replace("-", "")))
        assertEquals("NB-12", formatSeed("1z2"))
        assertEquals("", formatSeed("NB-"))
        assertEquals(seedOf(77), parseSeed(code))
        assertNull(parseSeed(code.dropLast(1)))
        assertNull(parseSeed(""))
        // Block codes name their deal. Bare digits follow the setting.
        val weighted = SeedCode.encode(seedOf(77), BlockDealing.WEIGHTED)
        for (setting in BlockDealing.entries) {
            assertEquals(code, formatSeed(code, setting))
            assertEquals(weighted, formatSeed(" ${weighted.lowercase()} ", setting))
            assertEquals(weighted.drop(3), formatSeed(code.drop(3), setting).drop(3))
            assertEquals(setting, SeedCode.dealing(formatSeed(code.drop(3).replace("-", ""), setting)))
            // Typed one key at a time.
            for (wanted in listOf(code, weighted)) {
                var field = ""
                for (key in wanted.replace("-", "")) field = formatSeed(field + key, setting)
                assertEquals(wanted, field)
                field = ""
                for (key in wanted) field = formatSeed(field + key, setting)
                assertEquals("dashes and all", wanted, field)
                val seen = mutableListOf<String>()
                while (field.isNotEmpty() && seen.size < 30) {
                    field = formatSeed(field.dropLast(1), setting)
                    seen += field
                }
                assertEquals("and back out again", listOf(wanted.take(4), wanted.take(2), "N", ""), seen.takeLast(4))
            }
            for (left in listOf("", "-", "X")) assertEquals("", formatSeed(left, setting))
        }
        assertEquals("the other games know one deal", code, formatSeed(weighted))
    }

    @Test fun everyPieceHasAShortUniqueReadableName() {
        val names = PieceCatalog.dealt.map { pieceLabel(it.id) }
        assertEquals(names.size, names.toSet().size)
        for (name in names) {
            assertTrue(name, name.matches(Regex("[A-Z][a-z ]*\\d×\\d( (up|down|A|B|TL|TR|BL|BR))?")))
            assertTrue(name, name.length <= 17)
        }
    }
}
