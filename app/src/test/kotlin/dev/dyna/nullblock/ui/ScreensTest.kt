package dev.dyna.nullblock.ui

import android.view.MotionEvent
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.engine.SpecialTileType.*
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.stats.LabState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Renders every key state at 1080 by 2400 from real engine and database content. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ScreensTest : GraphTest() {
    /** First seed whose played-out position satisfies [wanted]. Positions are reached, never drawn by hand. */
    private fun findGame(graph: AppGraph, mode: GameMode, wanted: (GameEngine) -> Boolean): GameEngine {
        for (seed in 1L..400L) {
            val game = GameEngine(RunInfo(mode, seedOf(seed)))
            val bot = Bot(seed.toInt(), .9)
            while (game.death == null && game.moves < 90) {
                val (slot, at) = bot.choose(game) ?: break
                game.place(slot, at / 8, at % 8)
                if (game.death == null && game.moves > 24 && wanted(game)) {
                    val again = GameEngine(RunInfo(mode, seedOf(seed)))
                    Bot(seed.toInt(), .9).playExactly(graph, again, game.moves)
                    assertEquals(game.board.mask, again.board.mask)
                    return again
                }
            }
        }
        error("No such position")
    }

    private fun Bot.playExactly(graph: AppGraph, game: GameEngine, moves: Int) {
        val clock = Bot(99, 1.0)
        graph.telemetry.checkpoint(game)
        while (game.moves < moves) {
            val (slot, at) = choose(game)!!
            val timing = clock.timing(game, System.currentTimeMillis())
            game.advanceActiveTime(timing.thinkMs + timing.dragMs)
            game.place(slot, at / 8, at % 8)
            graph.telemetry.recordMove(game, timing)
        }
        runBlocking { graph.telemetry.flush() }
    }

    private fun open(graph: AppGraph, block: Phone.() -> Unit) {
        graph.session.setResumed(true)
        graph.session.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved board") { graph.session.engine != null && !graph.session.busy }
            idle(600)
            block()
        }
    }

    private fun history(graph: AppGraph, mode: GameMode, runs: Int = 3) {
        repeat(runs) { Bot(it, .5).play(graph, GameEngine(RunInfo(mode, seedOf(40L + it))), 260) }
        runBlocking {
            graph.telemetry.resume(mode)?.let {
                it.forfeit()
                graph.telemetry.checkpoint(it).await()
            }
        }
    }

    @Test fun pureGameplay() {
        val graph = testGraph("pure")
        history(graph, GameMode.PURE)
        findGame(graph, GameMode.PURE) {
            it.comboStreak in 3..6 && it.streakMovesRemaining == 2 && it.board.mask.bits.countOneBits() in 24..36 &&
                (0..2).count { s -> it.piece(s) != null } == 3
        }
        open(graph) {
            assertTrue(shows("PURE"))
            assertTrue(shows("HOLES"))
            assertFalse("Surge must not appear in Pure", shows("Surge"))
            png("pure_gameplay")
        }
    }

    private fun bestClear(game: GameEngine): Triple<Int, Int, Int> {
        var best = Triple(-1, -1, 0)
        for (slot in 0..2) {
            val def = game.piece(slot)?.def ?: continue
            for (at in 0..63) {
                if (!game.board.canPlace(def, at / 8, at % 8)) continue
                val lines = BoardBitmask(game.board.mask.bits or def.maskAt(at)).detectCompletedLines().count
                if (lines > best.third) best = Triple(slot, at, lines)
            }
        }
        return best
    }

    @Test fun dragGhostPreview() {
        val feedback = RecordingFeedback()
        val graph = testGraph("drag", feedback)
        history(graph, GameMode.PURE)
        findGame(graph, GameMode.PURE) {
            val best = bestClear(it)
            best.third >= 2 && it.comboStreak >= 2 && best.second / 8 in 2..5 && it.piece(best.first)!!.def.cellCount >= 3 &&
                (0..2).count { s -> it.piece(s) != null } == 3
        }
        open(graph) {
            val game = graph.session.engine!!
            val (slot, anchor, lines) = bestClear(game)
            val def = game.piece(slot)!!.def
            val f = field()
            // A third of a cell off target: magnetism must still find it.
            drag(f.slotX(slot), f.slotY, f.fingerX(def, anchor) + f.g.cell * .2f, f.fingerY(def, anchor) - f.g.cell * .3f)
            idle(200)
            png("drag_ghost_preview")
            assertTrue("active ${graph.session.active}, busy ${graph.session.busy}, heard ${feedback.sounds}, " +
                "sees ${texts()}", shows("+$lines LINES"))
            val moves = game.moves
            touch(MotionEvent.ACTION_UP, f.fingerX(def, anchor), f.fingerY(def, anchor))
            assertEquals(moves + 1, game.moves)
            assertEquals(lines, game.lastMove.lines.count)
            idle(120)
            png("extra_clear_wave")
            idle(1200)
            assertEquals(-1f, graph.session.fx.clockMs)
        }
    }

    private fun fluxBoard(s: GameSnapshot): BoardState {
        val board = s.board.copy()
        val filled = (0..63).filter { (board.mask.bits shr it) and 1uL != 0uL }
        val wanted = listOf(NOVA to 0, PRISM to 0, AMP to 0, ARMOR to 2, ARMOR to 1, NOVA to 0, ARMOR to 2)
        for ((n, special) in wanted.withIndex()) {
            val i = filled[(n * filled.size + filled.size / 2) / wanted.size]
            board.setCell(i, board.colorId(i), special.first, special.second.toByte())
        }
        return board
    }

    @Test fun fluxGameplay() {
        val graph = testGraph("flux")
        history(graph, GameMode.FLUX)
        val game = findGame(graph, GameMode.FLUX) {
            it.board.mask.bits.countOneBits() in 34..46 && PieceCatalog.dealt.count { p -> it.board.findAllValidPlacements(p) == 0uL } >= 5
        }
        rewriteSession(graph, game) { s ->
            val board = fluxBoard(s)
            val stuck = PieceCatalog.dealt.filter { board.findAllValidPlacements(it) == 0uL }.sortedBy { it.cellCount }
            assertTrue("Need three blocked shapes, have ${stuck.size}", stuck.size >= 3)
            s.copy(board = board, charge = 72, tray = listOf(TrayPiece(stuck[0], PRISM, 1), TrayPiece(stuck[1]),
                TrayPiece(stuck[stuck.size / 2], ARMOR, 0)))
        }
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.FLUX
        open(graph) {
            assertTrue(graph.session.hud.rescue)
            assertTrue(shows("BOARD LOCKED — USE SURGE RESCUE"))
            assertTrue(shows("FORFEIT"))
            png("flux_gameplay")
            click("PURGE")
            idle(100)
            assertTrue(shows("FIRE PURGE"))
            png("extra_flux_purge_aim")
            click("FIRE PURGE")
            idle(110)
            png("extra_flux_chain")
            idle(1200)
            assertTrue(graph.session.engine!!.charge < 72)
        }
    }

    @Test fun amoledNerdHud() {
        val graph = testGraph("amoled")
        graph.settings.update { it.copy(theme = AppTheme.AMOLED_BLACK, blockStyle = BlockStyle.NEON_WIRE, liveHud = LiveHudMode.NERD) }
        history(graph, GameMode.PURE)
        findGame(graph, GameMode.PURE) { it.board.mask.bits.countOneBits() in 26..38 && it.comboStreak >= 2 &&
            (0..2).count { s -> it.piece(s) != null } >= 2 }
        open(graph) {
            for (text in listOf("OCC", "HOLES", "ROUGH", "MAX□", "AVG", "NB-")) assertTrue(text, shows(text))
            png("amoled_nerd_hud")
            graph.settings.update { it.copy(theme = AppTheme.HIGH_CONTRAST, blockStyle = BlockStyle.BEVEL_TACTILE) }
            idle(100)
            png("extra_high_contrast")
            graph.settings.update { it.copy(theme = AppTheme.NORD_SLATE, blockStyle = BlockStyle.MINIMAL_FLAT,
                trayLayout = TrayLayout.COMPACT, liveHud = LiveHudMode.OFF) }
            idle(100)
            png("extra_nord_compact")
        }
    }

    @Test fun gameOver() {
        var now = 0L
        val graph = testGraph("over", clock = { now })
        repeat(2) { Bot(it, .1).play(graph, GameEngine(RunInfo(GameMode.PURE, seedOf(40L + it))), 60) }
        runBlocking { graph.telemetry.resume(GameMode.PURE)?.let { it.forfeit(); graph.telemetry.checkpoint(it).await() } }
        // One move from the end of a long run, then the losing move is played for real.
        var last = 0
        val seed = (1L..60L).first { s ->
            val g = GameEngine(RunInfo(GameMode.PURE, seedOf(s)))
            val bot = Bot(s.toInt(), .8)
            while (g.death == null && g.moves < 200) bot.choose(g)!!.let { (slot, at) -> g.place(slot, at / 8, at % 8) }
            last = g.moves - 1
            g.death != null && g.moves > 70
        }
        val bot = Bot(seed.toInt(), .8)
        bot.playExactly(graph, GameEngine(RunInfo(GameMode.PURE, seedOf(seed))), last)
        open(graph) {
            val session = graph.session
            val (slot, at) = bot.choose(session.engine!!)!!
            now += 1050 // A fixed final think time, independent of IO scheduling.
            assertNotNull(session.grab(slot))
            assertTrue(session.drop(slot, at / 8, at % 8, 1))
            assertNotNull(session.report)
            idle(1500)
            for (text in listOf("Run over", "PLAY AGAIN", "REPLAY SEED", "INSPECT RUN", "DISMISS", "NEW BEST")) assertTrue(text, shows(text))
            png("game_over")
            click("DISMISS")
            assertTrue(shows("RESULTS"))
            click("RESULTS")
            idle(900)
            click("INSPECT RUN")
            await("Run post-mortem")
            await("Move by move")
        }
    }

    @Test fun telemetryLab() {
        val graph = testGraph("lab")
        fillHistory(graph)
        open(graph) {
            click("TELEMETRY")
            await("Score distribution")
            png("telemetry_overview")
            click("BOARD")
            await("Where blocks land")
            png("telemetry_board")
            click("CADENCE")
            await("Your day")
            png("extra_telemetry_cadence")
            click("PIECES")
            await("Nemesis pieces")
            png("telemetry_pieces")
            click("RUNS")
            await("streak")
            png("extra_telemetry_runs")
        }
        val run = runBlocking { graph.telemetry.runs() }.first { it.moves in 45..110 && it.lines > 12 }
        val lab = LabState().apply { openRun = run.runId }
        onPhone({ NullBlockRoot(graph, Tab.TELEMETRY, lab) }) {
            await("REPLAY SEED")
            png("run_post_mortem")
            click("REPLAY SEED")
            pumpUntil("the replay") { !graph.session.busy && graph.session.engine?.moves == 0 }
            idle(300)
            assertEquals(run.mode, graph.session.engine!!.info.mode)
            assertEquals(ActiveGame.BLOCK, graph.games.game)
            assertEquals(run.seedCode, SeedCode.encode(graph.session.engine!!.info.seed))
            assertTrue(shows("Board, "))
        }
    }

    @Test fun settingsAndSheets() {
        val graph = testGraph("settings")
        runBlocking { graph.telemetry.checkpoint(GameEngine(RunInfo(GameMode.PURE, seedOf(42)))).await() }
        open(graph) {
            assertTrue("no average before the first move", shows("AVG –"))
            click("New run")
            idle(400)
            assertTrue(shows("START RANDOM SEED"))
            png("extra_new_run")
            click("Close")
            click("Seed and fairness")
            idle(400)
            assertTrue(shows("A 58-piece bag"))
            png("extra_fairness")
            click("Close")
            click("SETTINGS")
            click("FEEL")
            idle(300)
            for (text in listOf("Block FX", "Crystal FX", "Word FX", "Off", "Subtle", "Rich", "Hyper")) assertTrue(text, shows(text))
            assertTrue("in the order of the games", bounds("Block FX", true).top < bounds("Crystal FX", true).top &&
                bounds("Crystal FX", true).top < bounds("Word FX", true).top)
            for (next in CrystalFxDensity.entries) {
                clickBeside("Crystal FX", next.name.lowercase().replaceFirstChar { it.uppercase() })
                assertEquals(next, graph.settings.settings.value.crystalFx)
            }
            clickBeside("Crystal FX", "Rich")
            for (next in WordFxDensity.entries) {
                clickBeside("Word FX", next.name.lowercase().replaceFirstChar { it.uppercase() })
                assertEquals(next, graph.settings.settings.value.wordFx)
            }
            assertEquals("each game keeps its own", CrystalFxDensity.RICH, graph.settings.settings.value.crystalFx)
            clickBeside("Word FX", "Rich")
            png("settings")
            click("DATA")
            drag(540f, 1900f, 540f, 300f)
            touch(MotionEvent.ACTION_UP, 540f, 300f)
            idle(1200)
            assertTrue(shows("RESET ALL STATS"))
            png("extra_settings_data")
            click("RESET ALL STATS")
            assertTrue(shows("across Block, Crystal and Words, in all 15 modes"))
            click("CANCEL")
            click("THEME")
            click("Nord")
            click("PIECES")
            click("Wire")
            click("FEEL")
            click("High")
            idle(50)
            with(graph.settings.settings.value) {
                assertEquals(AppTheme.NORD_SLATE, theme)
                assertEquals(BlockStyle.NEON_WIRE, blockStyle)
            }
        }
    }

    @Test fun choosingADeal() {
        val graph = testGraph("dealing")
        fun Phone.start() {
            pumpUntil("the new run") { !graph.session.busy }
            idle(400)
        }
        open(graph) {
            assertEquals(BlockDealing.WEIGHTED, graph.session.engine!!.info.dealing)
            click("New run")
            idle(400)
            assertTrue(shows("Weighted deal, as chosen in Settings."))
            assertTrue(shows("NW-XXXX"))
            png("dealing_new_run")
            click("DAILY")
            assertFalse(shows("as chosen in Settings"))
            click("PURE")
            // An old code still plays the deal it came from.
            val old = SeedCode.encode(seedOf(42))
            type("Seed code", old)
            assertTrue(shows("Ready to play with the random deal."))
            png("dealing_old_code")
            click("START THIS SEED")
            start()
            val expected = GameEngine(RunInfo(GameMode.PURE, seedOf(42)))
            assertEquals(old, graph.session.engine!!.info.seedCode)
            assertEquals((0..2).map(expected::piece), (0..2).map { graph.session.engine!!.piece(it) })
            click("Seed and fairness")
            idle(400)
            assertTrue(shows("A 58-piece bag") && !shows("Weighted shapes"))
            click("Close")

            click("SETTINGS")
            click("FEEL")
            idle(300)
            assertTrue(selected("Weighted") && shows("every tray can be finished"))
            png("dealing_settings")
            clickBeside("Dealing", "Random")
            assertTrue(selected("Random") && shows("some trays are impossible"))
            assertEquals(BlockDealing.RANDOM, graph.settings.settings.value.dealing)
            png("dealing_settings_random")
            assertEquals("nothing is cut", emptyList<String>(), cut())
            clickBeside("Dealing", "Weighted")
            click("PLAY")
            click("New run")
            click("START RANDOM SEED")
            start()
            assertEquals(BlockDealing.WEIGHTED, graph.session.engine!!.info.dealing)
            click("Seed and fairness")
            idle(400)
            for (text in listOf("Every tray can be finished", "Weighted shapes", "rules v2", "What the deal can't see", "NW-")) assertTrue(text, shows(text))
            height = 5200
            idle(400)
            png("dealing_fairness")
        }
    }

    /** One soft pop for every choice that changes something, and none where a choice has a sound of its own. */
    @Test fun controlsPopOnceAndOnlyWhenTheyMay() {
        val feedback = RecordingFeedback()
        val graph = testGraph("pops", feedback)
        fun pops() = feedback.sounds.count { it == Sfx.UI_POP }
        open(graph) {
            fun Phone.pop(what: String, wanted: Int, tap: Phone.() -> Unit) {
                val before = pops()
                tap()
                assertEquals(what, wanted, pops() - before)
            }
            /** Every kind of control there is, each used once. */
            fun Phone.tour(each: Int) {
                pop("a bottom tab", each) { click("TELEMETRY") }
                pop("another game", each) { click("CRYSTAL") }
                pop("and back", each) { click("BLOCK") }
                pop("settings", each) { click("SETTINGS") }
                pop("a theme", each) { click("Nord") }
                pop("the same theme again", 0) { click("Nord") }
                pop("a surface", each) { click("Checker") }
                pop("a settings tab", each) { click("PIECES") }
                pop("a texture", each) { click("Jelly") }
                pop("a gem finish", each) { click("Candy") }
                pop("a gem set", each) { click("Celestial") }
                pop("a gem shape", each) { click("Paw") }
                pop("letter tiles", each) { click("Soft tiles") }
                pop("feel", each) { click("FEEL") }
                pop("block effects", each) { clickBeside("Block FX", "Reduced") }
                pop("a swap hint", each) { clickBeside("Swap hint", "15 s") }
                pop("a sound pack plays itself", 0) { clickBeside("Sound pack", "Cozy") }
                pop("crystal effects play themselves", 0) { clickBeside("Crystal FX", "Hyper") }
                pop("so do word effects", 0) { clickBeside("Word FX", "Hyper") }
                pop("haptics are felt", 0) { clickBeside("Haptics", "Strong") }
                pop("the board", each) { click("PLAY") }
                pop("a sheet", each) { click("New run") }
                pop("a mode in it", each) { click("FLUX") }
                pop("closing it", each) { click("Close") }
                pop("another sheet", each) { click("Seed and fairness") }
                pop("on to a new run", each) { click("PLAY ANOTHER SEED") }
                pop("starting it", each) { click("START RANDOM SEED") }
                pumpUntil("the new run") { !graph.session.busy }
                idle(300)
            }
            fun fresh(change: (AppSettings) -> AppSettings) {
                graph.settings.update { change(AppSettings()) }
                idle(50)
            }
            for (juice in listOf(JuiceLevel.LIVELY, JuiceLevel.JUICY)) {
                fresh { it.copy(juice = juice) }
                tour(1)
            }
            fresh { it.copy(audio = AudioVolume.OFF) }
            tour(0)
            fresh { it.copy(juice = JuiceLevel.CALM) }
            tour(0)

            fresh { it }
            click("SETTINGS")
            click("FEEL")
            pop("JUICY says so", 1) { clickBeside("Juice", "Juicy") }
            pop("CALM is calm at once", 0) { clickBeside("Juice", "Calm") }
            pop("and LIVELY speaks up", 1) { clickBeside("Juice", "Lively") }
            feedback.sounds.clear()
            clickBeside("Sound", "High")
            assertEquals("the volume is heard in the sample", listOf(Sfx.CLEAR_3), feedback.sounds)
            // A drag down the page picks nothing, so it says nothing.
            pop("scrolling", 0) {
                drag(540f, 1900f, 540f, 700f)
                touch(MotionEvent.ACTION_UP, 540f, 700f)
                idle(900)
            }
        }
    }

    /** Plays [mode] until [wanted] has just happened, and saves the board one move before it. */
    private fun brink(graph: AppGraph, mode: GameMode, care: Double, wanted: (GameEngine) -> Boolean): Bot {
        for (seed in 1L..200L) {
            val game = GameEngine(RunInfo(mode, seedOf(seed)))
            val bot = Bot(seed.toInt(), care)
            // The same pace playExactly will keep, so a Blitz clock agrees too.
            val clock = Bot(99, 1.0)
            while (game.death == null && game.moves < 160) {
                val (slot, at) = bot.choose(game) ?: break
                val timing = clock.timing(game, 0)
                game.advanceActiveTime(timing.thinkMs + timing.dragMs)
                if (game.death != null) break
                game.place(slot, at / 8, at % 8)
                if (wanted(game)) return Bot(seed.toInt(), care).apply {
                    playExactly(graph, GameEngine(RunInfo(mode, seedOf(seed))), game.moves - 1)
                }
            }
        }
        error("No such moment")
    }

    @Test fun blitzClock() {
        val feedback = RecordingFeedback()
        val graph = testGraph("blitzshot", feedback)
        history(graph, GameMode.BLITZ, 2)
        val bot = brink(graph, GameMode.BLITZ, .95) { it.moves in 12..30 && it.lastMove.lines.count >= 2 &&
            it.lastMove.timeBonusMs > 0 && it.board.mask.bits.countOneBits() in 20..34 }
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.BLITZ
        open(graph) {
            for (text in listOf("BLOCK", "CRYSTAL", "PURE", "DAILY", "FLUX", "ZEN", "BLITZ", "seconds left")) assertTrue(text, shows(text))
            val session = graph.session
            val (slot, at) = bot.choose(session.engine!!)!!
            assertNotNull(session.grab(slot))
            assertTrue(session.drop(slot, at / 8, at % 8, 0))
            assertTrue(session.engine!!.lastMove.timeBonusMs > 0)
            idle(300)
            png("block_zen_blitz")
            // Down to the last seconds, with nobody at the board.
            idle(maxOf(0, session.engine!!.blitzRemainingMs - 8400))
            png("extra_blitz_last_seconds")
            feedback.sounds.clear()
            idle(8400 + 900)
            assertEquals(DeathReason.TIME_UP, session.report!!.reason)
            assertEquals(List(5) { Sfx.BLITZ_TICK_LOW } + Sfx.GAME_OVER, feedback.sounds)
            for (text in listOf("Time's up", "90s BLITZ", "moves a minute", "PLAY AGAIN")) assertTrue(text, shows(text))
            assertFalse(shows("Killer piece"))
            png("block_time_up")
        }
    }

    @Test fun zenReliefAndFinish() {
        val feedback = RecordingFeedback()
        val graph = testGraph("zenshot", feedback)
        val bot = brink(graph, GameMode.ZEN, .2) { it.zenReliefs == 2 && it.lastMove.reliefCells != 0uL }
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.ZEN
        open(graph) {
            val session = graph.session
            assertTrue(shows("1 relief so far"))
            feedback.sounds.clear()
            val (slot, at) = bot.choose(session.engine!!)!!
            assertNotNull(session.grab(slot))
            assertTrue(session.drop(slot, at / 8, at % 8, 0))
            assertTrue(session.engine!!.lastMove.reliefCells != 0uL)
            idle(330)
            assertTrue(shows("ZEN RELIEF") || shows("2 reliefs so far"))
            png("extra_block_zen_relief")
            assertTrue(Sfx.ZEN_RELIEF in feedback.sounds)
            assertFalse(Sfx.GAME_OVER in feedback.sounds)
            idle(1500)
            assertEquals(-1f, session.fx.clockMs)
            click("FINISH")
            assertNull("asks first", session.report)
            click("END RUN")
            idle(1500)
            for (text in listOf("Zen complete", "reliefs", "INSPECT RUN")) assertTrue(text, shows(text))
            assertFalse(shows("Killer piece"))
            png("extra_block_zen_complete")
            click("INSPECT RUN")
            await("Move by move")
            assertTrue(shows("after 2 reliefs"))
            assertFalse(shows("ended the run"))
        }
    }

    @Test fun anEarlyEndIsNotBlamedOnAPiece() {
        val graph = testGraph("early")
        open(graph) {
            val (slot, at) = Bot(1, 1.0).choose(graph.session.engine!!)!!
            assertNotNull(graph.session.grab(slot))
            assertTrue(graph.session.drop(slot, at / 8, at % 8, 0))
            graph.session.forfeit()
            idle(1500)
            for (text in listOf("Session ended", "Ended early", "PLAY AGAIN")) assertTrue(text, shows(text))
            assertFalse(shows("Killer piece"))
            assertFalse(shows("Run over"))
        }
    }

    /** Six filters and five modes at 360 dp: every label whole, and none touching the next. */
    @Test fun everySegmentHasRoomForItsLabel() {
        val graph = testGraph("segments")
        open(graph) {
            click("TELEMETRY")
            await("No finished runs here")
            for (mode in listOf("ALL", "PURE", "DAILY", "FLUX", "ZEN", "BLITZ")) {
                click(mode)
                assertTrue(mode, selected(mode))
            }
            fun roomy(vararg names: String) = names.toList().zipWithNext().forEach { (a, b) ->
                assertTrue("$a and $b", bounds(a, exact = true).right <= bounds(b, exact = true).left)
                assertEquals("$a and $b share a row", bounds(a, exact = true).top, bounds(b, exact = true).top)
            }
            roomy("PURE", "DAILY", "FLUX", "ZEN", "BLITZ")
            roomy("TODAY", "7D", "30D")
            roomy("OVERVIEW", "CADENCE", "PIECES", "RUNS")
        }
    }
}
