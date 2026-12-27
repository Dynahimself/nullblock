package dev.dyna.nullblock.ui

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.*
import dev.dyna.nullblock.ui.crystal.*
import dev.dyna.nullblock.ui.game.FieldStrokes
import dev.dyna.nullblock.ui.stats.CrystalLabState
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.NullBlockTheme
import dev.dyna.nullblock.ui.theme.palette
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Renders every key state of Crystal at 1080 by 2400 from real engine and database content. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class CrystalScreensTest : GraphTest() {
    private fun crystal(name: String, mode: CrystalMode, clock: (() -> Long)? = null, feedback: RecordingFeedback = RecordingFeedback()): AppGraph {
        val graph = if (clock == null) testGraph(name, feedback) else testGraph(name, feedback, clock)
        graph.games.game = ActiveGame.CRYSTAL
        CrystalModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        return graph
    }

    /** One finished run, so the best score line has something to say. */
    private fun past(graph: AppGraph, mode: CrystalMode) {
        val game = CrystalEngine(crystalInfo(mode, 77))
        CrystalBot(4, .95).play(graph, game, 40)
        if (!game.isOver) game.forfeit()
        graph.crystalTelemetry.checkpoint(game)
    }

    private fun open(graph: AppGraph, block: Phone.() -> Unit) {
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the saved crystals") { graph.crystalSession.engine != null && !graph.crystalSession.busy }
            idle(600)
            block()
        }
    }

    private fun begun(graph: AppGraph, mode: CrystalMode, moves: Int, seed: Long = 9): CrystalEngine {
        val game = CrystalEngine(CrystalRunInfo(mode, seedOf(seed)))
        CrystalBot(8, .7).play(graph, game, moves)
        return game
    }

    private fun plant(board: CrystalBoard, specials: Map<Int, CrystalSpecial>) = board.copy().apply {
        for ((cell, special) in specials) set(cell, color(cell), special)
    }

    /** Every cut and every special in every theme, large enough to judge the drawing itself. */
    @Test fun gemSheet() = onPhone({
        Column {
            for (pair in AppTheme.entries.chunked(2)) Row(Modifier.fillMaxWidth().weight(1f)) {
                for (theme in pair) NullBlockTheme(AppSettings(theme = theme)) {
                    val p = LocalPalette.current
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().background(p.well).padding(4.dp)) {
                        // The largest square that leaves every cut and every special whole, however many themes there are.
                        val side = minOf(maxWidth / CrystalColor.entries.size, maxHeight / CrystalSpecial.entries.size)
                        Column(Modifier.fillMaxSize(), Arrangement.SpaceEvenly) {
                            for (special in CrystalSpecial.entries) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                                for (color in CrystalColor.entries) CrystalGlyph(color, side, special = special)
                            }
                        }
                    }
                }
            }
        }
    }) { png("extra_gem_sheet") }

    @Test fun classic() {
        val graph = crystal("classic", CrystalMode.CLASSIC)
        past(graph, CrystalMode.CLASSIC)
        begun(graph, CrystalMode.CLASSIC, 11)
        open(graph) {
            for (text in listOf("BLOCK", "CRYSTAL", "CLASSIC", "DAILY", "ZEN", "BLITZ", "ARCANE", "19 moves left", "SWAPS"))
                assertTrue(text, shows(text))
            assertFalse("Surge belongs to Arcane", shows("SHATTER"))
            png("crystal_classic")
            // Tap a gem: the reticle and the four ways out of it.
            val f = crystals()
            touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
            touch(MotionEvent.ACTION_UP, f.x(27), f.y(27))
            png("extra_crystal_selected")
        }
    }

    @Test fun arcaneSpecials() {
        val graph = crystal("arcane", CrystalMode.ARCANE)
        past(graph, CrystalMode.ARCANE)
        val game = begun(graph, CrystalMode.ARCANE, 9)
        rewriteCrystals(graph, game) { s ->
            s.copy(charge = 72, board = plant(s.board, mapOf(10 to CrystalSpecial.BEAM_H, 21 to CrystalSpecial.BEAM_V,
                35 to CrystalSpecial.NOVA, 44 to CrystalSpecial.PRISM, 49 to CrystalSpecial.NOVA, 54 to CrystalSpecial.BEAM_H)))
        }
        open(graph) {
            for (text in listOf("SHATTER", "TRANSMUTE", "Arcane surge", "26 moves left")) assertTrue(text, shows(text))
            png("crystal_arcane_specials")
            click("TRANSMUTE")
            for (text in listOf("AUTO", "BEAM H", "BEAM V", "NOVA", "CANCEL")) assertTrue(text, shows(text))
            val f = crystals()
            touch(MotionEvent.ACTION_DOWN, f.x(28), f.y(28))
            png("extra_crystal_transmute_aim")
            touch(MotionEvent.ACTION_CANCEL, f.x(28), f.y(28))
            click("CANCEL")
            assertEquals(CrystalAim.NONE, graph.crystalSession.aim)
            assertEquals(72, graph.crystalSession.hud.charge)
        }
    }

    @Test fun hyperFx() {
        val graph = crystal("hyper", CrystalMode.CLASSIC)
        graph.settings.update { it.copy(crystalFx = CrystalFxDensity.HYPER) }
        val game = begun(graph, CrystalMode.CLASSIC, 6)
        // A prism beside a nova: every crystal of the nova's hue becomes a nova and goes off.
        rewriteCrystals(graph, game) { s ->
            s.copy(board = plant(s.board, mapOf(27 to CrystalSpecial.PRISM, 28 to CrystalSpecial.NOVA,
                14 to CrystalSpecial.BEAM_H, 49 to CrystalSpecial.BEAM_V, 53 to CrystalSpecial.PRISM)))
        }
        open(graph) {
            val f = crystals()
            touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
            touch(MotionEvent.ACTION_MOVE, f.x(27) + f.g.cell * .4f, f.y(27))
            touch(MotionEvent.ACTION_UP, f.x(27) + f.g.cell * .4f, f.y(27))
            assertEquals(MegaComboKind.PRISM_NOVA, graph.crystalSession.engine!!.lastMove.metrics.megaComboKind)
            val fx = graph.crystalSession.fx
            pumpUntil("the prism's flash") { fx.flashAt > 0f && fx.clockMs > fx.flashAt + 50 }
            assertTrue(shows("PRISM NOVA"))
            png("extra_crystal_prism_flash")
            // By now the converted novas have set off both beams and the second prism.
            val all = setOf(LightPool.BEAM_H, LightPool.BEAM_V, LightPool.NOVA, LightPool.ARCS)
            fun burning() = (0 until fx.lights.count).map { fx.lights.kind[it] }.toSet()
            pumpUntil("beams, novas and arcs at once") {
                idle(8)
                burning().containsAll(all)
            }
            idle(16)
            assertTrue("${fx.shards.count}", fx.shards.count > 100)
            png("crystal_hyper_fx")
            idle(4000)
            assertEquals(-1f, fx.clockMs)
            assertEquals(0, fx.shards.count + fx.lights.count)
        }
    }

    @Test fun amoledNerd() {
        val graph = crystal("amoledgems", CrystalMode.DAILY)
        graph.settings.update { it.copy(theme = AppTheme.AMOLED_BLACK, liveHud = LiveHudMode.NERD) }
        open(graph) {
            val bot = CrystalBot(2, 1.0)
            repeat(5) {
                val (a, b) = bot.choose(graph.crystalSession.engine!!.board)
                assertTrue(graph.crystalSession.swap(a, b, bot.timing(0)))
                idle(3200)
            }
            for (text in listOf("SWAPS", "MAX DEPTH", "CRAFTED", "MISSED", "AVG", "NB-")) assertTrue(text, shows(text))
            png("crystal_amoled")
            graph.settings.update { it.copy(theme = AppTheme.HIGH_CONTRAST) }
            idle(100)
            png("extra_crystal_contrast")
            graph.settings.update { it.copy(theme = AppTheme.NORD_SLATE, liveHud = LiveHudMode.OFF) }
            idle(100)
            png("extra_crystal_nord")
        }
    }

    @Test fun blitz() {
        val graph = crystal("crystalblitz", CrystalMode.BLITZ)
        open(graph) {
            val session = graph.crystalSession
            session.startRun(CrystalRunInfo(CrystalMode.BLITZ, seedOf(12)))
            pumpUntil("the run") { !session.busy }
            idle(9000)
            val bot = CrystalBot(6, .9)
            do {
                idle(1500)
                val (a, b) = bot.choose(session.engine!!.board)
                assertTrue(session.swap(a, b, bot.timing(0)))
            } while (session.engine!!.lastMove.timeBonusMs < 1500 || session.hud.moves < 5)
            idle(260)
            assertTrue(shows("seconds left"))
            assertTrue(shows("1.5×") || shows("Peak chain"))
            assertFalse(shows("moves left"))
            png("crystal_blitz")
        }
    }

    @Test fun zenAndFinish() {
        val feedback = RecordingFeedback()
        val graph = crystal("crystalzen", CrystalMode.ZEN, feedback = feedback)
        open(graph) {
            assertFalse("nothing to finish yet", shows("FINISH"))
            val bot = CrystalBot(1, 1.0)
            repeat(3) {
                val (a, b) = bot.choose(graph.crystalSession.engine!!.board)
                graph.crystalSession.swap(a, b, bot.timing(0))
                idle(2700)
            }
            png("extra_crystal_zen")
            click("FINISH")
            assertNull("asks first", graph.crystalSession.report)
            click("KEEP PLAYING")
            click("FINISH")
            click("END RUN")
            assertNotNull(graph.crystalSession.report)
            idle(1200)
            assertTrue(shows("Zen complete"))
            assertFalse(shows("Killer"))
        }
    }

    @Test fun gameOver() {
        var now = 0L
        val graph = crystal("crystalover", CrystalMode.CLASSIC, { now })
        past(graph, CrystalMode.CLASSIC)
        begun(graph, CrystalMode.CLASSIC, 29, seed = 21)
        open(graph) {
            val session = graph.crystalSession
            assertTrue(shows("1 move left"))
            now += 1400
            val (a, b) = CrystalBot(3, 1.0).choose(session.engine!!.board)
            assertTrue(session.swap(a, b, session.timing(0)))
            assertNotNull(session.report)
            idle(4000)
            for (text in listOf("Moves spent", "PLAY AGAIN", "REPLAY SEED", "INSPECT RUN", "DISMISS", "Swaps", "Crystals", "Peak chain",
                "Specials", "Mega combos", "Active time")) assertTrue(text, shows(text))
            png("crystal_game_over")
            click("DISMISS")
            assertTrue(shows("RESULTS"))
            click("RESULTS")
            idle(900)
            click("INSPECT RUN")
            await("Swap by swap")
            assertTrue(shows("Run post-mortem"))
        }
    }

    @Test fun telemetry() {
        val graph = crystal("crystallab", CrystalMode.CLASSIC)
        fillCrystalHistory(graph)
        open(graph) {
            click("TELEMETRY")
            await("Score distribution")
            png("crystal_telemetry_overview")
            click("BOARD")
            await("Board health")
            png("crystal_telemetry_board")
            click("CLEARS")
            assertTrue(shows("Where crystals clear"))
            click("CADENCE")
            await("Your day")
            png("extra_crystal_cadence")
            click("GEMS")
            await("Mega combos")
            for (text in listOf("Ruby", "Amber", "Emerald", "Sapphire", "Amethyst", "Quartz", "Cross cleave", "Supernova", "Hyper cross",
                "Prism storm", "Prism nova", "Total annihilation")) assertTrue(text, shows(text))
            png("crystal_telemetry_gems")
            click("RUNS")
            await("chain")
            png("extra_crystal_runs")
            // One tap to the other game's numbers and back.
            click("BLOCK")
            await("No finished runs here")
            click("CRYSTAL")
            await("chain")
        }
        val run = runBlocking { graph.crystalTelemetry.runs() }.first { it.mode == CrystalMode.ARCANE && it.megaCombos > 0 }
        val lab = CrystalLabState().apply { openRun = run.runId }
        onPhone({ NullBlockRoot(graph, Tab.TELEMETRY, crystalLab = lab) }) {
            await("Swap by swap")
            png("crystal_post_mortem")
            click("REPLAY SEED")
            pumpUntil("the replay") { !graph.crystalSession.busy && graph.crystalSession.engine?.moves == 0 }
            idle(300)
            assertEquals(CrystalMode.ARCANE, graph.crystalSession.mode)
            assertEquals(run.seedCode, graph.crystalSession.engine!!.info.seedCode)
            assertEquals(ActiveGame.CRYSTAL, graph.games.game)
            assertTrue(shows("Crystal board"))
        }
    }

    @Test fun sheets() {
        val graph = crystal("crystalsheets", CrystalMode.CLASSIC)
        open(graph) {
            assertTrue("nothing to report yet", shows("PEAK – · AVG –"))
            click("New run")
            idle(400)
            assertTrue(shows("START RANDOM SEED"))
            click("ARCANE")
            assertTrue(shows("35 swaps, 5 hues"))
            png("extra_crystal_new_run")
            click("Close")
            click("Seed and fairness")
            idle(400)
            for (text in listOf("SplitMix64", "Match 4 in a row", "Match an L or a T", "Match 5 in a row", "+1000", "×1.5", "Cross cleave"))
                assertTrue(text, shows(text))
            assertFalse(shows("Weighted shapes"))
            png("extra_crystal_fairness")
            click("Close")
            // From Settings, either game's rules, whichever is being played.
            click("SETTINGS")
            idle(200)
            click("DATA")
            click("FAIRNESS AND SCORING")
            idle(400)
            click("BLOCK")
            assertTrue(shows("Weighted shapes"))
            png("extra_fairness_switcher")
            click("PLAY ANOTHER SEED")
            click("START RANDOM SEED")
            idle(500)
            assertEquals(ActiveGame.BLOCK, graph.games.game)
            assertTrue("a started run goes straight to its board", shows("Board, "))
        }
    }

    private fun Phone.tap(f: CrystalField, cell: Int) {
        touch(MotionEvent.ACTION_DOWN, f.x(cell), f.y(cell))
        touch(MotionEvent.ACTION_UP, f.x(cell), f.y(cell))
    }

    private fun swaps(session: CrystalSession) = Reference(session.engine!!.board).swaps()

    @Test fun aTapThatHurriesACascadeSelectsNothing() {
        val graph = crystal("hurry", CrystalMode.ZEN)
        open(graph) {
            val s = graph.crystalSession
            val f = crystals()
            repeat(4) { round ->
                val (from, to) = CrystalBot(round, 1.0).choose(s.engine!!.board)
                assertTrue(s.swap(from, to, s.timing(0)))
                idle(24)
                assertFalse(s.fx.settled)
                // The engine already knows these two may trade places. The player cannot.
                val (a, b) = swaps(s).first()
                val moves = s.hud.moves
                tap(f, a)
                assertFalse("still falling, only faster", s.fx.settled)
                val left = s.fx.settleMs - s.fx.clockMs
                idle(4000)
                assertTrue("$left", s.fx.settled)
                val rested = render()
                tap(f, b)
                assertEquals("the hurried tap had chosen $a", moves, s.hud.moves)
                assertFalse("this one is a choice", rested.sameAs(render()))
                tap(f, b)
                assertTrue("and nothing else was chosen", rested.sameAs(render()))
                tap(f, a)
                tap(f, b)
                assertEquals("an ordinary pair of taps", moves + 1, s.hud.moves)
                idle(4000)
            }
        }
    }

    @Test fun armingAnAbilityPutsTheChosenGemDown() {
        val graph = crystal("armed", CrystalMode.ARCANE)
        val game = begun(graph, CrystalMode.ARCANE, 3)
        rewriteCrystals(graph, game) { it.copy(charge = 100) }
        open(graph) {
            val s = graph.crystalSession
            // Armed and thought better of: the choice is still gone.
            val before = render()
            tap(crystals(), 12)
            assertFalse(before.sameAs(render()))
            click("TRANSMUTE")
            click("CANCEL")
            assertTrue(before.sameAs(render()))
            for (ability in listOf("TRANSMUTE", "SHATTER")) {
                val f = crystals()
                val target = (0..63).first { s.engine!!.board.special(it) == CrystalSpecial.NONE && it / 8 == 6 }
                tap(f, 12)
                click(ability)
                val armed = crystals()
                tap(armed, target)
                assertEquals("$ability fired", CrystalAim.NONE, s.aim)
                assertTrue(s.fx.boardMs >= 0f)
                idle(4000)
                // Gone for good: a legal partner of 12 is a fresh choice, not a swap. Otherwise any choice repaints.
                val rested = render()
                val partner = swaps(s).firstOrNull { (a, b) -> a == 12 || b == 12 }?.let { (a, b) -> if (a == 12) b else a } ?: 13
                val moves = s.hud.moves
                val still = crystals()
                tap(still, partner)
                assertEquals("$ability left 12 chosen", moves, s.hud.moves)
                assertFalse(rested.sameAs(render()))
                tap(still, partner)
                assertTrue("$ability left something chosen", rested.sameAs(render()))
            }
        }
    }

    /** The engine's board is the end of the cascade, so while gems fall nothing may be drawn from it. */
    @Test fun theReticleDrawsNoGemWhileTheBoardIsMoving() {
        val graph = crystal("reticle", CrystalMode.ARCANE)
        val game = begun(graph, CrystalMode.ARCANE, 3)
        rewriteCrystals(graph, game) { it.copy(charge = 100) }
        open(graph) {
            val s = graph.crystalSession
            val g = CrystalGeometry(996f, 1200f, 3f)
            val art = CrystalArt(AppTheme.CATPPUCCIN_MOCHA.palette, g.cell)
            val strokes = FieldStrokes(3f)
            /** Shapes the reticle draws, counting every way in. */
            fun shapes(touch: CrystalTouch): Int {
                val bitmap = ImageBitmap(996, 1200)
                var outlines = 0
                CanvasDrawScope().draw(Density(3f), LayoutDirection.Ltr, Canvas(bitmap), Size(996f, 1200f)) {
                    val real = this
                    val spy = object : DrawScope by real {
                        override fun drawRoundRect(color: Color, topLeft: Offset, size: Size, cornerRadius: CornerRadius, style: DrawStyle,
                            alpha: Float, colorFilter: ColorFilter?, blendMode: BlendMode) {
                            outlines++
                            real.drawRoundRect(color, topLeft, size, cornerRadius, style, alpha, colorFilter, blendMode)
                        }
                    }
                    spy.reticle(s.engine!!.board, s, touch, art, g, 3f, strokes)
                }
                val pixels = IntArray(996 * 1200)
                bitmap.readPixels(pixels)
                return if (pixels.all { it == 0 }) 0 else outlines
            }
            val chosen = CrystalTouch().apply { selected = 12 }
            val held = CrystalTouch().apply { press(12) }
            val aimed = CrystalTouch().apply { aimed = 12 }
            assertTrue(shapes(chosen) > 0)
            s.aimAt(CrystalAim.TRANSMUTE)
            val aiming = shapes(aimed)
            assertTrue("$aiming", aiming > 1)
            s.aimAt(CrystalAim.NONE)
            val (a, b) = swaps(s).first()
            assertTrue(s.swap(a, b, s.timing(0)))
            assertTrue(s.fx.boardMs >= 0f)
            assertEquals("chosen", 0, shapes(chosen))
            assertEquals("held", 0, shapes(held))
            s.aimAt(CrystalAim.TRANSMUTE)
            assertEquals("only the armed frame around the board", 1, shapes(aimed))
            s.aimAt(CrystalAim.NONE)
            idle(4000)
            assertTrue("back at rest", shapes(chosen) > 0)
        }
    }

    @Test fun dismissedResultsComeBackAtOnceEvenAfterALongLastChain() {
        val graph = crystal("reopen", CrystalMode.CLASSIC)
        graph.settings.update { it.copy(crystalFx = CrystalFxDensity.HYPER) }
        val game = begun(graph, CrystalMode.CLASSIC, 29)
        // One swap from the end, on a board where that swap sets off more than two seconds of chain.
        val random = kotlin.random.Random(1)
        rewriteCrystals(graph, game) { s ->
            generateSequence {
                s.copy(board = plant(s.board, List(9) { random.nextInt(64) to CrystalSpecial.entries[1 + random.nextInt(4)] }.toMap() +
                    mapOf(27 to CrystalSpecial.PRISM, 28 to CrystalSpecial.NOVA)))
            }.take(2000).first {
                val trial = CrystalEngine.restore(it)
                val fx = CrystalFxController(RecordingFeedback())
                fx.capture(trial.board)
                trial.swap(27, 28)
                fx.play(CrystalFxDensity.HYPER, trial.events, true)
                fx.settleMs in 2100f..2600f
            }
        }
        open(graph) {
            val s = graph.crystalSession
            assertTrue(s.swap(27, 28, s.timing(0)))
            val report = s.report!!
            assertTrue("${report.revealMs}", report.revealMs >= 2000)
            idle(100)
            val button = bounds("PLAY AGAIN").center
            fun face() = render().getPixel(button.x.toInt() - 200, button.y.toInt())
            idle(report.revealMs.toLong())
            val waiting = face()
            idle(2500)
            val open = render()
            val lit = face()
            assertNotEquals("the first time, the chain is seen out", lit, waiting)
            repeat(2) {
                click("DISMISS")
                idle(100)
                assertFalse(shows("INSPECT RUN"))
                assertNotEquals(lit, face())
                click("RESULTS")
                // 32 ms went by in the click, and 16 will in the render.
                idle(300 - 32 - 16)
                assertTrue("the card is still on its way", open.sameAs(render()))
            }
            // The same after a look at another tab, where the screen forgets everything but the session.
            click("DISMISS")
            click("SETTINGS")
            idle(100)
            click("PLAY")
            idle(100)
            click("RESULTS")
            idle(300 - 32 - 16)
            assertTrue("after another tab", open.sameAs(render()))
        }
    }
}
