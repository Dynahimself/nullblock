package dev.dyna.nullblock.ui

import android.os.Looper
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.SwapHint
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.telemetry.WordPostMortem
import dev.dyna.nullblock.ui.crystal.CrystalModeMemory
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.words.*
import dev.dyna.nullblock.words.*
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

/** The live word session without any UI. Some tests crank the clock by hand, some let it run. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35])
class WordSessionTest : GraphTest() {
    private var now = 5_000L
    private val feedback = RecordingFeedback()
    private val app get() = RuntimeEnvironment.getApplication()

    /** [live] uses the looper's own clock, so time passes only while the looper idles. */
    private fun graph(name: String, mode: WordMode = WordMode.CLASSIC, live: Boolean = false): AppGraph {
        WordModeMemory(app).mode = mode
        val graph = if (live) testGraph(name, feedback) else testGraph(name, feedback) { now }
        graph.games.game = ActiveGame.WORDS
        graph.show(ActiveGame.WORDS)
        graph.setResumed(true)
        graph.start()
        graph.settle()
        return graph
    }

    private fun AppGraph.settle() = pumpUntil("every session") {
        session.engine != null && crystalSession.engine != null && wordSession.engine != null && ActiveGame.entries.none { live(it).busy }
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun WordSession.word(index: Int) = engine!!.puzzle.words[index].path
    private fun WordSession.open() = engine!!.open()
    private fun WordSession.find(index: Int = open().first(), backwards: Boolean = false, dragMs: Long = 300) =
        assertEquals(WordSwipe.FOUND, swipe(word(index).let { if (backwards) it.reversed(engine!!.puzzle.grid.size) else it }, dragMs))

    private fun WordSession.miss() = assertEquals(WordSwipe.MISS, swipe(noWord(engine!!.puzzle), 200))

    private fun AppGraph.logged(id: String): WordPostMortem = runBlocking {
        wordTelemetry.flush()
        wordTelemetry.postMortem(id)!!
    }

    private fun AppGraph.rows(table: String): Int = runBlocking {
        telemetry.flush()
        crystalTelemetry.flush()
        wordTelemetry.flush()
        telemetry.read { rawQuery("SELECT count(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) } }
    }

    @Test fun aClassicRunFromTheFirstSwipeToTheLastWord() {
        val g = graph("classic")
        val s = g.wordSession
        val id = s.engine!!.info.runId
        assertEquals(0 to 10, s.hud.found to s.hud.target)
        now += 1500
        s.find(3, dragMs = 420)
        assertEquals(listOf(Sfx.wordFind(1)), feedback.sounds)
        now += 700
        s.miss()
        assertEquals(1 to 0, s.hud.falseSwipes to s.hud.streak)
        val score = s.hud.score
        now += 800
        s.find(0, backwards = true, dragMs = 610)
        assertTrue(s.hud.score > score)
        assertEquals("a miss costs a streak and nothing else", 1, s.hud.streak)
        assertEquals(1500.0, s.hud.avgFindMs, 0.0)
        assertEquals(200.0 / 3, s.hud.accuracy, 1e-9)
        assertEquals("2 words in 3 seconds", 40.0, s.hud.wordsPerMinute, 1e-9)
        // Not swipes: too short, crooked, or done before.
        val saved = WordSnapshotCodec.encode(s.engine!!.snapshot())
        assertEquals(WordSwipe.IGNORED, s.swipe(WordPath.of(10, 0, WordDirection.E, 2), 90))
        assertEquals(WordSwipe.REPEAT, s.swipe(s.word(3), 90))
        assertEquals(saved, WordSnapshotCodec.encode(s.engine!!.snapshot()))
        while (s.report == null) {
            now += 1000
            s.find()
        }
        with(s.report!!) {
            assertEquals(WordEndReason.ALL_FOUND, reason)
            assertEquals("Puzzle complete", reason.headline(info.mode))
            assertEquals(10 to 10, words to target)
            assertEquals(1, falseSwipes)
            assertEquals(11_000L, activeMs)
            assertEquals(1100.0, avgFindMs, 0.0)
            assertTrue(newBest)
        }
        assertFalse(s.canPlay)
        assertEquals(WordSwipe.IGNORED, s.swipe(s.word(0), 100))
        val run = g.logged(id)
        assertEquals(WordEndReason.ALL_FOUND, run.summary.endReason)
        assertEquals(listOf(420L, 610L), run.finds.take(2).map { it.timing.dragMs })
        assertEquals(listOf(1500L, 1500L), run.finds.take(2).map { it.timing.thinkMs })
        assertEquals(listOf(false, true), run.finds.take(2).map { it.reversedSwipe })
        assertEquals("the false swipe belongs to the find after it", listOf(0, 1), run.finds.take(2).map { it.timing.hesitationSwitches })
        assertNull(s.notice)
    }

    @Test fun modesAndTheCategoryAreRemembered() {
        val g = graph("modes")
        val s = g.wordSession
        assertEquals(WordCategory.MIXED, s.category)
        s.switchCategory(WordCategory.COSMOS)
        g.settle()
        assertEquals(WordCategory.COSMOS, s.engine!!.info.category)
        now += 2000
        s.find()
        val hud = s.hud
        val board = WordSnapshotCodec.encode(s.engine!!.snapshot())
        s.switchMode(WordMode.ZEN)
        g.settle()
        assertEquals("the next run is about the same", WordCategory.COSMOS, s.engine!!.info.category)
        s.switchMode(WordMode.DAILY)
        g.settle()
        assertEquals(WordFairnessSpec.dailyCategory(LocalDate.now()), s.engine!!.info.category)
        assertEquals("the calendar's choice is not the player's", WordCategory.COSMOS, s.category)
        s.switchCategory(WordCategory.ARCANA)
        assertFalse("a daily has no choice", s.busy)
        s.switchMode(WordMode.CLASSIC)
        g.settle()
        assertEquals(hud, s.hud)
        assertEquals(board, WordSnapshotCodec.encode(s.engine!!.snapshot()))
        assertEquals(WordMode.CLASSIC to WordCategory.COSMOS, WordModeMemory(app).let { it.mode to it.category })
        assertEquals(1, g.rows("word_finds"))
    }

    @Test fun restartingLogsTheUnfinishedRunAndReplayDealsTheSameLetters() {
        val g = graph("replay", WordMode.CIPHER)
        val s = g.wordSession
        s.switchCategory(WordCategory.PHILOSOPHY)
        g.settle()
        val first = s.engine!!.info
        val letters = s.engine!!.puzzle.grid.letters
        s.find()
        s.playAgain()
        g.settle()
        assertNotEquals(first.seed, s.engine!!.info.seed)
        val run = g.logged(first.runId)
        assertEquals(WordEndReason.FORFEIT, run.summary.endReason)
        assertEquals("Session ended", WordEndReason.FORFEIT.headline(WordMode.CIPHER))
        s.switchMode(WordMode.ZEN)
        g.settle()
        s.replay(run.summary)
        g.settle()
        with(s.engine!!) {
            assertEquals(listOf(first.mode, first.seed, first.category), listOf(info.mode, info.seed, info.category))
            assertNotEquals(first.runId, info.runId)
            assertEquals(letters, puzzle.grid.letters)
            assertEquals(0, words)
        }
    }

    @Test fun zenFlowsFromWaveToWaveAndForgivesEverything() {
        val g = graph("zen", WordMode.ZEN)
        val s = g.wordSession
        feedback.haptics.clear()
        repeat(4) { s.miss() }
        assertFalse("never scolded", Haptic.DENIED in feedback.haptics)
        now += 60_000
        s.find()
        val slow = s.engine!!.lastFind
        assertEquals("a letter is worth the same however long it took", 40L * slow.word!!.text.length, slow.points)
        assertEquals(0, s.hud.streak)
        val before = s.engine!!.puzzle
        while (s.hud.wave == 1) s.find()
        assertNotSame(before, s.engine!!.puzzle)
        assertEquals(0 to 10, s.hud.found to s.hud.words)
        assertNull(s.report)
        assertFalse(s.ticking)
        s.fx.cancel()
        feedback.sounds.clear()
        s.forfeit()
        assertEquals("Zen complete", s.report!!.reason.headline(WordMode.ZEN))
        assertEquals(listOf(Sfx.ZEN_RELIEF), feedback.sounds)
        with(g.logged(s.report!!.info.runId).summary) {
            assertEquals(listOf(10, 1, 4), listOf(words, waves, falseSwipes))
        }
        s.forfeit()
        assertEquals("finished once", 1, feedback.sounds.size)
    }

    @Test fun aRunThatIsBeingPutAwayCannotBeForfeited() {
        val g = graph("leaving")
        val s = g.wordSession
        s.find()
        val old = s.engine!!
        s.switchMode(WordMode.ZEN)
        assertTrue(s.busy)
        assertSame("still the board on its way out", old, s.engine)
        feedback.sounds.clear()
        s.forfeit()
        assertFalse(old.isOver)
        assertEquals(emptyList<Sfx>(), feedback.sounds)
        g.settle()
        s.switchMode(WordMode.CLASSIC)
        g.settle()
        assertEquals("and it is there to go back to", old.info.runId, s.engine!!.info.runId)
        assertTrue(s.canPlay)
        assertNull(s.report)
    }

    @Test fun blitzExpiresByItselfAndTicksFiveTimes() {
        val g = graph("blitz", WordMode.BLITZ, live = true)
        val s = g.wordSession
        s.startRun(WordRunInfo(WordMode.BLITZ, 4))
        g.settle()
        assertEquals(9, s.engine!!.puzzle.grid.size)
        feedback.sounds.clear()
        pass(75_000)
        assertNull(s.report)
        assertTrue("${s.timeLeftMs}", s.timeLeftMs in 14_000L..15_100L)
        assertTrue(s.ticking)
        assertEquals(emptyList<Sfx>(), feedback.sounds)
        pass(15_100)
        assertEquals(WordEndReason.TIME_UP, s.report!!.reason)
        assertEquals("Time's up", s.report!!.reason.headline(WordMode.BLITZ))
        assertEquals(0L, s.timeLeftMs)
        assertEquals(90_000L, s.report!!.activeMs)
        assertFalse(s.ticking)
        assertEquals(List(5) { Sfx.BLITZ_TICK_LOW } + Sfx.GAME_OVER, feedback.sounds)
        assertEquals(WordEndReason.TIME_UP, g.logged(s.report!!.info.runId).summary.endReason)
    }

    @Test fun blitzFreezesWhilePausedAndNeverHoldsMoreThanAFullClock() {
        val g = graph("freeze", WordMode.BLITZ, live = true)
        val s = g.wordSession
        s.startRun(WordRunInfo(WordMode.BLITZ, 4))
        g.settle()
        pass(1000)
        s.find()
        assertEquals("a full bank takes no more", 90_000L, s.engine!!.blitzRemainingMs)
        assertTrue("${s.engine!!.lastFind.timeBonusMs}", s.engine!!.lastFind.timeBonusMs in 1..1100)
        pass(40_000)
        val left = s.engine!!.blitzRemainingMs
        g.setResumed(false)
        assertFalse(s.ticking)
        val frozen = s.engine!!.blitzRemainingMs
        assertTrue(frozen in left - 200..left)
        pass(3_600_000)
        assertEquals(frozen, s.engine!!.blitzRemainingMs)
        g.setResumed(true)
        assertTrue(s.ticking)
        s.find()
        val length = s.engine!!.lastFind.word!!.text.length
        assertEquals(1000L * length.coerceAtMost(8), s.engine!!.lastFind.timeBonusMs)
        assertEquals(frozen + s.engine!!.lastFind.timeBonusMs, s.engine!!.blitzRemainingMs)
        assertEquals("the clock face follows at once", s.engine!!.blitzRemainingMs, s.timeLeftMs)
        while (s.hud.wave == 1) s.find()
        assertTrue("the wave paid as well", s.engine!!.lastFind.timeBonusMs > WordFairnessSpec.waveBonusMs || s.engine!!.blitzRemainingMs == 90_000L)
    }

    @Test fun cipherSellsHintsAndNeverSolves() {
        val g = graph("cipher", WordMode.CIPHER)
        val s = g.wordSession
        assertFalse(WordAbility.entries.any(s::affords))
        feedback.sounds.clear()
        feedback.haptics.clear()
        assertFalse("an empty meter buys nothing", s.useAbility(WordAbility.HINT_FIRST))
        assertEquals(listOf(Haptic.DENIED), feedback.haptics)
        fun refill() {
            val live = s.engine!!
            s.switchMode(WordMode.ZEN)
            g.settle()
            rewriteWords(g, live) { it.copy(charge = 100) }
            s.switchMode(WordMode.CIPHER)
            g.settle()
            assertEquals(100, s.hud.charge)
        }
        for ((ability, left) in listOf(WordAbility.HINT_FIRST to 65, WordAbility.HINT_LETTER to 45, WordAbility.SOLAR_SWEEP to 20)) {
            refill()
            val target = s.open().last { s.engine!!.reveal(it) == 0 }
            s.aimAt(target)
            assertEquals(target, s.aim)
            val words = s.hud.words
            val score = s.hud.score
            feedback.sounds.clear()
            assertTrue(s.useAbility(ability))
            assertEquals(Sfx.WORD_HINT, feedback.sounds.first())
            assertEquals(left, s.hud.charge)
            assertEquals(ability.level, s.engine!!.reveal(target))
            assertEquals(ability != WordAbility.HINT_FIRST, s.engine!!.isNamed(target))
            assertEquals("still to be swiped", words to score, s.hud.words to s.hud.score)
            assertFalse(s.engine!!.isFound(target))
            assertEquals("one choice, one hint", -1, s.aim)
            assertFalse("nothing new to sell about it", s.useAbility(ability, target))
            assertEquals(left, s.hud.charge)
            s.find(target)
            assertEquals("found, so no longer aimed at", -1, s.aim)
            assertTrue(s.engine!!.lastFind.assisted)
            assertEquals("no charge for bought words", left, s.hud.charge)
            assertEquals(0, s.hud.streak)
        }
        s.find(s.open().first())
        assertEquals("an honest one counts again", 1, s.hud.streak)
        s.aimAt(s.open().first())
        s.aimAt(s.open().first())
        assertEquals("a second tap lets go", -1, s.aim)
        s.aimAt(s.engine!!.puzzle.words.indices.first { s.engine!!.isFound(it) })
        assertEquals("found words cannot be aimed at", -1, s.aim)
        s.forfeit()
        val run = g.logged(s.engine!!.info.runId)
        assertEquals(listOf(true, true, true, false), run.finds.map { it.hintAssisted })
        assertEquals(WordAbility.entries.map { listOf(it) } + listOf(emptyList()), run.finds.map { it.abilities })
        assertEquals(3, run.summary.hintsUsed)
    }

    @Test fun aRuneDoublesItsWord() {
        val g = graph("rune", WordMode.CIPHER)
        val s = g.wordSession
        val seed = (1L..99L).first { n ->
            WordEngine(WordRunInfo(WordMode.CIPHER, n)).puzzle.let { p -> p.words.any { w -> w.path.cells().any(p::isBonus) } }
        }
        s.startRun(WordRunInfo(WordMode.CIPHER, seed))
        g.settle()
        val puzzle = s.engine!!.puzzle
        val i = puzzle.words.indices.first { puzzle.words[it].path.cells().any(puzzle::isBonus) }
        now += 60_000
        s.find(i)
        assertEquals("slow, first, and doubled", 2L * 40 * puzzle.words[i].text.length, s.hud.score)
        assertTrue(s.hud.charge >= 18)
        s.forfeit()
        assertTrue(g.logged(s.engine!!.info.runId).finds.single().bonusHit)
    }

    @Test fun aDailyGoesStaleAtMidnight() {
        val g = graph("daily")
        // A Saturday, so the day after is the mixed one.
        var today = LocalDate.of(2026, 3, 14)
        val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
        val s = WordSession(g.wordTelemetry, g.settings.settings, feedback, WordModeMemory(app), scope, { now }, { today })
        s.setResumed(true)
        s.start()
        pumpUntil("the session") { s.engine != null && !s.busy }
        s.switchMode(WordMode.DAILY)
        pumpUntil("the daily") { s.mode == WordMode.DAILY && !s.busy }
        assertNull(s.staleDaily)
        assertEquals(WordCategory.EVERYDAY, s.engine!!.info.category)
        val letters = s.engine!!.puzzle.grid.letters
        today = today.plusDays(1)
        assertEquals(LocalDate.of(2026, 3, 14), s.staleDaily)
        assertTrue("yesterday's may still be finished", s.canPlay)
        s.playAgain()
        pumpUntil("the new daily") { !s.busy }
        assertNull(s.staleDaily)
        assertEquals(WordCategory.MIXED, s.engine!!.info.category)
        assertNotEquals(letters, s.engine!!.puzzle.grid.letters)
        scope.cancel()
    }

    /** Three clocks, three sets of lights, one of each at a time. */
    @Test fun onlyTheGameOnScreenSpendsTimeOrLight() {
        ModeMemory(app).mode = GameMode.BLITZ
        CrystalModeMemory(app).mode = CrystalMode.BLITZ
        val g = graph("isolation", WordMode.BLITZ, live = true)
        g.session.startRun(RunInfo(GameMode.BLITZ, 7))
        g.crystalSession.startRun(CrystalRunInfo(CrystalMode.BLITZ, 7))
        g.wordSession.startRun(WordRunInfo(WordMode.BLITZ, 7))
        g.settle()
        fun left() = listOf(g.session.engine!!.blitzRemainingMs, g.crystalSession.engine!!.blitzRemainingMs, g.wordSession.engine!!.blitzRemainingMs)
        fun lit() = listOf(g.session.fx.clockMs, g.crystalSession.fx.clockMs, g.wordSession.fx.clockMs).map { it >= 0f }
        fun act(game: ActiveGame) = when (game) {
            ActiveGame.BLOCK -> {
                val engine = g.session.engine!!
                // Whatever is legal. A placement always leaves some light of its own.
                val (slot, at) = Bot(1, 1.0).choose(engine)!!
                assertNotNull(g.session.grab(slot))
                assertTrue(g.session.drop(slot, at / 8, at % 8, 0))
            }
            ActiveGame.CRYSTAL -> {
                val (a, b) = Reference(g.crystalSession.engine!!.board).swaps().first()
                assertTrue(g.crystalSession.swap(a, b, MoveTiming(1, 1, 0)))
            }
            ActiveGame.WORDS -> g.wordSession.find()
        }
        assertEquals(listOf(90_000L, 75_000L, 90_000L), left())
        for (game in listOf(ActiveGame.WORDS, ActiveGame.BLOCK, ActiveGame.CRYSTAL, ActiveGame.WORDS)) {
            g.show(game)
            assertEquals("$game is the only one ticking", ActiveGame.entries.map { it == game }, ActiveGame.entries.map { g.live(it).ticking })
            assertEquals(ActiveGame.entries.map { it == game }, ActiveGame.entries.map { g.live(it).active })
            val before = left()
            pass(10_000)
            g.live(game).checkpoint()
            for (other in ActiveGame.entries) {
                val spent = before[other.ordinal] - left()[other.ordinal]
                assertTrue("$other lost $spent ms to $game", if (other == game) spent in 9_800..10_100 else spent == 0L)
            }
            act(game)
            for (other in ActiveGame.entries) if (other != game) assertFalse("$other glows behind $game", lit()[other.ordinal])
        }
        assertTrue("the last find still glows", lit()[ActiveGame.WORDS.ordinal])
        // A sheet, another tab, or the app in the background: no clock and no light at all.
        g.show(null)
        val all = left()
        assertEquals(listOf(false, false, false), lit())
        pass(600_000)
        assertEquals(all, left())
        assertTrue(ActiveGame.entries.none { g.live(it).ticking || g.live(it).active })
        g.show(ActiveGame.WORDS)
        g.setResumed(false)
        pass(600_000)
        assertEquals(all, left())
        // What was banked is also what was saved.
        val saved = runBlocking {
            g.telemetry.flush()
            g.crystalTelemetry.flush()
            g.wordTelemetry.flush()
            listOf(g.telemetry.resume(GameMode.BLITZ)!!.blitzRemainingMs, g.crystalTelemetry.resume(CrystalMode.BLITZ)!!.blitzRemainingMs,
                g.wordTelemetry.resume(WordMode.BLITZ)!!.blitzRemainingMs)
        }
        assertEquals(all, saved)
    }

    private fun played(name: String): AppGraph {
        val g = graph(name)
        Bot(1, .5).play(g, GameEngine(RunInfo(GameMode.PURE, seedOf(3))), 40)
        CrystalBot(1, .5).play(g, CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seedOf(3))))
        WordBot(1, .5).play(g, WordEngine(WordRunInfo(WordMode.CLASSIC, seedOf(3))))
        for (table in listOf("moves", "crystal_moves", "word_finds")) assertTrue(table, g.rows(table) > 0)
        return g
    }

    private fun AppGraph.reset(): Boolean {
        var outcome: Boolean? = null
        resetAll { outcome = it }
        assertEquals("nothing plays on meanwhile", listOf(-1f, -1f, -1f), listOf(session.fx.clockMs, crystalSession.fx.clockMs, wordSession.fx.clockMs))
        pumpUntil("all three resets") { outcome != null }
        settle()
        return outcome!!
    }

    @Test fun resettingClearsAllThreeGamesAndLeavesThemPlayable() {
        val g = played("reset")
        val s = g.wordSession
        s.find()
        assertTrue(s.fx.clockMs >= 0f)
        assertTrue(g.reset())
        for (table in listOf("moves", "crystal_moves", "word_finds")) assertEquals(table, 0, g.rows(table))
        // Only the three fresh boards remain.
        for (table in listOf("runs", "crystal_runs", "word_runs", "saved_sessions", "crystal_saved_sessions", "word_saved_sessions"))
            assertEquals(table, 1, g.rows(table))
        assertEquals(0L, s.best)
        assertEquals(WordHud(target = 10), s.hud)
        s.find()
        assertEquals(1, g.rows("word_finds"))
        assertNull(ActiveGame.entries.firstNotNullOfOrNull { g.live(it).notice })
    }

    @Test fun aResetIsOnlyCompleteWhenAllThreeAre() {
        for (table in listOf("runs", "crystal_runs", "word_runs")) {
            val g = played("reset-$table")
            runBlocking { g.telemetry.read { execSQL("CREATE TRIGGER stuck BEFORE DELETE ON $table BEGIN SELECT RAISE(ABORT, 'stuck'); END") } }
            assertFalse("$table is still there", g.reset())
            assertNotNull("and the player is told", ActiveGame.entries.firstNotNullOfOrNull { g.live(it).notice })
        }
    }

    // New best

    /** One finished Zen run of [words] finds, so that there is something to beat. */
    private fun AppGraph.past(words: Int): Long {
        val game = WordEngine(WordRunInfo(WordMode.ZEN, seedOf(77), WordCategory.NATURE))
        WordBot(1, .2).play(this, game, words)
        game.forfeit()
        wordTelemetry.checkpoint(game)
        runBlocking { wordTelemetry.flush() }
        return game.score
    }

    private fun WordSession.step() {
        now += 2500
        find()
        playOut { fx.run() }
    }

    private fun WordSession.reopen(g: AppGraph) {
        switchMode(WordMode.CLASSIC)
        g.settle()
        switchMode(WordMode.ZEN)
        g.settle()
    }

    private val fanfares get() = feedback.sounds.count { it == Sfx.NEW_BEST }

    @Test fun aFirstRunHasNothingToBeat() {
        val g = graph("firstbest", WordMode.ZEN)
        val s = g.wordSession
        repeat(12) { s.step() }
        assertTrue(s.hud.score > 0 && s.best == s.hud.score)
        assertEquals("a best of zero is not a best", 0, fanfares)
    }

    @Test fun aNewBestIsCheeredOncePerRun() {
        val g = graph("newbest")
        val s = g.wordSession
        val old = g.past(4)
        s.switchMode(WordMode.ZEN)
        g.settle()
        assertEquals(old, s.best)
        while (s.hud.score <= old) {
            assertEquals("${s.hud.score} of $old", 0, fanfares)
            s.step()
        }
        assertEquals("on the very word that beat it", 1, fanfares)
        repeat(4) { s.step() }
        assertEquals("never twice", 1, fanfares)
        // The saved run comes back already ahead of the old best.
        s.reopen(g)
        assertTrue(s.hud.score > old)
        repeat(3) { s.step() }
        assertEquals("not on resume either", 1, fanfares)
        // The next run has a higher bar, and one fanfare of its own.
        val higher = s.hud.score
        s.playAgain()
        g.settle()
        assertEquals(higher, s.best)
        while (s.hud.score <= higher) s.step()
        repeat(2) { s.step() }
        assertEquals(2, fanfares)
    }

    @Test fun aRunResumedShortOfTheBestCanStillBeatIt() {
        val g = graph("resumebest")
        val s = g.wordSession
        val old = g.past(5)
        s.switchMode(WordMode.ZEN)
        g.settle()
        s.step()
        assertTrue("${s.hud.score} of $old", s.hud.score <= old)
        s.reopen(g)
        while (s.hud.score <= old) s.step()
        assertEquals(1, fanfares)
    }

    // The idle hint

    private fun hinted(name: String, hint: SwapHint, mode: WordMode = WordMode.CLASSIC): AppGraph {
        val g = graph(name, mode)
        g.settings.update { it.copy(swapHint = hint) }
        pumpUntil("the setting") { g.wordSession.hintPending == (hint != SwapHint.OFF && mode != WordMode.CIPHER) }
        return g
    }

    private val WordSession.pointing get() = fx.hintCell >= 0

    @Test fun theHintWaitsAsLongAsItWasToldAndComesOnce() {
        for ((hint, wait) in listOf(SwapHint.FAST_8S to 8_000L, SwapHint.CALM_15S to 15_000L)) {
            val g = hinted("wait$hint", hint)
            val s = g.wordSession
            s.find(0)
            playOut { s.fx.run() }
            s.pressed()
            s.released()
            pass(wait - 50)
            assertFalse("$hint: too early", s.pointing)
            pass(100)
            assertEquals("$hint: where the first open word begins", s.word(s.open().first()).start, s.fx.hintCell)
            assertFalse("nothing else is pending", s.hintPending)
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

    @Test fun offNeverHintsAndCipherNeverGivesOneAway() {
        for ((hint, mode) in listOf(SwapHint.OFF to WordMode.CLASSIC, SwapHint.FAST_8S to WordMode.CIPHER, SwapHint.CALM_15S to WordMode.CIPHER)) {
            val g = hinted("$hint$mode", hint, mode)
            val s = g.wordSession
            s.pressed()
            s.released()
            s.find()
            playOut { s.fx.run() }
            assertFalse("$hint $mode", s.hintPending)
            pass(60_000)
            assertFalse("$hint $mode", s.pointing)
            assertEquals(-1f, s.fx.clockMs)
            g.setResumed(false)
        }
    }

    @Test fun everyModeWithoutPaidHintsHasTheFreeOne() {
        val g = hinted("modes", SwapHint.FAST_8S, WordMode.CIPHER)
        val s = g.wordSession
        for (mode in listOf(WordMode.ZEN, WordMode.DAILY, WordMode.BLITZ, WordMode.CLASSIC)) {
            s.switchMode(mode)
            g.settle()
            pumpUntil("$mode") { s.hintPending }
            pass(8_100)
            assertTrue("$mode", s.pointing)
            s.switchMode(WordMode.CIPHER)
            assertFalse(s.pointing)
            g.settle()
            pass(9_000)
            assertFalse("$mode, then CIPHER", s.pointing || s.hintPending)
        }
    }

    /** Whatever the player does, the old wait and the old glint are gone, and at most one new wait begins. */
    @Test fun everyActionTakesTheHintBack() {
        val g = hinted("actions", SwapHint.FAST_8S, WordMode.ZEN)
        val s = g.wordSession
        val acts = listOf<Triple<String, Boolean, () -> Unit>>(
            Triple("miss", true) { s.miss() },
            Triple("find", true) { s.find() },
            Triple("finger down", false) { s.pressed() },
            Triple("finger up", true) { s.released() },
            Triple("mode switch", true) {
                s.switchMode(if (s.mode == WordMode.ZEN) WordMode.CLASSIC else WordMode.ZEN)
                assertFalse("while the next board loads", s.hintPending || s.pointing)
                g.settle()
            },
            Triple("category", true) {
                s.switchCategory(if (s.category == WordCategory.NATURE) WordCategory.ARCANA else WordCategory.NATURE)
                assertFalse(s.hintPending || s.pointing)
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
            if (!waits && name != "run over") {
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
}
