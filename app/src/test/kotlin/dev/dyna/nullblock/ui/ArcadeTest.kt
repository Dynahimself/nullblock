package dev.dyna.nullblock.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.ui.game.*
import dev.dyna.nullblock.ui.settings.MotionPreset
import dev.dyna.nullblock.ui.settings.motionNote
import dev.dyna.nullblock.words.*
import java.io.File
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** What JuiceLevel.ARCADE adds: that it is seen, that it ends, and that it is never in the way. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ArcadeTest : GraphTest() {
    private val feedback = RecordingFeedback()

    private fun arcade(s: AppSettings) =
        s.copy(juice = JuiceLevel.ARCADE, fxIntensity = FxIntensity.FULL, crystalFx = CrystalFxDensity.HYPER, wordFx = WordFxDensity.HYPER)

    private fun play(name: String, game: ActiveGame = ActiveGame.BLOCK, look: (AppSettings) -> AppSettings = { it },
        block: Phone.(AppGraph) -> Unit) {
        val graph = testGraph(name, feedback)
        graph.settings.update { look(arcade(it)) }
        graph.games.game = game
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the sessions") { ActiveGame.entries.none { graph.live(it).busy } && graph.session.engine != null }
            idle(900)
            block(graph)
        }
    }

    /** One motion in a single picture: a frame at or just after each of [times] on its own clock, side by side. */
    private fun Phone.film(name: String, times: List<Int>, top: Float = 0f, bottom: Float = 1f, columns: Int = 4, clock: () -> Float) {
        val from = Rect(0, (height * top).toInt(), width, (height * bottom).toInt())
        val w = width / 2
        val h = from.height() / 2
        val gap = 12
        val sheet = Bitmap.createBitmap(columns * (w + gap) - gap, (times.size + columns - 1) / columns * (h + gap) - gap, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((n, at) in times.withIndex()) {
            // Drawing takes a frame of its own.
            while (clock() < at - 16) {
                assertTrue("$name was over before $at", clock() >= 0f || at <= 16)
                idle(8)
            }
            val x = n % columns * (w + gap)
            val y = n / columns * (h + gap)
            canvas.drawBitmap(render(), from, RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat()), paint)
        }
        File(System.getProperty("screenshots"), "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use {
            check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    /** A board where a 3×3 square into the middle closes three rows, on a streak of three. */
    private fun ready(graph: AppGraph, mode: GameMode = GameMode.PURE) {
        val game = GameEngine(RunInfo(mode, 21))
        Bot(3, .9).play(graph, game, 6)
        runBlocking { graph.telemetry.flush() }
        rewriteSession(graph, game) { s ->
            val board = BoardState()
            fun put(row: Int, col: Int, hue: Int) = board.setCell(row * 8 + col, hue.toByte(), SpecialTileType.NONE, 0)
            for (r in 3..5) for (c in 0..7) if (c !in 3..5) put(r, c, (c + r) % 8)
            for ((r, c) in listOf(0 to 0, 0 to 1, 1 to 0, 2 to 1, 6 to 2, 6 to 3, 7 to 2, 7 to 3, 7 to 6, 7 to 7, 6 to 7, 1 to 6)) put(r, c, (r * 2 + c) % 8)
            s.copy(board = board, comboStreak = 3, streakMovesRemaining = 2,
                tray = listOf(TrayPiece(PieceCatalog["SQUARE_3x3"]), TrayPiece(PieceCatalog["TROMINO_1x3"]), TrayPiece(PieceCatalog["TROMINO_1x3"])))
        }
    }

    private fun Phone.lineUp(f: Field, slot: Int, def: PieceDef, at: Int, steps: Int = 12) =
        drag(f.slotX(slot), f.slotY, f.fingerX(def, at), f.fingerY(def, at), steps)

    @Test fun filmABlockClear() {
        for ((name, theme) in listOf("mocha" to AppTheme.CATPPUCCIN_MOCHA, "sakura" to AppTheme.SAKURA_CREAM)) {
            val graph = testGraph("block_$name", feedback)
            graph.settings.update { arcade(it).copy(theme = theme) }
            ready(graph)
            graph.setResumed(true)
            graph.start()
            onPhone({ NullBlockRoot(graph) }) {
                pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
                idle(900)
                val f = field()
                val fx = graph.session.fx
                val def = graph.session.engine!!.piece(0)!!.def
                lineUp(f, 0, def, 27, 5)
                png("arcade_block_carry_$name")
                idle(300)
                touch(MotionEvent.ACTION_UP, f.fingerX(def, 27), f.fingerY(def, 27))
                film("arcade_block_clear_$name", listOf(16, 60, 110, 170, 240, 320, 420, 560), top = .04f, bottom = .92f) { fx.clockMs }
                idle(1500)
                assertEquals(-1f, fx.clockMs)
            }
        }
    }

    /** Novas, armor and jelly in the air on a wide screen: the board has a rail beside it and nothing above it. */
    @Test fun filmAFluxChainInLandscape() {
        val graph = testGraph("flux_wide", feedback)
        graph.settings.update { arcade(it).copy(theme = AppTheme.OCEAN_BREEZE, blockStyle = BlockStyle.GLOSSY_JELLY) }
        val game = GameEngine(RunInfo(GameMode.FLUX, 21))
        Bot(3, .9).play(graph, game, 6)
        runBlocking { graph.telemetry.flush() }
        rewriteSession(graph, game) { s ->
            val board = BoardState()
            fun put(cell: Int, special: SpecialTileType = SpecialTileType.NONE, hp: Int = 0) =
                board.setCell(cell, (cell * 5 % 8).toByte(), special, hp.toByte())
            for (c in 0..7) if (c !in 3..5) put(32 + c, if (c == 1) SpecialTileType.NOVA else if (c == 6) SpecialTileType.PRISM else SpecialTileType.NONE)
            for (i in listOf(24, 25, 41, 42, 16, 17, 48, 49, 12, 13, 62, 63)) put(i)
            put(26, SpecialTileType.ARMOR, 2)
            put(40, SpecialTileType.ARMOR, 1)
            s.copy(board = board, comboStreak = 2, streakMovesRemaining = 2, tray = listOf(TrayPiece(PieceCatalog["TROMINO_3x1"]), null, null))
        }
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.FLUX
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }, width = 2400, height = 1080) {
            pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
            idle(900)
            graph.session.grab(0)
            assertTrue(graph.session.drop(0, 4, 3, 0))
            film("arcade_flux_wide", listOf(40, 110, 180, 260, 360, 480), columns = 2) { graph.session.fx.clockMs }
            idle(1500)
            assertStill("a wide board")
        }
    }

    @Test fun filmTheBlockCurtains() = play("curtain") { graph ->
        val s = graph.session
        s.replay(RunInfo(GameMode.PURE, 21))
        pumpUntil("a new run") { !s.busy }
        mark()
        film("arcade_block_deal", listOf(16, 60, 110, 170, 240, 330), columns = 3) { sinceStart() }
        val game = s.engine!!
        val bot = Bot(5, .9)
        repeat(9) {
            val (slot, at) = bot.choose(game)!!
            s.grab(slot)
            assertTrue(s.drop(slot, at / 8, at % 8, 0))
            idle(40)
        }
        idle(1400)
        s.setResumed(false)
        s.setResumed(true)
        s.forfeit()
        film("arcade_block_bow", listOf(16, 120, 220, 340, 460, 600), columns = 3) { s.fx.clockMs }
    }

    private var from = 0L
    private fun mark() {
        from = SystemClock.uptimeMillis()
    }
    private fun sinceStart() = (SystemClock.uptimeMillis() - from).toFloat()

    @Test fun filmTheResultsOfANewBest() {
        val graph = testGraph("results", feedback)
        graph.settings.update { arcade(it) }
        val past = GameEngine(RunInfo(GameMode.PURE, 4))
        Bot(3, .9).play(graph, past, 2)
        past.forfeit()
        graph.telemetry.checkpoint(past)
        ready(graph)
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
            idle(900)
            val s = graph.session
            s.grab(0)
            assertTrue(s.drop(0, 3, 3, 0))
            idle(2000)
            s.forfeit()
            idle(s.fx.encoreMs.toInt().toLong())
            mark()
            film("arcade_results", listOf(470, 560, 640, 740, 900, 1080, 1260, 1330, 1380, 1440, 1520, 1700)) { sinceStart() }
        }
    }

    @Test fun filmTheSettings() = play("settings") { _ ->
        click("SETTINGS")
        click("FEEL")
        idle(600)
        clickBeside("All games", "Still")
        idle(2000)
        png("arcade_settings_still")
        clickBeside("All games", "Arcade")
        mark()
        film("arcade_settings_demo", listOf(16, 120, 200, 300, 380, 460, 540, 640, 760, 900, 1000, 1240), bottom = .32f) { sinceStart() }
        idle(2000)
        png("arcade_settings")
        click("PLAY")
        mark()
        film("arcade_tab", listOf(16, 60, 120, 200)) { sinceStart() }
    }

    @Test fun filmACrystalChain() = play("crystal", ActiveGame.CRYSTAL) { graph ->
        val s = graph.crystalSession
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 4)
        s.startRun(info)
        pumpUntil("the board") { !s.busy }
        film("arcade_crystal_rain", listOf(16, 120, 220, 320, 420, 540)) { s.fx.clockMs }
        idle(700)
        val f = crystals()
        touch(MotionEvent.ACTION_DOWN, f.x(a), f.y(a))
        touch(MotionEvent.ACTION_MOVE, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
        touch(MotionEvent.ACTION_UP, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
        film("arcade_crystal_chain", (0..15).map { 24 + it * 70 }, top = .1f, bottom = .75f) { s.fx.clockMs }
        while (s.fx.clockMs >= 0) idle(8)
        idle(200)
        s.forfeit()
        film("arcade_crystal_bow", listOf(16, 120, 240, 360, 480, 600), columns = 3) { s.fx.clockMs }
    }

    @Test fun filmAWordOnCandyCaps() = play("candy", ActiveGame.WORDS,
        look = { it.copy(theme = AppTheme.CATPPUCCIN_LATTE, wordTiles = WordTileStyle.CANDY_CAPS) }) { graph ->
        val s = graph.wordSession
        s.startRun(wordInfo(WordMode.CIPHER, WordCategory.NATURE, 21))
        pumpUntil("the board") { !s.busy }
        idle(900)
        val puzzle = s.engine!!.puzzle
        swipe(letters(WordMode.CIPHER.size), puzzle.words[puzzle.words.indices.maxBy { puzzle.words[it].path.length }].path)
        film("arcade_words_candy", listOf(60, 180, 280, 400), top = .1f, bottom = .75f) { s.fx.clockMs }
    }

    @Test fun filmAWord() = play("words", ActiveGame.WORDS) { graph ->
        val s = graph.wordSession
        s.startRun(wordInfo(WordMode.ZEN, WordCategory.COSMOS, 21))
        pumpUntil("the board") { !s.busy }
        film("arcade_words_deal", listOf(16, 90, 160, 230, 300, 380)) { s.fx.clockMs }
        idle(900)
        val puzzle = s.engine!!.puzzle
        val longest = puzzle.words.indices.maxBy { puzzle.words[it].path.length }
        swipe(letters(10), puzzle.words[longest].path)
        film("arcade_words_find", listOf(40, 120, 200, 260, 320, 380, 450, 540), top = .1f, bottom = .95f) { s.fx.clockMs }
        idle(2000)
        while (s.engine!!.open().size > 1) {
            swipe(letters(10), s.engine!!.puzzle.words[s.engine!!.open().first()].path)
            idle(100)
        }
        idle(2500)
        swipe(letters(10), s.engine!!.puzzle.words[s.engine!!.open().single()].path)
        film("arcade_words_wave", (0..11).map { 60 + it * 110 }, top = .1f, bottom = .85f) { s.fx.clockMs }
    }

    // What it may not do.

    private fun Phone.assertStill(what: String, ms: Long = 1500) {
        val before = frames.requested
        idle(ms)
        assertEquals("$what still asks for frames", 0, frames.requested - before)
    }

    private fun AppGraph.start(game: ActiveGame) = when (game) {
        ActiveGame.BLOCK -> session.replay(RunInfo(GameMode.PURE, 21))
        ActiveGame.CRYSTAL -> crystalSession.startRun(CrystalRunInfo(CrystalMode.ZEN, 21))
        ActiveGame.WORDS -> wordSession.startRun(wordInfo(WordMode.ZEN, WordCategory.COSMOS, 21))
    }
    private fun AppGraph.end(game: ActiveGame) = when (game) {
        ActiveGame.BLOCK -> session.forfeit()
        ActiveGame.CRYSTAL -> crystalSession.forfeit()
        ActiveGame.WORDS -> wordSession.forfeit()
    }
    private fun AppGraph.clock(game: ActiveGame) = when (game) {
        ActiveGame.BLOCK -> session.fx.clockMs
        ActiveGame.CRYSTAL -> crystalSession.fx.clockMs
        ActiveGame.WORDS -> wordSession.fx.clockMs
    }
    private fun Phone.opened(graph: AppGraph, game: ActiveGame) {
        graph.start(game)
        pumpUntil("a new $game run") { !graph.live(game).busy }
        // Composed and laid out as well, which waiting alone does not do.
        idle(48)
    }

    /** The curtain is there to be looked at. Whoever would rather play just plays. */
    @Test fun aRunCanBePlayedWhileItsBoardIsStillArriving() {
        play("early_block") { graph ->
            opened(graph, ActiveGame.BLOCK)
            assertTrue("still rising", graph.session.fx.rising)
            val f = field()
            val def = graph.session.engine!!.piece(0)!!.def
            lineUp(f, 0, def, 27, 3)
            assertTrue("a piece in the hand while the board rises", graph.session.fx.clockMs in 0f..400f)
            touch(MotionEvent.ACTION_UP, f.fingerX(def, 27), f.fingerY(def, 27))
            assertEquals(1, graph.session.engine!!.moves)
            assertFalse("the move has the stage", graph.session.fx.rising)
            idle(1500)
            assertStill("after an early move")
        }
        play("early_words", ActiveGame.WORDS) { graph ->
            opened(graph, ActiveGame.WORDS)
            assertFalse(graph.wordSession.fx.settled)
            swipe(letters(10), graph.wordSession.engine!!.puzzle.words[0].path)
            assertEquals("a word swiped off a page that is still dropping in", 1, graph.wordSession.hud.words)
        }
        play("early_crystal", ActiveGame.CRYSTAL) { graph ->
            opened(graph, ActiveGame.CRYSTAL)
            val s = graph.crystalSession
            assertFalse(s.fx.settled)
            // Gems cannot be traded before they are there, so a touch brings them down faster.
            val f = crystals()
            touch(MotionEvent.ACTION_DOWN, f.x(0), f.y(0))
            touch(MotionEvent.ACTION_UP, f.x(0), f.y(0))
            var waited = 0
            while (!s.fx.settled) {
                idle(8)
                waited += 8
            }
            assertTrue("$waited ms after the touch", waited <= 360)
            opened(graph, ActiveGame.CRYSTAL)
            graph.crystalSession.startRun(CrystalRunInfo(CrystalMode.BLITZ, 3))
            pumpUntil("blitz") { !s.busy }
            assertTrue("BLITZ sells no seconds", s.fx.settled && s.fx.clockMs < 0f)
        }
    }

    /** Pause it, cover it, leave it, at any moment of an entrance or a bow: it is gone, and nothing runs. */
    @Test fun aCurtainNeverOutlivesItsScreen() {
        for (game in ActiveGame.entries) play("cover_${game.name.lowercase()}", game) { graph ->
            val exits = listOf<Triple<String, Phone.() -> Unit, Phone.() -> Unit>>(
                Triple("background", { graph.setResumed(false) }, { graph.setResumed(true) }),
                Triple("another tab", { click("SETTINGS") }, { click("PLAY") }),
                Triple("another game", { click(ActiveGame.entries[(game.ordinal + 1) % 3].name) }, { click(game.name) }))
            for ((name, leave, back) in exits) for (ending in listOf(false, true)) {
                val what = "$game, $name, ${if (ending) "bow" else "entrance"}"
                opened(graph, game)
                if (ending) {
                    idle(900)
                    graph.end(game)
                }
                idle(60)
                assertTrue("$what: playing", graph.clock(game) >= 0f)
                leave()
                assertEquals(what, -1f, graph.clock(game), 0f)
                // The page and the tab just picked have a turn and a hop of their own, and so have the results.
                idle(2800)
                assertStill(what)
                back()
                idle(1600)
                assertStill("$what, back again")
            }
        }
    }

    /** Whoever turned a game's effects down or off gets nothing of this, whatever the juice says. */
    @Test fun reducedAndOffAreLeftAlone() {
        val quiet = listOf<(AppSettings) -> AppSettings>(
            { it.copy(fxIntensity = FxIntensity.REDUCED, crystalFx = CrystalFxDensity.OFF, wordFx = WordFxDensity.OFF) },
            { it.copy(fxIntensity = FxIntensity.MINIMAL, crystalFx = CrystalFxDensity.OFF, wordFx = WordFxDensity.OFF) },
            { it.copy(juice = JuiceLevel.JUICY) }, { it.copy(juice = JuiceLevel.LIVELY) }, { it.copy(juice = JuiceLevel.CALM) })
        for ((n, look) in quiet.withIndex()) play("quiet$n", look = look) { graph ->
            for (game in ActiveGame.entries) {
                click(game.name)
                idle(900)
                opened(graph, game)
                assertEquals("$n $game makes no entrance", -1f, graph.clock(game), 0f)
                idle(900)
                graph.end(game)
                assertEquals("$n $game takes no bow", -1f, graph.clock(game), 0f)
                idle(1600)
                assertStill("$n $game")
            }
        }
        for (level in JuiceLevel.entries) for (intensity in FxIntensity.entries) {
            val flies = level == JuiceLevel.ARCADE && intensity == FxIntensity.FULL
            with(BlockJuice.of(level, intensity)) {
                assertEquals("$level $intensity", flies, toss + shove + glideMs + sway + rock + dealMs > 0f || curtain)
            }
        }
    }

    /** The tiles in the air are drawn and never composed, and the next piece need not wait for them. */
    @Test fun flyingTilesComposeNothingAndHoldUpNobody() {
        val graph = testGraph("flight", feedback)
        graph.settings.update { arcade(it) }
        ready(graph)
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
            idle(900)
            val s = graph.session
            val f = field()
            fun drop(slot: Int, at: Int, steps: Int) {
                val def = s.engine!!.piece(slot)!!.def
                lineUp(f, slot, def, at, steps)
                touch(MotionEvent.ACTION_UP, f.fingerX(def, at), f.fingerY(def, at))
            }
            drop(0, 27, 6)
            assertEquals("three rows in the air", 24, s.fx.toss.count)
            // The figures in the header have been rolled by now. What still moves is the board.
            while (s.fx.clockMs < 480f) idle(8)
            val before = recompositions
            val drawn = frames.requested
            while (s.fx.clockMs < 620f) idle(8)
            assertTrue("it moves: ${frames.requested - drawn} frames", frames.requested - drawn >= 5)
            assertEquals("a flight is not composition", before, recompositions)
            idle(1500)
            assertStill("a cleared board")
        }
    }

    @Test fun aQuickNextPieceLetsTheTilesInTheAirFinish() {
        val fx = FxPlaybackController(feedback)
        val piece = TrayPiece(PieceCatalog["DOMINO_1x2"])
        val board = BoardState()
        for (c in 0..7) board.setCell(c, 1, SpecialTileType.NONE, 0)
        val clock = BroadcastFrameClock()
        fun play(removed: ULong, lines: Lines) =
            fx.play(FxIntensity.FULL, removed, lines, emptyList(), false, 1, 20, 0, false, juiceLevel = JuiceLevel.ARCADE)
        runBlocking {
            fx.capture(board)
            fx.stamp(piece, 0, 3)
            play(255uL, Lines(1))
            assertEquals(8, fx.toss.count)
            val loop = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
            for (n in 0..30) {
                clock.sendFrame(n * 8_000_000L)
                yield()
            }
            val now = fx.clockMs
            val where = List(8) { fx.toss.y(it, now - fx.toss.atMs[it]) }
            // The next one lands while they fly. It clears nothing.
            fx.capture(BoardState())
            fx.stamp(piece, 5, 5)
            play(0uL, Lines(0))
            assertEquals("still up there", 8, fx.toss.count)
            for (i in 0..7) assertEquals("tile $i goes on from where it was", where[i], fx.toss.y(i, -fx.toss.atMs[i]), .3f)
            assertTrue(fx.durationMs >= fx.toss.untilMs)
            fx.cancel()
            assertEquals(0, fx.toss.count)
            loop.cancel()
        }
    }

    // Settings

    @Test fun onePresetSetsAllGamesAndShowsItselfOnce() = play("preset", look = { AppSettings() }) { graph ->
        fun pops() = feedback.sounds.count { it == Sfx.UI_POP }
        fun now() = graph.settings.settings.value
        click("SETTINGS")
        click("FEEL")
        idle(1000)
        assertStill("a page nobody touched")
        val before = now()
        val steps = listOf(MotionPreset.ARCADE to 1, MotionPreset.SOFT to 1, MotionPreset.STILL to 0, MotionPreset.LIVELY to 1)
        for ((preset, heard) in steps) {
            val said = pops()
            clickBeside("All games", preset.name.lowercase().replaceFirstChar { it.uppercase() })
            assertEquals("$preset", preset, MotionPreset.of(now()))
            assertEquals("$preset", heard, pops() - said)
            assertTrue(shows(motionNote(now())))
            idle(100)
            val drawn = frames.requested
            val composed = recompositions
            idle(600)
            assertTrue("$preset shows itself: ${frames.requested - drawn} frames", frames.requested - drawn > 30)
            assertEquals("$preset: a demonstration is not composition", composed, recompositions)
            idle(1500)
            assertStill("$preset, shown")
        }
        assertEquals("back where it started, and nothing else was touched", before, now())
        // One dial of its own makes it nobody's preset.
        clickBeside("Juice", "Arcade")
        assertNull(MotionPreset.of(now()))
        clickBeside("Block FX", "Reduced")
        idle(50)
        assertTrue(shows("Block FX Reduced keeps Block at Lively."))
        assertEquals(CrystalFxDensity.RICH, now().crystalFx)
        // Gone from the page in the middle of a show: no frames for a picture nobody sees.
        clickBeside("All games", "Arcade")
        idle(200)
        click("PLAY")
        idle(900)
        assertStill("a demonstration left behind")
        assertEquals("nothing is cut off", emptyList<String>(), cut())
    }

    /** The largest text most people use, and the narrowest phone there is. */
    @Test fun everyDialCanBeReadInLargeTextAndOnASmallPhone() {
        val cut = mutableListOf<String>()
        for ((name, width, text) in listOf(Triple("large_text", 1080, 1.3f), Triple("small_phone", 960, 1f))) {
            val graph = testGraph("dials_$name", feedback)
            graph.settings.update(::arcade)
            graph.setResumed(true)
            graph.start()
            onPhone({ CompositionLocalProvider(LocalDensity provides Density(3f, text)) { NullBlockRoot(graph) } }) {
                pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
                resize(width, 3600)
                click("SETTINGS")
                click("FEEL")
                idle(2000)
                png("arcade_settings_$name")
                cut().mapTo(cut) { "$name: $it" }
            }
        }
        assertEquals("nothing is cut off", emptyList<String>(), cut)
    }

    /** The buttons of a results card that is still springing up are real ones. */
    @Test fun theResultsCanBeLeftWhileTheyArrive() = play("hasty") { graph ->
        opened(graph, ActiveGame.BLOCK)
        idle(900)
        graph.session.forfeit()
        idle(560)
        val run = graph.session.engine!!.info.runId
        click("PLAY AGAIN")
        pumpUntil("the next run") { !graph.session.busy && graph.session.engine!!.info.runId != run }
        idle(1600)
        assertNull(graph.session.report)
        assertStill("after a hasty restart")
    }
}
