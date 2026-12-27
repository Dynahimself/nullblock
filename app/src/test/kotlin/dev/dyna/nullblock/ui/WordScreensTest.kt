package dev.dyna.nullblock.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.ui.stats.WordLabState
import dev.dyna.nullblock.ui.words.*
import dev.dyna.nullblock.words.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Renders every key state of Words at 1080 by 2400 from real engine and database content. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class WordScreensTest : GraphTest() {
    private fun words(name: String, mode: WordMode, category: WordCategory = WordCategory.MIXED, clock: (() -> Long)? = null,
        feedback: RecordingFeedback = RecordingFeedback()): AppGraph {
        val graph = if (clock == null) testGraph(name, feedback) else testGraph(name, feedback, clock)
        graph.games.game = ActiveGame.WORDS
        with(WordModeMemory(RuntimeEnvironment.getApplication())) {
            this.mode = mode
            this.category = category
        }
        return graph
    }

    /** One finished run, so the best score line has something to say. */
    private fun past(graph: AppGraph, mode: WordMode) {
        val game = WordEngine(wordInfo(mode, WordCategory.MIXED, 77))
        WordBot(4, .95).play(graph, game, 12)
        if (!game.isOver) game.forfeit()
        graph.wordTelemetry.checkpoint(game)
    }

    private fun begun(graph: AppGraph, mode: WordMode, category: WordCategory, finds: Int, seed: Long = 9): WordEngine {
        val game = WordEngine(WordRunInfo(mode, seedOf(seed), category))
        WordBot(8, .8).play(graph, game, finds)
        return game
    }

    private fun open(graph: AppGraph, block: Phone.() -> Unit) {
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved words") { graph.wordSession.engine != null && !graph.wordSession.busy }
            idle(600)
            block()
        }
    }

    /** Text that has been cut off or pushed off the page would sit outside these. */
    private fun Phone.fits(vararg texts: String) {
        for (text in texts) {
            assertTrue("$text is not on screen. Visible: ${texts()}", shows(text))
            val b = bounds(text)
            assertTrue("$text at $b", b.left >= 0 && b.right <= 1080 && b.top >= 84 && b.bottom <= 2400)
            assertTrue("$text has no size: $b", b.width > 8 && b.height > 8)
        }
    }

    @Test fun classicAndASwipeInFlight() {
        val graph = words("wordclassic", WordMode.CLASSIC, WordCategory.COSMOS)
        past(graph, WordMode.CLASSIC)
        begun(graph, WordMode.CLASSIC, WordCategory.COSMOS, 4)
        graph.settings.update { it.copy(liveHud = LiveHudMode.MINIMAL) }
        open(graph) {
            val s = graph.wordSession
            fits("BLOCK", "CRYSTAL", "WORDS", "CLASSIC", "DAILY", "ZEN", "BLITZ", "CIPHER", "Found 4 of 10", "COSMOS", "WPM", "ACC", "Streak")
            val puzzle = s.engine!!.puzzle
            fits(*puzzle.words.map { it.text }.toTypedArray())
            png("words_classic")
            // Half way through a diagonal, with the finger between two letters.
            val f = letters(10)
            val word = puzzle.words.indices.filter { !s.engine!!.isFound(it) && puzzle.words[it].direction.isDiagonal }
                .maxBy { puzzle.words[it].text.length }.let { puzzle.words[it].path }
            val before = recompositions
            val end = word[word.length - 2]
            drag(f.x(word.start), f.y(word.start), f.x(end) + word.direction.dc * f.g.cell * .3f, f.y(end) + word.direction.dr * f.g.cell * .3f, 14)
            assertEquals("a swipe is drawing, not composition", before, recompositions)
            png("words_swipe_live")
            touch(MotionEvent.ACTION_CANCEL, f.x(end), f.y(end))
            assertEquals(4, s.hud.found)
            // Against the grain, the slot says so with an arrow.
            trace(f, puzzle.words.first { it.direction.isHorizontal || it.direction.isVertical }.path.let { if (it.direction.isReverse) it else it.reversed(10) })
            png("extra_words_swipe_reversed")
            touch(MotionEvent.ACTION_CANCEL, f.x(0), f.y(0))
        }
    }

    @Test fun cipherClues() {
        val graph = words("wordcipher", WordMode.CIPHER, WordCategory.SYSTEMS)
        past(graph, WordMode.CIPHER)
        val game = begun(graph, WordMode.CIPHER, WordCategory.SYSTEMS, 2, seed = 14)
        rewriteWords(graph, game) { it.copy(charge = 100, reveals = List(10) { 0 }) }
        open(graph) {
            val s = graph.wordSession
            fits("Found 2 of 10", "PING", "WORD", "SWEEP", "35", "55", "80", "Surge 100 of 100", "SYSTEMS")
            assertFalse("words stay hidden", s.engine!!.open().any { shows(s.engine!!.puzzle.words[it].text) })
            png("extra_words_cipher_full")
            assertTrue(listOf("PING", "WORD", "SWEEP").all { enabled(it) })
            val open = s.engine!!.open()
            // One of each hint, with the meter topped up in between.
            click("PING")
            idle(900)
            assertEquals(65, s.hud.charge)
            assertTrue("65 buys two of the three", enabled("PING") && enabled("WORD") && !enabled("SWEEP"))
            rewriteLive(graph, 100)
            click(s.engine!!.puzzle.words[open[1]].clue)
            assertEquals(open[1], s.aim)
            click("WORD")
            idle(900)
            assertTrue(shows(s.engine!!.puzzle.words[open[1]].text))
            assertTrue("45 buys one", enabled("PING") && !enabled("WORD") && !enabled("SWEEP"))
            rewriteLive(graph, 100)
            click(s.engine!!.puzzle.words[open[2]].clue)
            click("SWEEP")
            idle(160)
            png("words_cipher_clues")
            idle(1200)
            assertEquals("no hint finds a word", 2, s.hud.found)
            assertFalse("20 buys nothing", enabled("PING") || enabled("WORD") || enabled("SWEEP"))
            // Three hinted clues, and enough of the next one to show that the list goes on.
            val bank = bounds("Surge ").top
            assertTrue("${bounds(s.engine!!.puzzle.words[open[2]].clue)} above $bank", bounds(s.engine!!.puzzle.words[open[2]].clue).bottom < bank)
            val peek = bounds(s.engine!!.puzzle.words[open[3]].clue)
            assertTrue("$peek", peek.height >= 36f)
            assertTrue("${letters(10).g.cell}", letters(10).g.cell >= 95f)
            png("extra_words_cipher_hints")
            // A word through a rune pays double and lights it.
            graph.settings.update { it.copy(wordFx = WordFxDensity.HYPER) }
            val puzzle = s.engine!!.puzzle
            val rune = s.engine!!.open().firstOrNull { i -> (0 until puzzle.words[i].path.length).any { puzzle.isBonus(puzzle.words[i].path[it]) } }
            if (rune != null) {
                swipe(letters(10), puzzle.words[rune].path)
                idle(150)
                png("extra_words_rune")
            }
        }
    }

    /** Fills the meter of the board being played, through the database and back. */
    private fun Phone.rewriteLive(graph: AppGraph, charge: Int) {
        val s = graph.wordSession
        val live = s.engine!!
        s.switchMode(WordMode.ZEN)
        pumpUntil("zen") { !s.busy }
        rewriteWords(graph, live) { it.copy(charge = charge) }
        s.switchMode(WordMode.CIPHER)
        pumpUntil("cipher") { !s.busy && s.mode == WordMode.CIPHER }
        idle(200)
    }

    @Test fun blitz() {
        val graph = words("wordblitz", WordMode.BLITZ)
        open(graph) {
            val s = graph.wordSession
            s.startRun(WordRunInfo(WordMode.BLITZ, seedOf(12)))
            pumpUntil("the run") { !s.busy }
            idle(31_000)
            val f = letters(9)
            for (n in 1..3) {
                idle(1800)
                swipe(f, s.engine!!.puzzle.words[s.engine!!.open().first()].path)
            }
            idle(220)
            fits("Found 3 of 8", "×2.25")
            png("words_blitz")
        }
    }

    @Test fun hyperFxAndAWaveChange() {
        val graph = words("wordhyper", WordMode.ZEN)
        graph.settings.update { it.copy(wordFx = WordFxDensity.HYPER) }
        open(graph) {
            val s = graph.wordSession
            s.startRun(WordRunInfo(WordMode.CLASSIC, seedOf(9), WordCategory.ARCANA))
            pumpUntil("the run") { !s.busy }
            idle(300)
            val f = letters(10)
            for (n in 0 until 6) {
                swipe(f, s.engine!!.puzzle.words[n].path)
                idle(if (n < 5) 700 else 130)
            }
            assertEquals(10, s.engine!!.lastFind.multiplierQuarters)
            assertTrue(shows("BLAZING ×2.5!"))
            assertTrue("over the board, never over its letters", bounds("BLAZING ×2.5!").bottom <= bounds("Letter board").top)
            assertTrue("${s.fx.shards.count}", s.fx.shards.count > 15)
            png("words_hyper_fx")
            idle(3000)
            assertEquals(-1f, s.fx.clockMs)
            // The last word of a wave: the solved board dissolves before the next one lands.
            s.startRun(WordRunInfo(WordMode.ZEN, seedOf(5), WordCategory.NATURE))
            pumpUntil("zen") { !s.busy }
            idle(300)
            while (s.hud.wave == 1) {
                swipe(letters(10), s.engine!!.puzzle.words[s.engine!!.open().first()].path)
                if (s.hud.wave == 1) idle(500)
            }
            assertFalse(s.fx.settled)
            pumpUntil("half dissolved") { s.fx.clockMs > s.fx.clearedAt + 130 }
            png("extra_words_wave_dissolve")
            assertTrue(shows("WAVE 1 CLEARED!"))
            assertEquals("in the middle", 540f, bounds("WAVE 1 CLEARED!").center.x, 2f)
            idle(3000)
            assertTrue(s.fx.settled)
            fits("Wave 2", "FINISH", "Found 0 of 10")
            png("extra_words_zen")
            click("FINISH")
            click("END RUN")
            idle(1200)
            assertTrue(shows("Zen complete"))
            png("extra_words_zen_complete")
        }
    }

    @Test fun amoledNerdAndTheOtherThemes() {
        val graph = words("wordamoled", WordMode.DAILY)
        graph.settings.update { it.copy(theme = AppTheme.AMOLED_BLACK, liveHud = LiveHudMode.NERD) }
        open(graph) {
            val s = graph.wordSession
            val f = letters(10)
            for (n in 0 until 5) {
                idle(1300L + 700 * n)
                swipe(f, s.engine!!.puzzle.words[n * 2].path)
            }
            swipe(f, noWord(s.engine!!.puzzle))
            idle(900)
            fits("FOUND", "MISS", "STREAK", "WPM", "AVG", "NB-")
            png("words_amoled")
            graph.settings.update { it.copy(theme = AppTheme.HIGH_CONTRAST) }
            idle(100)
            png("extra_words_contrast")
            graph.settings.update { it.copy(theme = AppTheme.NORD_SLATE, liveHud = LiveHudMode.OFF) }
            idle(100)
            png("extra_words_nord")
        }
    }

    @Test fun gameOverAndBack() {
        var now = 0L
        val graph = words("wordover", WordMode.CLASSIC, WordCategory.PHILOSOPHY, { now })
        past(graph, WordMode.CLASSIC)
        begun(graph, WordMode.CLASSIC, WordCategory.PHILOSOPHY, 9, seed = 21)
        open(graph) {
            val s = graph.wordSession
            now += 2400
            swipe(letters(10), s.engine!!.puzzle.words[s.engine!!.open().single()].path)
            assertEquals(WordEndReason.ALL_FOUND, s.report!!.reason)
            idle(260)
            val played = bounds("Letter board")
            png("extra_words_solved")
            idle(4000)
            fits("Puzzle complete", "PLAY AGAIN", "REPLAY SEED", "INSPECT RUN", "DISMISS", "Words", "False swipes", "Words / min", "Accuracy",
                "Avg find", "Active time", "CLASSIC", "PHILOSOPHY")
            png("words_game_over")
            click("DISMISS")
            idle(300)
            fits("RESULTS", "PLAY AGAIN", "Found 10 of 10")
            assertEquals("the board stays where it was", played, bounds("Letter board"))
            png("extra_words_finished")
            // Asked for, the card is there at once. Only the first time does it wait for the light.
            click("RESULTS")
            idle(200)
            fits("Puzzle complete", "Best streak", "INSPECT RUN")
            click("INSPECT RUN")
            await("Find by find")
            assertTrue(shows("Run post-mortem"))
        }
    }

    @Test fun telemetry() {
        val graph = words("wordlab", WordMode.CLASSIC)
        fillWordHistory(graph)
        open(graph) {
            click("TELEMETRY")
            await("Score distribution")
            fits("BLOCK", "CRYSTAL", "WORDS", "Export JSON", "Export CSV", "PHILOSOPHY", "EVERYDAY", "MIXED", "OVERVIEW", "COMPASS",
                "CADENCE", "MASTERY", "RUNS", "TODAY", "30D")
            png("words_telemetry_overview")
            click("COMPASS")
            await("Reading compass")
            fits("Reading speed by direction", "is your blind spot", "Direction", "Found", "Share", "Median", "Ch/s", "Rev")
            png("words_telemetry_compass")
            click("CADENCE")
            await("Your day")
            fits("Time to find", "words a minute", "of swipes are words", "false swipes")
            png("extra_words_cadence")
            click("MASTERY")
            await("Speed by word length")
            fits("Systems", "Cosmos", "Nature", "Philosophy", "Arcana", "Everyday")
            png("words_telemetry_mastery")
            click("RUNS")
            await("wpm")
            png("extra_words_runs")
            click("PHILOSOPHY")
            click("30D")
            idle(900)
            // One tap to either other game's numbers and back.
            click("BLOCK")
            await("No finished runs here")
            click("CRYSTAL")
            await("No finished runs here")
            click("WORDS")
            idle(600)
            assertTrue("the filters were kept", selected("PHILOSOPHY") && selected("30D"))
        }
        val run = runBlocking { graph.wordTelemetry.runs() }.first { it.mode == WordMode.CIPHER && it.words in 5..9 && it.hintsUsed > 0 }
        val lab = WordLabState().apply { openRun = run.runId }
        onPhone({ NullBlockRoot(graph, Tab.TELEMETRY, wordLab = lab) }) {
            await("Find by find")
            fits("Final board", "Dashed", "NB-")
            png("words_post_mortem")
            click("REPLAY SEED")
            pumpUntil("the replay") { !graph.wordSession.busy && graph.wordSession.engine?.words == 0 }
            idle(300)
            assertEquals(WordMode.CIPHER, graph.wordSession.mode)
            assertEquals(run.category, graph.wordSession.engine!!.info.category)
            assertEquals(run.seedCode, graph.wordSession.engine!!.info.seedCode)
            assertEquals(ActiveGame.WORDS, graph.games.game)
            assertTrue(shows("Letter board"))
        }
    }

    /** A hinted row holds the clue and the word on one line, for all 659 of them. */
    @Test fun everyClueFitsBesideItsWord() {
        fun pen(face: Typeface) = Paint().apply {
            typeface = face
            textSize = 33f
        }
        val clue = pen(Typeface.create(Typeface.DEFAULT, 500, false))
        val word = pen(Typeface.create(Typeface.MONOSPACE, 700, false))
        // The card, less its padding, the length, the dot and three gaps.
        val room = (360 - 28 - 22 - 15 - 4 - 24) * 3f
        val widest = WordDictionary.all.maxBy { clue.measureText(it.clue) + word.measureText(it.text) }
        val needs = clue.measureText(widest.clue) + word.measureText(widest.text)
        println("WORD-CLUE widest ${widest.text}: $needs of $room px")
        assertTrue("$widest needs $needs of $room", needs <= room)
    }

    @Test fun sheets() {
        val graph = words("wordsheets", WordMode.CLASSIC)
        open(graph) {
            click("New run")
            idle(400)
            fits("START RANDOM SEED", "MIXED", "SYSTEMS", "COSMOS", "NATURE", "PHILOSOPHY", "ARCANA", "EVERYDAY")
            click("ARCANA")
            click("CIPHER")
            assertTrue(shows("Clues instead of words"))
            png("extra_words_new_run")
            click("DAILY")
            assertTrue("the calendar chooses", shows("Today is about") && !shows("EVERYDAY"))
            click("CIPHER")
            click("START RANDOM SEED")
            pumpUntil("the run") { !graph.wordSession.busy }
            idle(500)
            assertEquals(WordCategory.ARCANA, graph.wordSession.engine!!.info.category)
            assertEquals(WordMode.CIPHER, graph.wordSession.mode)
            click("Seed and fairness")
            idle(400)
            for (text in listOf("SplitMix64", "659 words", "shuffled bag", "J, Q, X or Z", "exactly 40 points", "×2.5", "+0.75×", "+12s", "×1.5",
                "Ping", "Sweep", "False swipes", "you still swipe it", "marked as hinted")) assertTrue(text, shows(text))
            png("extra_words_fairness")
            click("Close")
            // From Settings, any game's rules, whichever is being played.
            click("SETTINGS")
            idle(200)
            click("DATA")
            click("FAIRNESS AND SCORING")
            idle(400)
            click("CRYSTAL")
            assertTrue(shows("Match 4 in a row"))
            click("BLOCK")
            assertTrue(shows("Weighted shapes"))
            click("WORDS")
            assertTrue(shows("659 words"))
            png("extra_words_fairness_switcher")
        }
    }
}
