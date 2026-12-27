package dev.dyna.nullblock.ui

import android.os.Looper
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.SwapHint
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.CrystalPostMortem
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.ui.crystal.*
import dev.dyna.nullblock.ui.game.ModeMemory
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Both live sessions without any UI. Some tests crank the clock by hand, some let it run. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class CrystalSessionTest : GraphTest() {
    private var now = 5_000L
    private val feedback = RecordingFeedback()
    private val app get() = RuntimeEnvironment.getApplication()

    /** [live] uses the looper's own clock, so time passes only while the looper idles. */
    private fun graph(name: String, mode: CrystalMode = CrystalMode.CLASSIC, live: Boolean = false): AppGraph {
        CrystalModeMemory(app).mode = mode
        val graph = if (live) testGraph(name, feedback) else testGraph(name, feedback) { now }
        graph.games.game = ActiveGame.CRYSTAL
        graph.show(ActiveGame.CRYSTAL)
        graph.setResumed(true)
        graph.start()
        graph.settle()
        return graph
    }

    private fun AppGraph.settle() = pumpUntil("every session") {
        session.engine != null && crystalSession.engine != null && wordSession.engine != null && ActiveGame.entries.none { live(it).busy }
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun CrystalSession.anySwap(): Pair<Int, Int> = Reference(engine!!.board).swaps().first()
    private fun CrystalSession.noSwap(): Pair<Int, Int> {
        val legal = Reference(engine!!.board).swaps()
        return (0..62).filter { it % 8 < 7 }.map { it to it + 1 }.first { it !in legal }
    }

    private fun AppGraph.logged(id: String): CrystalPostMortem = runBlocking {
        crystalTelemetry.flush()
        crystalTelemetry.postMortem(id)!!
    }

    @Test fun thinkingStartsOnceTheBoardHasSettled() {
        val g = graph("timing")
        val s = g.crystalSession
        now += 900
        s.touch()
        now += 200
        val (a, b) = s.anySwap()
        assertTrue(s.swap(a, b, s.timing(2)))
        val watched = s.fx.settleMs.toLong()
        assertTrue("$watched", watched in 200L..2600L)
        now += watched + 700
        s.touch()
        now += 90
        // A second touch of the same turn does not restart the clock.
        s.touch()
        val (c, d) = s.anySwap()
        assertTrue(s.swap(c, d, s.timing(0)))
        now += 40
        val id = s.engine!!.info.runId
        s.forfeit()
        val run = g.logged(id)
        assertEquals(listOf(900L, 700L), run.moves.map { it.timing.thinkMs })
        assertEquals(listOf(200L, 90L), run.moves.map { it.timing.dragMs })
        assertEquals(listOf(2, 0), run.moves.map { it.timing.hesitationSwitches })
        assertEquals(900L + 200 + watched + 700 + 90 + 40, run.summary.activePlayMs)
        with(s.report!!) {
            assertEquals(800.0, avgThinkMs, 0.0)
            assertEquals(run.summary.score, score)
            assertEquals(run.summary.crystals, crystals)
            assertEquals(run.summary.maxDepth, maxDepth)
            assertEquals(CrystalEndReason.FORFEIT, reason)
            assertEquals("Session ended", reason.headline(info.mode))
        }
        assertNull(s.notice)
    }

    @Test fun anInvalidSwapIsAnsweredButChangesNothing() {
        val g = graph("invalid")
        val s = g.crystalSession
        val before = CrystalSnapshotCodec.encode(s.engine!!.snapshot())
        val (a, b) = s.noSwap()
        feedback.sounds.clear()
        assertFalse(s.swap(a, b, MoveTiming(1, 1, 0)))
        assertEquals(listOf(Sfx.CRYSTAL_INVALID), feedback.sounds)
        assertEquals(Haptic.DENIED, feedback.haptics.last())
        assertEquals(180f, s.fx.durationMs)
        assertEquals(before, CrystalSnapshotCodec.encode(s.engine!!.snapshot()))
        assertEquals(0, s.hud.moves)
        assertFalse("not neighbours", s.swap(0, 9, MoveTiming(1, 1, 0)))
    }

    @Test fun theBudgetRunsOutIntoAReport() {
        val g = graph("budget")
        val s = g.crystalSession
        val bot = CrystalBot(3, .8)
        while (s.report == null) {
            val (a, b) = bot.choose(s.engine!!.board)
            now += 500
            assertTrue(s.swap(a, b, s.timing(0)))
        }
        val report = s.report!!
        assertEquals(30, report.moves)
        assertEquals(0, s.hud.movesLeft)
        assertEquals("Moves spent", report.reason.headline(CrystalMode.CLASSIC))
        assertTrue("the last chain is seen first", report.revealMs >= 200)
        assertTrue(report.newBest)
        val run = g.logged(report.info.runId)
        assertEquals(CrystalEndReason.MOVES_SPENT, run.summary.endReason)
        assertEquals(report.specials, run.summary.specialsCrafted)
        assertEquals(report.missedCrafts, run.moves.count { it.metrics.missedSpecialCraft })
        val (a, b) = s.anySwap()
        assertFalse("a finished board is closed", s.swap(a, b, MoveTiming(1, 1, 0)))
    }

    @Test fun eachModeKeepsItsBoardAndItsPace() {
        val g = graph("modes")
        val s = g.crystalSession
        repeat(3) {
            now += 1000
            val (a, b) = s.anySwap()
            s.swap(a, b, MoveTiming(1000, 100, 0))
        }
        val hud = s.hud
        val board = CrystalSnapshotCodec.encode(s.engine!!.snapshot())
        s.switchMode(CrystalMode.ZEN)
        g.settle()
        assertEquals(CrystalMode.ZEN, s.mode)
        assertNull(s.hud.movesLeft)
        s.switchMode(CrystalMode.CLASSIC)
        g.settle()
        assertEquals(hud, s.hud)
        assertEquals(1000.0, s.hud.avgThinkMs, 0.0)
        assertEquals(board, CrystalSnapshotCodec.encode(s.engine!!.snapshot()))
        assertEquals(CrystalMode.CLASSIC, CrystalModeMemory(app).mode)
    }

    @Test fun restartingLogsTheUnfinishedRunAndReplayDealsTheSameCrystals() {
        val g = graph("replay")
        val s = g.crystalSession
        val opening = IntArray(64) { s.engine!!.board.color(it) }
        val first = s.engine!!.info
        val (a, b) = s.anySwap()
        s.swap(a, b, s.timing(0))
        s.playAgain()
        g.settle()
        assertNotEquals(first.seed, s.engine!!.info.seed)
        val run = g.logged(first.runId)
        assertEquals(CrystalEndReason.FORFEIT, run.summary.endReason)
        s.replay(run.summary)
        g.settle()
        assertEquals(first.seed, s.engine!!.info.seed)
        assertNotEquals(first.runId, s.engine!!.info.runId)
        assertArrayEquals(opening, IntArray(64) { s.engine!!.board.color(it) })
    }

    @Test fun arcaneAbilitiesAimSpendAndSurviveARestart() {
        val g = graph("arcane", CrystalMode.ARCANE)
        val s = g.crystalSession
        s.aimAt(CrystalAim.SHATTER)
        assertEquals("an empty meter arms nothing", CrystalAim.NONE, s.aim)
        rewriteCrystals(g, s.engine!!) { it.copy(charge = 100) }
        s.switchMode(CrystalMode.ZEN)
        g.settle()
        // Leaving saved the live board over the planted one, so plant it now and come back.
        val game = runBlocking { g.crystalTelemetry.resume(CrystalMode.ARCANE)!! }
        rewriteCrystals(g, game) { snap ->
            snap.copy(charge = 100, board = snap.board.copy().apply { set(20, color(20), CrystalSpecial.NOVA) })
        }
        s.switchMode(CrystalMode.ARCANE)
        g.settle()
        assertEquals(100, s.hud.charge)

        s.aimAt(CrystalAim.TRANSMUTE)
        assertEquals(CrystalAim.TRANSMUTE, s.aim)
        s.transmuteTo = CrystalSpecial.BEAM_V
        assertFalse("already a special", s.strike(20))
        assertEquals("still armed", CrystalAim.TRANSMUTE, s.aim)
        assertEquals(100, s.hud.charge)
        assertTrue(s.strike(35))
        assertEquals(CrystalAim.NONE, s.aim)
        assertEquals(CrystalSpecial.BEAM_V, s.engine!!.board.special(35))
        assertEquals(45, s.hud.charge)
        assertEquals("abilities are not swaps", 0, s.hud.moves)

        s.aimAt(CrystalAim.SHATTER)
        s.aimAt(CrystalAim.NONE)
        assertEquals("standing down is free", 45, s.hud.charge)
        s.aimAt(CrystalAim.SHATTER)
        val score = s.hud.score
        assertTrue(s.strike(20))
        assertEquals(5, s.hud.charge)
        assertTrue("a shattered nova goes off", s.hud.score >= score + 9 * 20)
        assertFalse(s.affords(CrystalAbility.SHATTER))

        val saved = runBlocking {
            g.crystalTelemetry.flush()
            g.crystalTelemetry.resume(CrystalMode.ARCANE)!!
        }
        assertEquals(CrystalSnapshotCodec.encode(s.engine!!.snapshot()), CrystalSnapshotCodec.encode(saved.snapshot()))
    }

    @Test fun blitzExpiresByItselfAndTicksFiveTimes() {
        val g = graph("blitz", CrystalMode.BLITZ, live = true)
        val s = g.crystalSession
        s.startRun(CrystalRunInfo(CrystalMode.BLITZ, 4))
        g.settle()
        feedback.sounds.clear()
        pass(60_000)
        assertNull(s.report)
        assertTrue("${s.timeLeftMs}", s.timeLeftMs in 14_000L..15_100L)
        assertTrue(s.ticking)
        assertEquals(emptyList<Sfx>(), feedback.sounds)
        pass(15_100)
        assertEquals(CrystalEndReason.TIME_UP, s.report!!.reason)
        assertEquals("Time's up", s.report!!.reason.headline(CrystalMode.BLITZ))
        assertEquals(0L, s.timeLeftMs)
        assertEquals(75_000L, s.report!!.activeMs)
        assertFalse(s.ticking)
        assertEquals(List(5) { Sfx.BLITZ_TICK_LOW } + Sfx.GAME_OVER, feedback.sounds)
        assertEquals(Haptic.GAME_OVER, feedback.haptics.last())
        assertEquals(CrystalEndReason.TIME_UP, g.logged(s.report!!.info.runId).summary.endReason)
    }

    @Test fun blitzFreezesWhilePausedAndChainsBuyTime() {
        val g = graph("freeze", CrystalMode.BLITZ, live = true)
        val s = g.crystalSession
        s.startRun(CrystalRunInfo(CrystalMode.BLITZ, 4))
        g.settle()
        pass(20_000)
        val left = s.engine!!.blitzRemainingMs
        g.setResumed(false)
        assertFalse(s.ticking)
        val frozen = s.engine!!.blitzRemainingMs
        assertTrue(frozen in left - 200..left)
        pass(3_600_000)
        assertEquals(frozen, s.engine!!.blitzRemainingMs)
        g.setResumed(true)
        assertTrue(s.ticking)
        var bonus = 0L
        while (bonus == 0L) {
            val before = s.engine!!.blitzRemainingMs
            val (a, b) = s.anySwap()
            assertTrue(s.swap(a, b, MoveTiming(1, 1, 0)))
            bonus = s.engine!!.lastMove.timeBonusMs
            assertEquals(before + bonus, s.engine!!.blitzRemainingMs)
            assertEquals(CrystalFairnessSpec.timeBonusMs(s.engine!!.lastMove.metrics.cascadeDepth), bonus)
        }
        assertEquals("the clock face follows at once", s.engine!!.blitzRemainingMs, s.timeLeftMs)
    }

    @Test fun onlyTheGameOnScreenSpendsTime() {
        ModeMemory(app).mode = GameMode.BLITZ
        val g = graph("isolation", CrystalMode.BLITZ, live = true)
        val block = g.session
        val gems = g.crystalSession
        fun left() = block.engine!!.blitzRemainingMs to gems.engine!!.blitzRemainingMs
        block.startRun(RunInfo(GameMode.BLITZ, 7))
        gems.startRun(CrystalRunInfo(CrystalMode.BLITZ, 7))
        g.settle()

        pass(10_000)
        assertEquals(90_000L, block.engine!!.blitzRemainingMs)
        assertFalse(block.active || block.ticking)
        assertTrue(gems.ticking)
        g.show(ActiveGame.BLOCK)
        val spent = left()
        assertTrue("$spent", spent.second in 64_000L..65_100L)
        assertTrue(block.ticking && !gems.ticking)
        pass(10_000)
        assertEquals(spent.second, gems.engine!!.blitzRemainingMs)
        // A sheet, another tab, or the app in the background: neither clock runs.
        g.show(null)
        val both = left()
        assertTrue("$both", both.first in 79_000L..80_100L)
        pass(600_000)
        assertEquals(both, left())
        assertFalse(block.ticking || gems.ticking || block.active || gems.active)
        g.show(ActiveGame.CRYSTAL)
        g.setResumed(false)
        pass(600_000)
        assertEquals(both, left())
        // What was banked is also what was saved.
        val saved = runBlocking {
            g.telemetry.flush()
            g.crystalTelemetry.flush()
            g.telemetry.resume(GameMode.BLITZ)!!.blitzRemainingMs to g.crystalTelemetry.resume(CrystalMode.BLITZ)!!.blitzRemainingMs
        }
        assertEquals(both, saved)
    }

    @Test fun zenEndsOnlyByChoiceAndSoundsLikeIt() {
        val g = graph("zen", CrystalMode.ZEN)
        val s = g.crystalSession
        repeat(35) {
            now += 400
            val (a, b) = s.anySwap()
            assertTrue(s.swap(a, b, s.timing(0)))
        }
        assertNull(s.report)
        feedback.sounds.clear()
        s.forfeit()
        assertEquals("Zen complete", s.report!!.reason.headline(CrystalMode.ZEN))
        assertEquals(listOf(Sfx.ZEN_RELIEF), feedback.sounds)
        assertEquals(35, g.logged(s.report!!.info.runId).summary.moves)
        s.forfeit()
        assertEquals("finished once", 1, feedback.sounds.size)
    }

    @Test fun aDailyGoesStaleAtMidnight() {
        val g = graph("daily")
        var today = LocalDate.of(2026, 3, 14)
        val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
        val s = CrystalSession(g.crystalTelemetry, g.settings.settings, feedback, CrystalModeMemory(app), scope, { now }, { today })
        s.setResumed(true)
        s.start()
        pumpUntil("the session") { s.engine != null && !s.busy }
        s.switchMode(CrystalMode.DAILY)
        pumpUntil("the daily") { s.mode == CrystalMode.DAILY && !s.busy }
        assertNull(s.staleDaily)
        val seed = s.engine!!.info.seed
        today = today.plusDays(1)
        assertEquals(LocalDate.of(2026, 3, 14), s.staleDaily)
        s.playAgain()
        pumpUntil("the new daily") { !s.busy }
        assertNull(s.staleDaily)
        assertNotEquals(seed, s.engine!!.info.seed)
        scope.cancel()
    }

    @Test fun resettingClearsBothGamesAndLeavesBothPlayable() {
        val g = graph("reset")
        Bot(1, .5).play(g, GameEngine(RunInfo(GameMode.PURE, seedOf(3))), 40)
        CrystalBot(1, .5).play(g, CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seedOf(3))))
        fun rows(table: String) = runBlocking {
            g.telemetry.flush()
            g.crystalTelemetry.flush()
            g.telemetry.read { rawQuery("SELECT count(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) } }
        }
        assertTrue(rows("moves") > 0 && rows("crystal_moves") > 0)
        var outcome: Boolean? = null
        g.resetAll { outcome = it }
        pumpUntil("both resets") { outcome != null }
        g.settle()
        assertEquals(true, outcome)
        for (table in listOf("moves", "crystal_moves")) assertEquals(table, 0, rows(table))
        // Only the two fresh boards remain.
        for (table in listOf("runs", "crystal_runs", "saved_sessions", "crystal_saved_sessions")) assertEquals(table, 1, rows(table))
        assertEquals(0L, g.crystalSession.best)
        val (a, b) = g.crystalSession.anySwap()
        assertTrue(g.crystalSession.swap(a, b, MoveTiming(1, 1, 0)))
        assertEquals(1, rows("crystal_moves"))
        assertNull(g.session.notice ?: g.crystalSession.notice)
    }

    @Test fun theLastGameAndExportNamesArePersistedByName() {
        val g = graph("memory")
        assertEquals(ActiveGame.CRYSTAL, GameMemory(app).game)
        g.games.game = ActiveGame.BLOCK
        assertEquals(ActiveGame.BLOCK, GameMemory(app).game)
        val day = LocalDate.of(2026, 1, 2)
        assertEquals("nullblock-block-2026-01-02.json", exportName(ActiveGame.BLOCK, dev.dyna.nullblock.ui.stats.ExportFormat.JSON, day))
        assertEquals("nullblock-crystal-2026-01-02.csv", exportName(ActiveGame.CRYSTAL, dev.dyna.nullblock.ui.stats.ExportFormat.CSV, day))
        assertEquals("nullblock-words-2026-01-02.json", exportName(ActiveGame.WORDS, dev.dyna.nullblock.ui.stats.ExportFormat.JSON, day))
    }

    // New best

    /** One finished Zen run of [moves] swaps, so that there is something to beat. */
    private fun AppGraph.past(moves: Int = 1): Long {
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, seedOf(77)))
        CrystalBot(1, .0).play(this, game, moves)
        game.forfeit()
        crystalTelemetry.checkpoint(game)
        runBlocking { crystalTelemetry.flush() }
        return game.score
    }

    private fun CrystalSession.step() {
        now += 400
        val (a, b) = anySwap()
        assertTrue(swap(a, b, timing(0)))
        playOut { fx.run() }
    }

    private fun CrystalSession.reopen(g: AppGraph) {
        switchMode(CrystalMode.ARCANE)
        g.settle()
        switchMode(CrystalMode.ZEN)
        g.settle()
    }

    private val fanfares get() = feedback.sounds.count { it == Sfx.NEW_BEST }

    @Test fun aFirstRunHasNothingToBeat() {
        val g = graph("firstbest", CrystalMode.ZEN)
        val s = g.crystalSession
        repeat(8) { s.step() }
        assertTrue(s.hud.score > 0 && s.best == s.hud.score)
        assertEquals("a best of zero is not a best", 0, fanfares)
    }

    @Test fun aNewBestIsCheeredOncePerRun() {
        val g = graph("newbest", CrystalMode.ARCANE)
        val s = g.crystalSession
        val old = g.past(3)
        s.switchMode(CrystalMode.ZEN)
        g.settle()
        assertEquals(old, s.best)
        while (s.hud.score <= old) {
            assertEquals("${s.hud.score} of $old", 0, fanfares)
            s.step()
        }
        assertEquals("on the very swap that beat it", 1, fanfares)
        assertTrue(Haptic.COMBO in feedback.haptics)
        repeat(6) { s.step() }
        assertEquals("never twice", 1, fanfares)
        // The saved run comes back already ahead of the old best.
        s.reopen(g)
        assertTrue(s.hud.score > old)
        repeat(4) { s.step() }
        assertEquals("not on resume either", 1, fanfares)
        // The next run has a higher bar, and one fanfare of its own.
        val higher = s.hud.score
        s.playAgain()
        g.settle()
        assertEquals(higher, s.best)
        while (s.hud.score <= higher) s.step()
        repeat(3) { s.step() }
        assertEquals(2, fanfares)
    }

    @Test fun aRunResumedShortOfTheBestCanStillBeatIt() {
        val g = graph("resumebest", CrystalMode.ARCANE)
        val s = g.crystalSession
        val old = g.past(4)
        s.switchMode(CrystalMode.ZEN)
        g.settle()
        // On a random board the first swap alone may beat it.
        s.startRun(CrystalRunInfo(CrystalMode.ZEN, seedOf(78)))
        g.settle()
        s.step()
        assertTrue("${s.hud.score} of $old", s.hud.score <= old)
        s.reopen(g)
        while (s.hud.score <= old) s.step()
        assertEquals(1, fanfares)
    }

    // The idle hint

    private fun hinted(name: String, hint: SwapHint, mode: CrystalMode = CrystalMode.CLASSIC): AppGraph {
        val g = graph(name, mode)
        g.settings.update { it.copy(swapHint = hint) }
        pumpUntil("the setting") { g.crystalSession.hintPending == (hint != SwapHint.OFF) }
        return g
    }

    private val CrystalSession.pointing get() = fx.hintFrom >= 0

    @Test fun theHintWaitsAsLongAsItWasToldAndComesOnce() {
        for ((hint, wait) in listOf(SwapHint.FAST_8S to 8_000L, SwapHint.CALM_15S to 15_000L)) {
            val g = hinted("wait$hint", hint)
            val s = g.crystalSession
            s.pressed()
            s.released()
            pass(wait - 50)
            assertFalse("$hint: too early", s.pointing)
            pass(100)
            assertTrue("$hint", s.pointing)
            assertFalse("nothing else is pending", s.hintPending)
            val (a, b) = s.fx.hintFrom to s.fx.hintTo
            assertTrue("a real swap", s.engine!!.board.isValidSwap(a, b))
            playOut { s.fx.run() }
            assertEquals(-1f, s.fx.clockMs)
            repeat(10) {
                pass(20_000)
                assertFalse("$hint: it never repeats by itself", s.pointing || s.hintPending)
            }
            s.pressed()
            s.released()
            assertTrue("the player is back, so it may come again", s.hintPending)
            g.setResumed(false)
        }
    }

    @Test fun offNeverHints() {
        val s = hinted("off", SwapHint.OFF).crystalSession
        s.pressed()
        s.released()
        assertFalse(s.hintPending)
        pass(60_000)
        assertFalse(s.pointing)
        assertEquals(-1f, s.fx.clockMs)
    }

    /** Whatever the player does, the old wait and the old glint are gone, and at most one new wait begins. */
    @Test fun everyActionTakesTheHintBack() {
        val g = hinted("actions", SwapHint.FAST_8S, CrystalMode.ARCANE)
        val s = g.crystalSession
        val acts = listOf<Triple<String, Boolean, () -> Unit>>(
            Triple("invalid swap", true) { s.noSwap().let { (a, b) -> assertFalse(s.swap(a, b, MoveTiming(1, 1, 0))) } },
            Triple("valid swap", true) { s.anySwap().let { (a, b) -> assertTrue(s.swap(a, b, MoveTiming(1, 1, 0))) } },
            Triple("finger down", false) { s.pressed() },
            Triple("finger up", true) { s.released() },
            Triple("mode switch", true) {
                s.switchMode(if (s.mode == CrystalMode.ZEN) CrystalMode.ARCANE else CrystalMode.ZEN)
                assertFalse("while the next board loads", s.hintPending || s.pointing)
                g.settle()
            },
            Triple("new run", true) {
                s.playAgain()
                assertFalse(s.hintPending || s.pointing)
                g.settle()
            },
            Triple("reset", true) {
                s.resetAll { }
                assertFalse(s.hintPending || s.pointing)
                g.settle()
            },
            Triple("sheet", false) { s.setVisible(false) },
            Triple("sheet gone", true) { s.setVisible(true) },
            Triple("background", false) { g.setResumed(false) },
            Triple("foreground", true) { g.setResumed(true) },
            Triple("both in one frame", true) {
                g.setResumed(false)
                g.setResumed(true)
            },
            Triple("setting off", false) { g.settings.update { it.copy(swapHint = SwapHint.OFF) } },
            Triple("setting on", true) { g.settings.update { it.copy(swapHint = SwapHint.FAST_8S) } },
            Triple("run over", false) { s.forfeit() })
        for ((name, waits, act) in acts) for (glinting in listOf(false, true)) {
            if (s.report != null) break
            // Showing a board that is already there is not an action.
            if (glinting && name in listOf("sheet gone", "foreground", "setting on")) continue
            pass(if (glinting) 9_000 else 7_000)
            if (glinting && s.hintPending) fail("$name: still waiting")
            act()
            assertFalse("$name, glinting $glinting: the glint goes at once", s.pointing)
            playOut { s.fx.run() }
            pumpUntil(name) { s.hintPending == waits }
            pass(5_000)
            assertFalse("$name: the old wait is dead", s.pointing)
            if (name == "finger down" || name == "sheet" || name == "background" || name == "setting off") {
                pass(30_000)
                assertFalse("$name: nothing may glow", s.pointing)
            }
            if (waits) {
                pass(3_300)
                pumpUntil("$name: the new wait ends") { s.pointing }
                assertFalse(s.hintPending)
            }
        }
    }

    @Test fun anArmedAbilityHoldsTheHintBack() {
        val g = graph("armed", CrystalMode.ARCANE)
        val s = g.crystalSession
        rewriteCrystals(g, s.engine!!) { it.copy(charge = 100) }
        val saved = runBlocking { g.crystalTelemetry.resume(CrystalMode.ARCANE)!! }
        s.switchMode(CrystalMode.ZEN)
        g.settle()
        rewriteCrystals(g, saved) { it }
        s.switchMode(CrystalMode.ARCANE)
        g.settle()
        g.settings.update { it.copy(swapHint = SwapHint.FAST_8S) }
        pumpUntil("the wait") { s.hintPending }
        s.aimAt(CrystalAim.TRANSMUTE)
        assertFalse("a swap is not what the next tap does", s.hintPending)
        pass(20_000)
        assertFalse(s.pointing)
        s.aimAt(CrystalAim.NONE)
        assertTrue(s.hintPending)
        s.aimAt(CrystalAim.SHATTER)
        assertTrue(s.strike(20))
        assertTrue("an ability is a move like any other", s.hintPending)
        playOut { s.fx.run() }
        pass(11_000)
        assertTrue(s.pointing)
    }

    /** The hint keeps the game going. It never plays it: a craft or a combo on the board stays the player's to find. */
    @Test fun theHintIsThePlainestSwapThereIs() {
        val g = hinted("plain", SwapHint.FAST_8S, CrystalMode.ZEN)
        val s = g.crystalSession
        var spared = 0
        repeat(25) { n ->
            s.replay(CrystalRunInfo(CrystalMode.ZEN, seedOf(300L + n)))
            g.settle()
            pumpUntil("the wait") { s.hintPending }
            pass(8_100)
            assertTrue(s.pointing)
            val reading = Reference(s.engine!!.board)
            val tiers = reading.swaps().map { (a, b) -> reading.tier(a, b) }
            assertEquals(tiers.min(), reading.tier(s.fx.hintFrom, s.fx.hintTo))
            if (tiers.max() > tiers.min()) spared++
        }
        assertTrue("$spared boards had something better to find", spared >= 3)
    }
}
