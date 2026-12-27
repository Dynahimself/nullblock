package dev.dyna.nullblock.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.view.MotionEvent
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.MainActivity
import dev.dyna.nullblock.audio.*
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.crystal.CrystalRunInfo
import dev.dyna.nullblock.data.AudioVolume
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.data.SoundPack
import dev.dyna.nullblock.data.ThumbLift
import dev.dyna.nullblock.data.TrayLayout
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.engine.PieceCatalog
import dev.dyna.nullblock.engine.RunInfo
import dev.dyna.nullblock.ui.game.PlayfieldGeometry
import dev.dyna.nullblock.words.WordCategory
import dev.dyna.nullblock.words.WordMode
import dev.dyna.nullblock.words.WordRunInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.util.ReflectionHelpers

/** The three games in the window a computer gives them: wide, large and with a mouse in it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w2560dp-h1440dp-land-mdpi")
class LandscapeTest : GraphTest() {
    private val feedback = RecordingFeedback()

    private fun desktop(name: String, width: Int = 1920, height: Int = 1080, block: Phone.(AppGraph) -> Unit) {
        val graph = testGraph(name, feedback)
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }, 0, 0, width, height) {
            pumpUntil("the boards") { graph.session.engine != null && graph.crystalSession.engine != null && graph.wordSession.engine != null &&
                ActiveGame.entries.none { graph.live(it).busy } }
            idle(600)
            block(graph)
        }
    }

    private fun Phone.block(graph: AppGraph, mode: GameMode, seed: Long = 21) {
        graph.games.game = ActiveGame.BLOCK
        graph.session.replay(RunInfo(mode, seed))
        pumpUntil("$mode") { graph.session.engine?.info?.mode == mode && !graph.session.busy }
        idle(600)
    }

    private fun Phone.crystal(graph: AppGraph, mode: CrystalMode) {
        graph.games.game = ActiveGame.CRYSTAL
        graph.crystalSession.startRun(CrystalRunInfo(mode, seedOf(21)))
        pumpUntil("$mode") { graph.crystalSession.engine?.info?.mode == mode && !graph.crystalSession.busy }
        idle(600)
    }

    private fun Phone.words(graph: AppGraph, mode: WordMode) {
        graph.games.game = ActiveGame.WORDS
        graph.wordSession.startRun(WordRunInfo(mode, seedOf(21), WordCategory.MIXED))
        pumpUntil("$mode") { graph.wordSession.engine?.info?.mode == mode && !graph.wordSession.busy }
        idle(600)
    }

    private fun Phone.play(graph: AppGraph, moves: Int) {
        val bot = Bot(3, .9)
        repeat(moves) {
            val (slot, at) = bot.choose(graph.session.engine!!) ?: return@repeat
            graph.session.grab(slot)
            graph.session.drop(slot, at / 8, at % 8, 0)
            idle(24)
        }
        idle(1600)
    }

    // The shape of the window

    @Test fun aWindowIsWideOrItIsAPhone() {
        for ((w, h) in listOf(320f to 480f, 360f to 640f, 360f to 800f, 411f to 914f, 480f to 960f)) {
            assertEquals("a phone of $w by $h is left as it was", Stage(false, 1f), Stage.of(w, h))
        }
        val monitor = Stage.of(2560f, 1440f)
        assertTrue(monitor.wide)
        assertEquals("both monitors show the same picture", 1440f / monitor.zoom, 1080f / Stage.of(1920f, 1080f).zoom, .01f)
        assertEquals("and so does the same one at any density", 1440f / monitor.zoom, 720f / Stage.of(1280f, 720f).zoom, .01f)
        for ((w, h) in listOf(1280f to 720f, 1920f to 1080f, 2560f to 1440f, 3440f to 1440f, 1024f to 768f, 1280f to 800f, 960f to 600f)) {
            val s = Stage.of(w, h)
            assertTrue("$w x $h", s.wide && w / s.zoom >= 1039 && h / s.zoom >= 639)
        }
        assertFalse(Stage.of(1000f, 1000f).wide)
        assertTrue("a tall monitor is a large phone", Stage.of(1440f, 2560f).let { !it.wide && it.zoom > 2.5f })
    }

    @Test fun theTrayBesideTheBoardHoldsEveryPieceAtEverySize() {
        for (layout in TrayLayout.entries) for ((w, h) in listOf(700f to 616f, 1100f to 1056f, 1500f to 1390f, 420f to 300f, 900f to 500f, 520f to 616f)) {
            val g = PlayfieldGeometry(w, h, 1.6875f, layout, beside = true)
            val where = "$layout $w x $h"
            assertTrue(where, g.wellLeft >= 0 && g.wellTop >= 0 && g.wellTop + g.well <= h + .5f)
            assertTrue(where, g.trayLeft >= g.wellLeft + g.well && g.trayLeft + g.trayWidth <= w + .5f)
            for (def in PieceCatalog.dealt)
                assertTrue("$where ${def.id}", def.width * g.trayCell(def) <= g.slotWidth && def.height * g.trayCell(def) <= g.slotHeight)
            for (slot in 0..2) {
                assertEquals(where, slot, g.slotAt(g.slotCenterX(slot), g.slotCenterY(slot)))
                assertEquals("$where: the lower rim", slot, g.slotAt(g.slotLeft(slot) + 1, g.slotTop(slot) + g.slotHeight - 1))
            }
            assertEquals(where, -1, g.slotAt(g.wellLeft + g.well - 1, g.slotCenterY(1)))
            assertEquals(where, 63, g.cellAt(g.boardLeft + g.board - 1, g.boardTop + g.board - 1))
        }
    }

    /** Nothing overlaps, nothing leaves the window, and the board is what the window is for. */
    @Test fun everyGameFillsAnyWideWindow() = desktop("fit") { graph ->
        for ((w, h) in listOf(1920 to 1080, 2560 to 1440, 1280 to 720, 2532 to 1362, 2560 to 1390, 3440 to 1440, 1280 to 1024)) {
            resize(w, h)
            for ((name, open) in listOf<Pair<String, () -> Unit>>("Board, " to { block(graph, GameMode.FLUX) },
                "Crystal board" to { crystal(graph, CrystalMode.ARCANE) }, "Letter board" to { words(graph, WordMode.CIPHER) })) {
                open()
                val where = "$name in $w x $h"
                val board = bounds(name)
                val side = if (name == "Board, ") field().g.well else if (name == "Crystal board") crystals().g.well else letters(graph.wordSession.engine!!.info.mode.size).g.well
                println("AUDIT $where: the board is ${(side * 100 / h).toInt()}% of the height")
                assertTrue(where, board.top >= 0 && board.bottom <= h && board.right <= w)
                if (w * 9 >= h * 16) assertTrue("$where: $side", side >= h * .84f)
                for (other in listOf("New run", "Best", "First run", "Surge", "Arcane surge", "PURGE", "TRANSMUTE", "SWEEP", "PLAY", "SETTINGS")) {
                    if (!shows(other)) continue
                    val b = bounds(other)
                    assertTrue("$where: $other at $b reaches into $board", b.right <= board.left)
                    assertTrue("$where: $other at $b", b.top >= 0 && b.bottom <= h && b.left >= 0 && b.height > 0)
                }
                // Only a seed code may be cut, since its key copies all of it.
                assertEquals(where, emptyList<String>(), cut().filterNot { it.startsWith("NB-") || it.startsWith("NW-") })
            }
        }
    }

    // Playing

    private fun Phone.reachesEveryRow(graph: AppGraph, lift: ThumbLift, layout: TrayLayout) {
        graph.settings.update { it.copy(thumbLift = lift, trayLayout = layout) }
        val where = "$lift $layout ${if (mouse) "mouse" else "finger"} in $width x $height"
        for (slot in 0..2) for (row in 0..7) {
            block(graph, GameMode.PURE)
            val game = graph.session.engine!!
            val f = field(layout, lift)
            val def = game.piece(slot)!!.def
            if (row + def.height > 8) continue
            val anchor = row * 8 + minOf(3, 8 - def.width)
            val x = f.fingerX(def, anchor)
            val y = f.fingerY(def, anchor, f.slotY(slot), slot)
            assertTrue("$where: row $row needs a pointer at $y", y >= 0 && y < height)
            // There and back is a change of mind.
            drag(f.slotX(slot), f.slotY(slot), x, y, 4)
            touch(MotionEvent.ACTION_MOVE, f.slotX(slot), f.slotY(slot))
            touch(MotionEvent.ACTION_UP, f.slotX(slot), f.slotY(slot))
            assertEquals("$where: back in slot $slot", 0, game.moves)
            idle(250)
            drag(f.slotX(slot), f.slotY(slot), x + f.g.cell * .15f, y - f.g.cell * .1f, 4)
            touch(MotionEvent.ACTION_UP, x + f.g.cell * .15f, y - f.g.cell * .1f)
            assertEquals("$where: slot $slot to row $row", 1, game.moves)
            assertEquals("$where: slot $slot to row $row", def.maskAt(anchor), game.board.mask.bits)
        }
    }

    @Test fun aMouseDropsPiecesOnEveryRow() = desktop("mouse") { graph ->
        mouse = true
        reachesEveryRow(graph, ThumbLift.MEDIUM, TrayLayout.STANDARD)
        reachesEveryRow(graph, ThumbLift.HIGH, TrayLayout.COMPACT)
    }

    @Test fun aFingerDropsPiecesOnEveryRow() = desktop("finger", 2560, 1440) { graph ->
        reachesEveryRow(graph, ThumbLift.HIGH, TrayLayout.STANDARD)
        reachesEveryRow(graph, ThumbLift.LOW, TrayLayout.COMPACT)
    }

    @Test fun gemsSwapAndWordsAreSwipedWithAMouse() = desktop("swipes") { graph ->
        mouse = true
        crystal(graph, CrystalMode.CLASSIC)
        val gems = graph.crystalSession
        val (from, to) = CrystalBot(1, .0).choose(gems.engine!!.board)
        val c = crystals()
        drag(c.x(from), c.y(from), c.x(to), c.y(to), 6)
        touch(MotionEvent.ACTION_UP, c.x(to), c.y(to))
        assertEquals(1, gems.engine!!.moves)
        idle(4000)

        words(graph, WordMode.CLASSIC)
        val session = graph.wordSession
        val w = letters(session.engine!!.info.mode.size)
        for (i in 0..2) {
            swipe(w, session.engine!!.puzzle.words[i].path)
            idle(1500)
        }
        assertEquals(3, session.hud.found)
    }

    @Test fun aStillDesktopAsksForNoFrames() = desktop("still") { graph ->
        fun idleFrames(): Int {
            val before = frames.requested
            idle(4000)
            return frames.requested - before
        }
        block(graph, GameMode.FLUX)
        play(graph, 6)
        assertEquals("block", 0, idleFrames())
        crystal(graph, CrystalMode.ARCANE)
        assertEquals("crystal", 0, idleFrames())
        words(graph, WordMode.CIPHER)
        assertEquals("words", 0, idleFrames())
        resize(1500, 900)
        idle(200)
        assertEquals("after a resize", 0, idleFrames())
        click("SETTINGS")
        idle(400)
        assertEquals("settings", 0, idleFrames())
    }

    /** The run is the same one before and after. A piece in the air stays there, or goes home when the picture changes its scale. */
    @Test fun resizingKeepsTheRunAndNeverLosesAPiece() = desktop("resize") { graph ->
        block(graph, GameMode.PURE)
        val run = graph.session.engine!!
        val def = run.piece(1)!!.def
        mouse = true
        fun aim(f: Field, anchor: Int, action: Int) = touch(action, f.fingerX(def, anchor), f.fingerY(def, anchor, f.slotY(1), 1))
        val f = field()
        drag(f.slotX(1), f.slotY(1), f.fingerX(def, 9), f.fingerY(def, 9, f.slotY(1), 1), 4)
        resize(1600, 900)
        idle(400)
        aim(field(), 18, MotionEvent.ACTION_MOVE)
        aim(field(), 18, MotionEvent.ACTION_UP)
        idle(400)
        assertSame(run, graph.session.engine)
        assertEquals("nothing lands where nobody aimed", 0, run.moves)
        assertNotNull("and the piece is back", run.piece(1))

        // Only wider: the same scale, so the hand never notices.
        val g = field()
        drag(g.slotX(1), g.slotY(1), g.fingerX(def, 9), g.fingerY(def, 9, g.slotY(1), 1), 4)
        resize(1900, 900)
        idle(100)
        aim(field(), 18, MotionEvent.ACTION_MOVE)
        aim(field(), 18, MotionEvent.ACTION_UP)
        assertSame(run, graph.session.engine)
        assertEquals(1, run.moves)
        assertEquals(def.maskAt(18), run.board.mask.bits)
    }

    /** Android would build the whole activity anew for every change it is not told to leave alone. */
    @Test fun theActivityOutlivesEveryChangeOfItsWindow() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val first = controller.get()
            val info = first.packageManager.getActivityInfo(first.componentName, 0)
            assertEquals("a monitor is not turned on its side", ActivityInfo.SCREEN_ORIENTATION_NOSENSOR, info.screenOrientation)
            for ((w, h) in listOf(2560 to 1440, 1280 to 1390, 1920 to 1080, 700 to 1000, 2560 to 1440)) for (dpi in listOf(160, 240)) {
                val next = Configuration(first.resources.configuration).apply {
                    screenWidthDp = w * 160 / dpi
                    screenHeightDp = h * 160 / dpi
                    smallestScreenWidthDp = minOf(w, h) * 160 / dpi
                    densityDpi = dpi
                    orientation = if (w > h) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                    keyboard = if (w > h) Configuration.KEYBOARD_QWERTY else Configuration.KEYBOARD_NOKEYS
                    navigation = if (w > h) Configuration.NAVIGATION_TRACKBALL else Configuration.NAVIGATION_NONAV
                    touchscreen = if (w > h) Configuration.TOUCHSCREEN_NOTOUCH else Configuration.TOUCHSCREEN_FINGER
                }
                controller.configurationChange(next)
                assertSame("$w x $h at $dpi", first, controller.get())
                assertFalse(first.isDestroyed)
            }
        }
    }

    private class Track(private val all: MutableList<Track>) : Voice {
        @Volatile var plays = 0
        @Volatile var released = false
        override fun play(pcm: ByteArray, gain: Float): Boolean {
            check(!released && gain > 0f)
            plays++
            return true
        }
        override fun stop() = check(!released)
        override fun release() {
            check(!released)
            released = true
        }
    }

    /**
     * Ten minutes with all three games, by mouse and by finger, while the window never keeps its size for long. Version
     * 4.0.0 lasted under two on a desktop. Sounds take the desktop's whole path but the mixer itself.
     */
    @Test fun tenMinutesOfPlayInARestlessWindow() {
        val tracks = java.util.Collections.synchronizedList(mutableListOf<Track>())
        var sound: SoundEngine? = null
        var asked = 0
        val graph = testGraph("soak", object : GameFeedback {
            override fun play(sfx: Sfx) {
                asked++
                sound?.play(sfx)
            }
            override fun play(haptic: Haptic) = Unit
        })
        val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
        val engine = SoundEngine(RuntimeEnvironment.getApplication(), graph.settings.settings, scope, enabled = true, direct = true,
            player = { clips -> PcmPlayer(clips) { Track(tracks).also { tracks += it } } })
        sound = engine
        graph.settings.update { it.copy(audio = AudioVolume.HIGH) }
        engine.start()
        graph.setResumed(true)
        graph.start()
        val sizes = listOf(1920 to 1080, 2560 to 1390, 1280 to 720, 1080 to 1920, 2560 to 1440, 960 to 1040, 1700 to 1000, 3440 to 1440, 1280 to 1390)
        val packs = SoundPack.entries
        onPhone({ NullBlockRoot(graph) }, 0, 0, 1920, 1080) {
            pumpUntil("the boards") { graph.session.engine != null && graph.crystalSession.engine != null && graph.wordSession.engine != null &&
                ActiveGame.entries.none { graph.live(it).busy } }
            pumpUntil("the clips") { ReflectionHelpers.getField<Any?>(engine, "pcm") != null }
            block(graph, GameMode.FLUX, 5)
            crystal(graph, CrystalMode.ZEN)
            words(graph, WordMode.ZEN)
            val placer = Bot(4, .95)
            val swapper = CrystalBot(4, .5)
            val began = SystemClock.uptimeMillis()
            val wall = System.nanoTime()
            fun elapsed() = SystemClock.uptimeMillis() - began
            var round = 0
            var resizes = 0
            val moves = IntArray(3)
            fun used(): Long {
                System.gc()
                System.runFinalization()
                System.gc()
                return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } shr 20
            }
            var early = 0L
            while (elapsed() < 600_000) {
                mouse = round % 3 != 2
                when (round % 3) {
                    0 -> {
                        click("BLOCK")
                        idle(200)
                        repeat(4) {
                            val game = graph.session.engine!!
                            val move = if (game.death == null) placer.choose(game) else null
                            if (move == null) {
                                block(graph, GameMode.FLUX, 100L + round)
                                return@repeat
                            }
                            val (slot, at) = move
                            val def = game.piece(slot)!!.def
                            val f = field()
                            val before = game.moves
                            val x = f.fingerX(def, at)
                            val y = f.fingerY(def, at, f.slotY(slot), slot)
                            drag(f.slotX(slot), f.slotY(slot), x, y, 6)
                            touch(MotionEvent.ACTION_UP, x, y)
                            assertEquals("round $round in $width x $height", before + 1, game.moves)
                            moves[0]++
                            idle(500)
                        }
                    }
                    1 -> {
                        click("CRYSTAL")
                        idle(200)
                        repeat(3) {
                            val game = graph.crystalSession.engine!!
                            val before = game.moves
                            val (from, to) = swapper.choose(game.board)
                            val c = crystals()
                            drag(c.x(from), c.y(from), c.x(to), c.y(to), 5)
                            touch(MotionEvent.ACTION_UP, c.x(to), c.y(to))
                            // A cascade goes on while the window moves.
                            if (it == 1) {
                                val (w, h) = sizes[(resizes++ + 4) % sizes.size]
                                resize(w, h)
                            }
                            idle(3500)
                            assertEquals("round $round in $width x $height", before + 1, game.moves)
                            moves[1]++
                        }
                    }
                    else -> {
                        click("WORDS")
                        idle(200)
                        repeat(3) {
                            val game = graph.wordSession.engine!!
                            val word = game.puzzle.words.indices.firstOrNull { !game.isFound(it) } ?: return@repeat
                            val before = game.words
                            swipe(letters(game.info.mode.size), game.puzzle.words[word].path)
                            idle(2500)
                            assertEquals("round $round in $width x $height", before + 1, game.words)
                            moves[2]++
                        }
                    }
                }
                val run = Triple(graph.session.engine, graph.crystalSession.engine, graph.wordSession.engine)
                val board = run.first!!.board.mask.bits
                val (w, h) = sizes[resizes++ % sizes.size]
                resize(w, h)
                idle(150)
                assertSame(run.first, graph.session.engine)
                assertSame(run.second, graph.crystalSession.engine)
                assertSame(run.third, graph.wordSession.engine)
                assertEquals(board, run.first!!.board.mask.bits)
                if (round % 7 == 3) graph.settings.update { it.copy(soundPack = packs[(packs.indexOf(it.soundPack) + 1) % packs.size]) }
                if (round % 7 == 5) {
                    // Another workspace, and back.
                    graph.setResumed(false)
                    engine.pause()
                    idle(100)
                    val frame = frames.requested
                    idle(3000)
                    assertEquals("hidden, and still drawing", frame, frames.requested)
                    engine.start()
                    graph.setResumed(true)
                    idle(100)
                }
                val open = tracks.count { !it.released }
                assertTrue("$open tracks open", open <= 2 * SoundEngine.STREAMS)
                assertNull("SoundPool", ReflectionHelpers.getField<Any?>(engine, "pool"))
                round++
                if (early == 0L && elapsed() > 200_000) early = used()
            }
            idle(3000)
            val before = frames.requested
            idle(5000)
            assertEquals("at rest", 0, frames.requested - before)
            val heard = tracks.sumOf { it.plays }
            println("AUDIT soak: ${elapsed() / 1000} s played in ${(System.nanoTime() - wall) / 1_000_000_000} s, $round rounds, $resizes resizes, " +
                "${moves.toList()} moves, $heard of $asked sounds on ${tracks.size} tracks, heap $early MB then ${used()} MB")
            assertTrue("$heard of $asked sounds", heard > asked / 2 && heard > 300)
            assertTrue(tracks.count { !it.released } <= SoundEngine.STREAMS)
        }
        engine.release()
        scope.cancel()
        val deadline = System.nanoTime() + 5_000_000_000L
        while ((tracks.any { !it.released } || Thread.getAllStackTraces().keys.any { it.name == "sound" }) && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals("tracks left open", 0, tracks.count { !it.released })
        assertEquals("threads left behind", 0, Thread.getAllStackTraces().keys.count { it.name == "sound" })
    }

    // Pictures

    @Test fun desktopScreens() = desktop("pictures") { graph ->
        block(graph, GameMode.FLUX, 8)
        play(graph, 22)
        png("desktop_block_flux")
        graph.settings.update { it.copy(liveHud = LiveHudMode.NERD) }
        block(graph, GameMode.BLITZ, 8)
        play(graph, 9)
        val f = field()
        val piece = (0..2).first { graph.session.engine!!.piece(it) != null }
        val def = graph.session.engine!!.piece(piece)!!.def
        mouse = true
        val at = graph.session.engine!!.board.findAllValidPlacements(def).countTrailingZeroBits()
        val m = field()
        drag(f.slotX(piece), f.slotY(piece), m.fingerX(def, at) + m.g.cell * .3f, m.fingerY(def, at, m.slotY(piece), piece) + m.g.cell * .2f, 6)
        idle(200)
        png("desktop_block_drag")
        touch(MotionEvent.ACTION_UP, m.slotX(piece), m.slotY(piece))
        idle(400)
        graph.settings.update { it.copy(liveHud = LiveHudMode.MINIMAL) }
        crystal(graph, CrystalMode.CLASSIC)
        png("desktop_crystal_classic")
        crystal(graph, CrystalMode.ARCANE)
        png("desktop_crystal_arcane")
        words(graph, WordMode.CLASSIC)
        val w = letters(graph.wordSession.engine!!.info.mode.size)
        for (i in 0..3) {
            swipe(w, graph.wordSession.engine!!.puzzle.words[i].path)
            idle(1500)
        }
        png("desktop_words_classic")
        words(graph, WordMode.CIPHER)
        png("desktop_words_cipher")
        click("New run")
        idle(600)
        png("desktop_sheet")
        click("Close")
        click("SETTINGS")
        idle(500)
        png("desktop_settings")
        click("PLAY")
        block(graph, GameMode.PURE, 8)
        play(graph, 60)
        graph.session.forfeit()
        idle(2500)
        png("desktop_results")
        click("DISMISS")
        idle(300)
        png("desktop_finished")
        click("TELEMETRY")
        await("Score distribution")
        png("desktop_telemetry")
        click("PLAY")
        resize(2560, 1390)
        block(graph, GameMode.FLUX, 8)
        play(graph, 15)
        png("desktop_1440p_tiled")
    }
}
