package dev.dyna.nullblock.ui

import android.view.MotionEvent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.data.SwapHint
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.engine.SeedCode
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.ui.words.*
import dev.dyna.nullblock.words.*
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Real touches on the letter board, the magnet behind them, and proof that nothing runs once it is still. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class WordPlayfieldTest : GraphTest() {
    private val feedback = RecordingFeedback()

    /** [look] is in place before the screen opens, because a change of theme moves the test phone's bars. */
    private fun play(name: String, mode: WordMode = WordMode.CLASSIC, seed: Long = 21, look: (AppSettings) -> AppSettings = { it },
        block: Phone.(AppGraph, WordField) -> Unit) {
        WordModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        val graph = testGraph(name, feedback)
        graph.settings.update(look)
        graph.games.game = ActiveGame.WORDS
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the sessions") { graph.wordSession.engine != null && ActiveGame.entries.none { graph.live(it).busy } }
            graph.wordSession.startRun(wordInfo(mode, WordCategory.COSMOS, seed))
            pumpUntil("the seeded board") { !graph.wordSession.busy }
            idle(600)
            feedback.sounds.clear()
            feedback.haptics.clear()
            block(graph, letters(mode.size))
        }
    }

    private val AppGraph.board get() = wordSession.engine!!

    /** Drags [touch] from the middle of its anchor to [dx], [dy] cells away, in steps a real finger would make. */
    private fun WordTouch.pull(g: WordGeometry, dx: Float, dy: Float, steps: Int = 12): Int {
        val x = g.centerX(anchor)
        val y = g.centerY(anchor)
        return (1..steps).count { drag(g, x + dx * g.cell * it / steps, y + dy * g.cell * it / steps) }
    }

    @Test fun theMagnetFindsAllEightRaysAndKeepsThemUnderAShakyFinger() {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val random = Random(3)
        for (ray in WordDirection.entries) {
            val touch = WordTouch()
            val anchor = 44
            touch.press(anchor, 10)
            assertEquals(1, touch.length)
            assertNull(touch.direction)
            assertEquals("$ray: one tick per letter", 4, touch.pull(g, ray.dc * 4f, ray.dr * 4f))
            assertEquals(WordPath.of(10, anchor, ray, 5), touch.path)
            assertEquals(ray, touch.direction)
            // Up to 15 degrees and a third of a cell off, on the way there and back, it stays on its ray.
            repeat(200) {
                val turn = Math.toRadians(random.nextDouble(-15.0, 15.0))
                val far = random.nextDouble(2.0, 4.4)
                val dx = ray.dc * cos(turn) - ray.dr * sin(turn)
                val dy = ray.dc * sin(turn) + ray.dr * cos(turn)
                touch.drag(g, g.centerX(anchor) + (dx * far * g.cell).toFloat(), g.centerY(anchor) + (dy * far * g.cell).toFloat())
                assertEquals("$ray", ray, touch.direction)
            }
            // Backwards along itself, it gives letters back one at a time and ends as a tap.
            touch.pull(g, ray.dc * 4f, ray.dr * 4f)
            var letters = touch.length
            for (n in 40 downTo 0) {
                touch.drag(g, g.centerX(anchor) + ray.dc * g.cell * n / 10f, g.centerY(anchor) + ray.dr * g.cell * n / 10f)
                assertTrue(touch.length in letters - 1..letters)
                letters = touch.length
            }
            assertEquals(1, letters)
            touch.clear()
            assertFalse(touch.path.exists)
            assertEquals(0, touch.length)
        }
    }

    /** Eight sectors of 45 degrees. A held ray reaches a little into both neighbours, so no angle flickers. */
    @Test fun aRayIsHeldPastItsBorderAndLetGoOnce() {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val touch = WordTouch()
        touch.press(33, 10)
        fun at(degrees: Double, far: Double = 4.0): WordDirection? {
            touch.drag(g, g.centerX(33) + (cos(Math.toRadians(degrees)) * far * g.cell).toFloat(),
                g.centerY(33) + (sin(Math.toRadians(degrees)) * far * g.cell).toFloat())
            return touch.direction
        }
        assertEquals(WordDirection.E, at(0.0))
        assertEquals("the plain border is at 22.5", WordDirection.E, at(27.0))
        assertEquals(WordDirection.SE, at(29.0))
        assertEquals("and going back needs as much again", WordDirection.SE, at(18.0))
        assertEquals(WordDirection.E, at(16.0))
        // Resting on the border itself changes nothing, whichever ray came first.
        for (first in listOf(0.0, 45.0)) {
            val held = at(first)
            for (n in 0..60) assertEquals(held, at(22.5 + if (n % 2 == 0) 3.0 else -3.0))
        }
        // A short drag wobbles more and is held more firmly.
        at(0.0)
        assertEquals(WordDirection.E, at(32.0, 1.6))
        assertEquals(WordDirection.SE, at(34.0, 1.6))
        // A finger between two letters does not buzz either.
        at(0.0)
        var ticks = 0
        for (n in 0..60) if (touch.drag(g, g.centerX(33) + g.cell * (2.5f + if (n % 2 == 0) .08f else -.08f), g.centerY(33))) ticks++
        assertTrue("$ticks", ticks <= 1)
    }

    @Test fun thePathNeverLeavesTheBoard() {
        for (size in listOf(9, 10)) {
            val g = WordGeometry(size, 996f, 996f, 3f)
            for (anchor in 0 until size * size) for (n in 0 until 24) {
                val touch = WordTouch()
                touch.press(anchor, size)
                val turn = Math.toRadians(n * 15.0)
                touch.drag(g, g.centerX(anchor) + (cos(turn) * 3000).toFloat(), g.centerY(anchor) + (sin(turn) * 3000).toFloat())
                assertTrue("$anchor at ${n * 15}", touch.path.exists)
                assertTrue(touch.path.cells().all { it in 0 until size * size })
                val ray = touch.direction ?: continue
                assertTrue("the capsule holds every letter it counts", touch.reach >= touch.length - 1f && touch.reach <= g.room(anchor, ray))
                if (ray.degrees == n * 15f) assertEquals("pulled to the very edge", g.room(anchor, ray), touch.length - 1)
            }
            // The rim belongs to the outer letters, and nothing beyond it does.
            assertEquals(0, g.cellAt(g.wellLeft + 1, g.wellTop + 1))
            assertEquals(size * size - 1, g.cellAt(g.wellLeft + g.well - 1, g.wellTop + g.well - 1))
            assertEquals(-1, g.cellAt(g.wellLeft - 1, g.wellTop + 40))
            assertTrue("${g.cell / 3} dp", g.cell / 3 >= if (size == 9) 36 else 32)
        }
    }

    @Test fun everyWordInEveryDirectionCanBeSwipedFromEitherEnd() {
        val seen = mutableSetOf<Pair<WordDirection, Boolean>>()
        play("rays", WordMode.ZEN) { graph, f ->
            graph.settings.update { it.copy(wordFx = WordFxDensity.OFF) }
            var n = 0
            while (seen.size < 16) {
                check(n++ < 80) { "Missing ${WordDirection.entries.flatMap { listOf(it to true, it to false) } - seen}" }
                val puzzle = graph.board.puzzle
                val index = graph.board.open().firstOrNull { (puzzle.words[it].direction to (n % 2 == 0)) !in seen } ?: graph.board.open().first()
                val word = puzzle.words[index]
                val path = if (n % 2 == 0) word.path.reversed(10) else word.path
                val found = graph.board.words
                feedback.sounds.clear()
                feedback.haptics.clear()
                trace(f, path)
                assertEquals("$word waits for the finger to lift", found, graph.board.words)
                assertEquals("$word: a tick for every letter", word.text.length, feedback.sounds.count { it == Sfx.WORD_TICK })
                assertEquals(word.text.length, feedback.haptics.count { it == Haptic.GRID_TICK })
                lift(f, path.end)
                assertEquals("$word", found + 1, graph.board.words)
                assertEquals(n % 2 == 0, graph.board.lastFind.reversed)
                seen += word.direction to (n % 2 == 0)
            }
            assertEquals("not one of them went astray", 0, graph.board.falseSwipes)
        }
    }

    @Test fun aSlipIsNotAMistake() = play("slip") { graph, f ->
        val s = graph.wordSession
        // A tap, a lean inside the first letter, two letters, and three that were taken back.
        touch(MotionEvent.ACTION_DOWN, f.x(44), f.y(44))
        lift(f, 44)
        touch(MotionEvent.ACTION_DOWN, f.x(44), f.y(44))
        touch(MotionEvent.ACTION_MOVE, f.x(44) + f.g.cell * .5f, f.y(44) + f.g.cell * .1f)
        touch(MotionEvent.ACTION_UP, f.x(44) + f.g.cell * .5f, f.y(44) + f.g.cell * .1f)
        swipe(f, WordPath.of(10, 44, WordDirection.NE, 2))
        trace(f, noWord(graph.board.puzzle, 3))
        val start = noWord(graph.board.puzzle, 3).start
        touch(MotionEvent.ACTION_MOVE, f.x(start), f.y(start))
        lift(f, start)
        assertEquals(0, s.hud.falseSwipes)
        assertFalse(Sfx.WORD_INVALID in feedback.sounds || Haptic.DENIED in feedback.haptics)
        // The system takes the gesture away with a whole word lit.
        val word = graph.board.puzzle.words[0].path
        trace(f, word)
        lift(f, word.end, MotionEvent.ACTION_CANCEL)
        assertEquals(0 to 0, s.hud.found to s.hud.falseSwipes)
        // Three letters that spell nothing are a mistake, and say so.
        val nothing = noWord(graph.board.puzzle, 3)
        swipe(f, nothing)
        assertEquals(1, s.hud.falseSwipes)
        assertEquals(1, feedback.sounds.count { it == Sfx.WORD_INVALID })
        idle(400)
        assertEquals("brief", -1f, s.fx.clockMs)
        // A word that is already in the bank is neither.
        swipe(f, word)
        swipe(f, word)
        assertEquals(1 to 1, s.hud.found to s.hud.falseSwipes)
    }

    @Test fun swipingRecomposesNothing() {
        for (hud in listOf(LiveHudMode.OFF, LiveHudMode.NERD)) play("still$hud", WordMode.CIPHER) { graph, f ->
            graph.settings.update { it.copy(liveHud = hud) }
            idle(300)
            val board = letters(10)
            val before = recompositions
            touch(MotionEvent.ACTION_DOWN, board.x(0), board.y(0))
            // Out along the diagonal, round to the edge, and back in.
            for (n in 1..24) touch(MotionEvent.ACTION_MOVE, board.x(0) + f.g.cell * .35f * n, board.y(0) + f.g.cell * .35f * n)
            for (n in 1..16) touch(MotionEvent.ACTION_MOVE, board.x(9), board.y(9) - f.g.cell * .55f * n)
            for (n in 1..16) touch(MotionEvent.ACTION_MOVE, board.x(9) - f.g.cell * .5f * n, board.y(0))
            assertTrue("${feedback.sounds.size}", feedback.sounds.count { it == Sfx.WORD_TICK } > 15)
            println("WORD-DRAG $hud ${recompositions - before} recompositions over 56 moves")
            assertEquals("a swipe is drawing, not composition", before, recompositions)
            touch(MotionEvent.ACTION_CANCEL, board.x(1), board.y(0))
            assertEquals(before, recompositions)
        }
    }

    private data class Pill(val color: Color, val alpha: Float, val from: Offset, val size: Size, val style: DrawStyle, val turn: List<Float>)

    /** Writes down every pill, and which way it was turned when it was drawn. */
    private class Ledger(private val scope: CanvasDrawScope = CanvasDrawScope()) : DrawScope by scope {
        private val pills = mutableListOf<Pill>()

        init {
            scope.drawContext.canvas = Canvas(ImageBitmap(996, 996))
        }

        override fun drawRoundRect(color: Color, topLeft: Offset, size: Size, cornerRadius: CornerRadius, style: DrawStyle, alpha: Float,
            colorFilter: ColorFilter?, blendMode: BlendMode) {
            val turn = FloatArray(9)
            @Suppress("DEPRECATION") scope.drawContext.canvas.nativeCanvas.matrix.getValues(turn)
            pills += Pill(color, alpha, topLeft, size, style, turn.toList())
        }

        fun of(draw: DrawScope.() -> Unit): List<Pill> {
            pills.clear()
            draw()
            return pills.toList()
        }
    }

    /** Two words where the first begins on an end of the second, which is where a colour and a cell no longer tell them apart. */
    private fun sharing(puzzle: WordPuzzle): Pair<Int, Int>? = puzzle.words.indices.firstNotNullOfOrNull { a ->
        val at = puzzle.words[a].path.start
        puzzle.words.indices.firstOrNull { it != a && (puzzle.words[it].path.start == at || puzzle.words[it].path.end == at) }?.let { a to it }
    }

    /**
     * Ten words wear eight colours, so the ninth looks like the first and the tenth like the second.
     * [early] is found as number [nth], [late] eight finds after it, and its pill is caught half closed.
     */
    private fun assertBothPills(what: String, info: WordRunInfo, early: Int, late: Int, nth: Int, wave: Boolean = false) {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val art = WordArt(AppTheme.CATPPUCCIN_MOCHA.palette, g.cell, 3f)
        val ledger = Ledger()
        for (density in listOf(WordFxDensity.SUBTLE, WordFxDensity.RICH, WordFxDensity.HYPER)) for (backwards in listOf(false, true)) {
            val name = "$what $density ${if (backwards) "backwards" else "forwards"}"
            val game = WordEngine(info)
            val board = game.puzzle
            val rest = board.words.indices.filter { it != early && it != late }
            val order = rest.take(nth - 1) + early + rest.drop(nth - 1).take(7)
            for (i in order) assertEquals(WordSwipe.FOUND, game.find(i))
            assertEquals(name, nth - 1, game.slot(early))
            val before = order.associateWith { game.slot(it) }
            val fx = WordFxController(RecordingFeedback())
            fx.capture(game)
            assertEquals(WordSwipe.FOUND, game.find(late, backwards))
            fx.play(density, game.events, calm = info.mode == WordMode.ZEN)
            assertEquals("$name: the same colour again", nth - 1, fx.slot)
            assertEquals(name, late, fx.foundIndex)
            assertEquals(name, wave, !fx.settled)
            val now = fx.tier.lock / 2
            val drawn = ledger.of { if (wave) solvedMarks(fx.solved!!, fx, now, art, g) else marks(game, fx, now, art, g) }
            // Everything found before keeps its whole pill, and has it once.
            for ((i, slot) in before) for (part in ledger.of { foundPill(board.words[i].path, slot, 1f, art, g) })
                assertEquals("$name: ${board.words[i]}", 1, drawn.count { it == part })
            // What is left is the new pill. It closes with three strokes, or fades in with two.
            val closing = drawn - before.flatMap { (i, slot) -> ledger.of { foundPill(board.words[i].path, slot, 1f, art, g) } }.toSet()
            assertEquals("$name: one closing pill", if (density == WordFxDensity.SUBTLE) 2 else 3, closing.size)
            assertEquals("$name: all of it on the new word", setOf(ledger.of { foundPill(fx.found, fx.slot, 1f, art, g) }.first().turn),
                closing.map { it.turn }.toSet())
            fx.cancel()
            assertEquals(name, -1, fx.foundIndex)
        }
    }

    @Test fun aNinthWordLeavesTheFirstWithTheSameStartAlone() {
        fun WordRunInfo.index(text: String) = WordEngine(this).puzzle.words.indexOfFirst { it.text == text }.also { check(it >= 0) { text } }
        val daily = generateSequence(LocalDate.of(2026, 1, 1)) { it.plusDays(1) }.take(3000).map(WordRunInfo::daily)
            .first { it.seedCode == "NB-E087-185C-3FAA-FBB3" }
        val cipher = WordRunInfo(WordMode.CIPHER, SeedCode.decode("NB-0000-0000-0000-002A"), WordCategory.EVERYDAY)
        for ((info, a, b) in listOf(Triple(daily, "CATACOMB", "CHALICE"), Triple(cipher, "BASKET", "BUTTER"))) {
            val words = WordEngine(info).puzzle.words
            assertEquals(words[info.index(a)].path.start, words[info.index(b)].path.start)
            for ((early, late) in listOf(a to b, b to a)) for (nth in 1..2)
                assertBothPills("$early then $late from $nth", info, info.index(early), info.index(late), nth)
        }
    }

    @Test fun theWordThatClearsAWaveLeavesTheSecondWithTheSameStartAlone() {
        val zen = (1L..500L).asSequence().map { WordRunInfo(WordMode.ZEN, it, WordCategory.MIXED) }
            .mapNotNull { info -> sharing(WordEngine(info).puzzle)?.let { info to it } }.take(6).toList()
        assertEquals(6, zen.size)
        for ((info, pair) in zen) assertBothPills("wave ${info.seed}", info, pair.first, pair.second, nth = 2, wave = true)
    }

    /** Two finds in a row that are worth the same say the same, and still wear their own colours. */
    @Test fun aSecondFindWithTheSameCalloutWearsItsOwnColour() {
        for ((mode, density, wash) in listOf(Triple(WordMode.ZEN, WordFxDensity.RICH, .24f), Triple(WordMode.CLASSIC, WordFxDensity.HYPER, .34f))) {
            val length = if (mode == WordMode.ZEN) 5 else 6
            val seed = (1L..500L).first { n -> WordEngine(wordInfo(mode, WordCategory.COSMOS, n)).puzzle.words.count { it.text.length == length } >= 2 }
            play("twins$mode", mode, seed) { graph, f ->
                graph.settings.update { it.copy(wordFx = density) }
                idle(100)
                val s = graph.wordSession
                val p = graph.settings.settings.value.theme.palette
                val words = graph.board.puzzle.words
                val twins = words.indices.filter { words[it].text.length == length }.take(2)
                // Far enough into a streak that both of them are at the top of the multiplier.
                for (i in graph.board.open().filter { it !in twins }.take(4)) s.swipe(words[i].path, 100)
                val said = twins.map { i ->
                    swipe(f, words[i].path)
                    idle(200)
                    val callout = s.fx.callout!!
                    val text = bounds(callout.title, exact = true)
                    val pixel = render().getPixel(text.left.toInt() - 24, text.center.y.toInt())
                    val hue = p.wash(p.blocks[graph.board.slot(i)], wash).toArgb()
                    for (shift in listOf(0, 8, 16)) assertTrue("$mode ${words[i]}: ${Integer.toHexString(pixel)} is not ${Integer.toHexString(hue)}",
                        abs((pixel shr shift and 255) - (hue shr shift and 255)) <= 2)
                    callout to graph.board.slot(i)
                }
                assertEquals("word for word the same", said[0].first, said[1].first)
                assertNotEquals(said[0].second, said[1].second)
            }
        }
    }

    /** Frames requested over [ms] of doing nothing at all. */
    private fun Phone.idleFrames(ms: Long = 4000): Int {
        val before = frames.requested
        idle(ms)
        return frames.requested - before
    }

    @Test fun aStillBoardAsksForNoFrames() = play("idle") { graph, _ ->
        val s = graph.wordSession
        for (density in WordFxDensity.entries) for (mode in listOf(WordMode.CLASSIC, WordMode.DAILY, WordMode.ZEN, WordMode.CIPHER)) {
            graph.settings.update { it.copy(wordFx = density) }
            if (s.mode != mode) click(mode.name)
            pumpUntil("$mode") { !s.busy && s.mode == mode }
            idle(600)
            val f = letters(10)
            swipe(f, graph.board.puzzle.words[graph.board.open().first()].path)
            swipe(f, noWord(graph.board.puzzle))
            idle(2600)
            assertEquals("$density $mode", -1f, s.fx.clockMs)
            assertEquals("$density $mode", 0, idleFrames(1500))
            // A finger that rests on the board costs nothing either.
            touch(MotionEvent.ACTION_DOWN, f.x(12), f.y(12))
            touch(MotionEvent.ACTION_MOVE, f.x(34), f.y(34))
            // The letter it took in springs for a moment, and then it is just a finger.
            idle(400)
            assertEquals("$density $mode, held", 0, idleFrames(1500))
            touch(MotionEvent.ACTION_CANCEL, f.x(34), f.y(34))
            assertFalse(s.ticking)
        }
    }

    @Test fun blitzTicksOnlyWhileItsBoardIsOnScreen() = play("blitzidle", WordMode.BLITZ) { graph, _ ->
        val s = graph.wordSession
        assertTrue("ticking", idleFrames(2000) in 15..45)
        click("Seed and fairness")
        idle(900)
        assertFalse(s.ticking)
        assertEquals("under a sheet", 0, idleFrames())
        click("Close")
        idle(300)
        assertTrue(s.ticking)
        for (tab in listOf("TELEMETRY", "SETTINGS")) {
            click(tab)
            if (tab == "TELEMETRY") await("No finished runs here")
            idle(1500)
            assertEquals("behind $tab", 0, idleFrames())
        }
        click("PLAY")
        idle(300)
        graph.setResumed(false)
        idle(300)
        assertEquals("in the background", 0, idleFrames())
        graph.setResumed(true)
        for (game in listOf("BLOCK", "CRYSTAL")) {
            click(game)
            idle(900)
            assertEquals("behind $game", 0, idleFrames())
        }
        click("WORDS")
        idle(300)
        assertTrue(s.ticking)
        // Out of time, with nobody touching anything.
        idle(91_000)
        assertEquals(WordEndReason.TIME_UP, s.report!!.reason)
        assertTrue(shows("Time's up"))
        assertEquals("after the end", 0, idleFrames())
    }

    @Test fun theLastWordOfAWaveDealsTheNextUnderTheFinger() = play("wave", WordMode.ZEN) { graph, f ->
        val s = graph.wordSession
        while (graph.board.open().size > 1) {
            swipe(f, graph.board.puzzle.words[graph.board.open().first()].path)
            idle(300)
        }
        swipe(f, graph.board.puzzle.words[graph.board.open().single()].path)
        assertEquals(2, s.hud.wave)
        assertFalse("the solved board is still leaving", s.fx.settled)
        // Pressed at once: what the finger touches is what it sees and what the rules read.
        val next = graph.board.puzzle.words[0].path
        touch(MotionEvent.ACTION_DOWN, f.x(next.start), f.y(next.start))
        assertTrue(s.fx.settled)
        for (i in 1 until next.length) touch(MotionEvent.ACTION_MOVE, f.x(next[i]), f.y(next[i]))
        lift(f, next.end)
        assertEquals(11, s.hud.words)
        assertEquals(0, s.hud.falseSwipes)
    }

    @Test fun leavingTheBoardMidLightSilencesItAndDropsTheSwipe() = play("leave", WordMode.CIPHER) { graph, _ ->
        graph.settings.update { it.copy(wordFx = WordFxDensity.HYPER) }
        val s = graph.wordSession
        val exits = listOf<Pair<String, Phone.() -> Unit>>(
            "mode" to { click("ZEN") },
            "new run" to { s.playAgain() },
            "category" to { s.switchCategory(if (s.category == WordCategory.NATURE) WordCategory.ARCANA else WordCategory.NATURE) },
            "replay" to { s.replay(s.engine!!.info) },
            "reset" to { graph.resetAll { } },
            "other game" to { click("BLOCK") },
            "other game too" to { click("CRYSTAL") },
            "other tab" to { click("TELEMETRY") },
            "sheet" to { click("Seed and fairness") },
            "background" to { graph.setResumed(false) })
        for ((name, leave) in exits) {
            // A board whose last word crosses runes, so there is plenty of light and sound still owed.
            s.startRun(WordRunInfo(WordMode.CIPHER, 14, WordCategory.COSMOS))
            pumpUntil("a fresh board") { !s.busy }
            idle(300)
            val f = letters(10)
            while (graph.board.open().size > 1) s.swipe(graph.board.puzzle.words[graph.board.open().first()].path, 100)
            s.swipe(graph.board.puzzle.words[graph.board.open().single()].path, 100)
            idle(60)
            assertTrue("$name: playing", s.fx.clockMs >= 0f && s.fx.shards.count > 0)
            feedback.sounds.clear()
            leave()
            assertEquals(name, -1f, s.fx.clockMs)
            assertEquals(name, 0f, s.fx.durationMs)
            assertNull(name, s.fx.callout)
            assertEquals(name, 0, s.fx.shards.count)
            pumpUntil(name) { ActiveGame.entries.none { graph.live(it).busy } }
            idle(2500)
            assertEquals("$name is silent", emptyList<Sfx>(), feedback.sounds)
            graph.setResumed(true)
            if (name == "sheet") click("Close")
            click("PLAY")
            click("WORDS")
            idle(600)
            assertTrue(name, s.active)
            // The same with a finger still down on a board that is about to go.
            if (name in listOf("new run", "category", "replay")) {
                s.startRun(WordRunInfo(WordMode.CIPHER, 14, WordCategory.COSMOS))
                pumpUntil("a board to hold") { !s.busy }
                idle(100)
                val word = graph.board.puzzle.words[0].path
                trace(f, word)
                leave()
                pumpUntil("$name with a finger down") { !s.busy }
                idle(50)
                lift(f, word.end)
                assertEquals("$name: that swipe was for another board", 0 to 0, s.hud.words to s.hud.falseSwipes)
            }
        }
    }

    // Juice and the idle hint

    /** Letters spring under a finger for a few frames each, and none of it is composition. */
    @Test fun aLetterSpringsAndSettlesUnderTheFinger() = play("spring") { graph, f ->
        for (juice in JuiceLevel.entries) {
            graph.settings.update { it.copy(juice = juice) }
            idle(600)
            val before = recompositions
            touch(MotionEvent.ACTION_DOWN, f.x(20), f.y(20))
            touch(MotionEvent.ACTION_MOVE, f.x(21), f.y(21))
            val frames = idleFrames(1000)
            if (juice == JuiceLevel.CALM) assertEquals("CALM only lights up", 0, frames)
            else assertTrue("$juice: $frames frames", frames in 5..40)
            assertEquals("$juice: and then the finger just rests", 0, idleFrames(2000))
            assertEquals("$juice", before, recompositions)
            touch(MotionEvent.ACTION_CANCEL, f.x(21), f.y(21))
            assertEquals("$juice", 0, idleFrames(1000))
        }
    }

    @Test fun everyJuiceComesToACompleteRest() = play("juice", WordMode.ZEN) { graph, _ ->
        val s = graph.wordSession
        for (juice in JuiceLevel.entries) {
            graph.settings.update { it.copy(juice = juice, wordFx = WordFxDensity.HYPER) }
            // The last find clears the wave, so its badge jumps along.
            val wave = s.hud.wave
            while (s.hud.wave == wave) {
                swipe(letters(10), graph.board.puzzle.words[graph.board.open().first()].path)
                idle(120)
            }
            idle(3400)
            assertEquals("$juice", -1f, s.fx.clockMs)
            assertEquals("$juice", 0, idleFrames(2000))
        }
    }

    @Test fun theIdleHintIsOneBurstOfFramesInAnHourOfNone() = play("hint") { graph, f ->
        val s = graph.wordSession
        graph.settings.update { it.copy(swapHint = SwapHint.FAST_8S) }
        idle(50)
        assertTrue(s.hintPending)
        assertEquals("waiting costs nothing", 0, idleFrames(7000))
        idle(1100)
        assertEquals(graph.board.puzzle.words[0].path.start, s.fx.hintCell)
        val shown = idleFrames(3000)
        assertTrue("$shown frames", shown in 30..70)
        assertEquals("and never again", 0, idleFrames(60_000))
        touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
        touch(MotionEvent.ACTION_CANCEL, f.x(27), f.y(27))
        idle(8200)
        assertTrue(s.fx.hintCell >= 0)
        touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
        assertEquals("gone under the finger", -1 to -1f, s.fx.hintCell to s.fx.clockMs)
        assertFalse(s.hintPending)
        idle(400)
        assertEquals("a resting finger holds it back", 0, idleFrames(20_000))
        touch(MotionEvent.ACTION_CANCEL, f.x(27), f.y(27))
        assertTrue(s.hintPending)
        idle(8200)
        assertTrue(s.fx.hintCell >= 0)
        click("Seed and fairness")
        assertEquals("a glint does not play on under a sheet", -1f, s.fx.clockMs)
        idle(900)
        assertEquals(0, idleFrames(20_000))
    }

    /** Spring, closing pill, cheer and glint, each drawn all the way through by a warm renderer. */
    @Test fun juiceDrawsWithoutAllocating() {
        val g = WordGeometry(10, 996f, 996f, 3f)
        val art = WordArt(AppTheme.CATPPUCCIN_LATTE.palette, g.cell, 3f)
        val meter = DrawMeter(Canvas(DrawMeter.Paper()))
        val game = WordEngine(wordInfo(WordMode.CLASSIC, WordCategory.COSMOS, 21))
        val grid = game.puzzle.grid
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        var nanos = 0L
        fun until(condition: () -> Boolean) {
            while (!condition()) {
                clock.sendFrame(nanos)
                nanos += 8_000_000
                check(nanos < 9_000_000_000L) { "It never came" }
            }
        }

        val touch = WordTouch()
        val job = scope.launch { touch.animate() }
        touch.press(44, 10, JuiceLevel.JUICY)
        touch.pull(g, 3f, 0f, 3)
        repeat(6) { clock.sendFrame(nanos.also { nanos += 8_000_000 }) }
        assertTrue(touch.springOf(3) in 0.05f..0.6f && touch.trailOf(1) < 1f)
        meter.assertFree("words springing letters") {
            capsule(touch, art, g)
            fingertip(touch, grid, art, g)
            spell(touch.path, touch.direction, grid, art.letters, art.palette, art.edge, 1.2f)
        }
        job.cancel()

        val fx = WordFxController(feedback)
        fx.capture(game)
        assertEquals(WordSwipe.FOUND, game.find(0))
        fx.play(WordFxDensity.HYPER, game.events, false, JuiceLevel.JUICY, 9_000)
        val run = scope.launch { fx.run() }
        until { fx.clockMs > fx.tier.lock }
        val shut = fx.tier.lock
        meter.assertFree("words closing pill and hopping letters") {
            marks(game, fx, shut + it, art, g)
            hoppingLetters(fx, it * 2f, grid, art, g)
        }
        until { fx.cheer != null && fx.clockMs > fx.cheer!!.atMs + 100f }
        val now = fx.clockMs
        assertTrue((0 until fx.shards.count).any { !fx.shards.twinkle[it] })
        meter.assertFree("words confetti and new best, ${fx.shards.count} pieces") { drawWordLight(fx, now + it * .4f, art, g) }
        run.cancel()
        fx.cancel()
        fx.hint(WordFxDensity.RICH, grid, 44, JuiceLevel.JUICY)
        meter.assertFree("words idle hint") { drawWordLight(fx, it * 3.7f, art, g) }

        // ARCADE: letters that leave the page, come down on it, and take a bow.
        fx.cancel()
        fx.capture(game)
        assertEquals(WordSwipe.FOUND, game.find(1))
        fx.play(WordFxDensity.HYPER, game.events, false, JuiceLevel.ARCADE)
        meter.assertFree("words leaping letters") {
            marks(game, fx, it * 2.5f, art, g)
            hoppingLetters(fx, it * 2.5f, grid, art, g)
        }
        fx.cancel()
        fx.arrive(WordFxDensity.HYPER, JuiceLevel.ARCADE)
        // The paper takes letters without counting them, so each frame signs with a stroke.
        meter.assertFree("words dropping letters") {
            drawRect(Color.Unspecified)
            dealLetters(fx, 60f + it, grid, art, g)
        }
        fx.cancel()
        fx.bow(WordFxDensity.HYPER, JuiceLevel.ARCADE)
        meter.assertFree("words bow") {
            drawRect(Color.Unspecified)
            hoppingLetters(fx, it * 2f, grid, art, g)
        }
    }

    // Pictures of moments that only exist for a few frames.

    @Test fun captureAJuicyFind() = play("find",
        look = { it.copy(theme = AppTheme.CATPPUCCIN_LATTE, juice = JuiceLevel.JUICY, wordFx = WordFxDensity.HYPER) }) { graph, f ->
        val fx = graph.wordSession.fx
        for (i in graph.board.open().take(3)) {
            swipe(f, graph.board.puzzle.words[i].path)
            idle(2500)
        }
        assertEquals(3, graph.wordSession.hud.found)
        // The longest word there is, so that the wave through its letters has room to show.
        val path = graph.board.open().map { graph.board.puzzle.words[it].path }.maxBy { it.length }
        trace(f, path)
        png("v4_words_letter_spring")
        lift(f, path.end)
        while (fx.clockMs < fx.tier.lock + 16f) idle(8)
        assertTrue(fx.pillMs >= 0f)
        png("v4_words_juicy_find")
    }

    @Test fun captureTheIdleHint() = play("hintshot", look = { it.copy(theme = AppTheme.OCEAN_BREEZE, swapHint = SwapHint.FAST_8S) }) { graph, _ ->
        val fx = graph.wordSession.fx
        while (fx.hintCell < 0) idle(16)
        while (fx.clockMs < 200f) idle(8)
        png("v4_words_swap_hint")
    }

    /** Hitting an exact tie with the prior best keeps "Best X" until a later word strictly passes it. */
    @Test fun anExactTieDoesNotShowNewBestUntilPassed() = play("word_tie") { graph, f ->
        val s = graph.wordSession
        s.startRun(wordInfo(WordMode.CLASSIC, WordCategory.NATURE, 21))
        pumpUntil("past run") { !s.busy }
        assertEquals(WordSwipe.FOUND, s.swipe(graph.board.puzzle.words[0].path, 0L))
        val tieScore = s.hud.score
        s.forfeit()
        pumpUntil("forfeit") { !s.busy }
        runBlocking { graph.wordTelemetry.flush() }

        s.startRun(wordInfo(WordMode.CLASSIC, WordCategory.NATURE, 21))
        pumpUntil("word tie run") { !s.busy }
        idle(200)
        assertEquals(tieScore, s.priorBest)
        feedback.sounds.clear()

        assertEquals(WordSwipe.FOUND, s.swipe(graph.board.puzzle.words[0].path, 0L))
        idle(2500)
        assertEquals(tieScore, s.hud.score)
        assertFalse("exact tie must not claim New best", shows("New best"))
        assertTrue(shows("Best "))
        assertEquals(0, feedback.sounds.count { it == Sfx.NEW_BEST })

        assertEquals(WordSwipe.FOUND, s.swipe(graph.board.puzzle.words[1].path, 0L))
        idle(2500)
        assertTrue(s.hud.score > tieScore)
        assertTrue("passing priorBest shows New best", shows("New best"))
        assertEquals(1, feedback.sounds.count { it == Sfx.NEW_BEST })
    }
}
