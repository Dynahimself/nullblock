package dev.dyna.nullblock.ui

import android.view.MotionEvent
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.engine.RunInfo
import dev.dyna.nullblock.ui.crystal.*
import dev.dyna.nullblock.ui.game.ModeMemory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Real touches on the crystal board, and proof that nothing runs once it is still. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class CrystalPlayfieldTest : GraphTest() {
    private val feedback = RecordingFeedback()

    private fun play(name: String, mode: CrystalMode = CrystalMode.CLASSIC, seed: Long = 21,
        block: Phone.(AppGraph, CrystalField) -> Unit) {
        CrystalModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        val graph = testGraph(name, feedback)
        graph.games.game = ActiveGame.CRYSTAL
        graph.setResumed(true)
        graph.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the sessions") { graph.crystalSession.engine != null && !graph.crystalSession.busy && !graph.session.busy }
            graph.crystalSession.startRun(crystalInfo(mode, seed))
            pumpUntil("the seeded board") { !graph.crystalSession.busy }
            idle(600)
            feedback.sounds.clear()
            block(graph, crystals())
        }
    }

    private fun Phone.tap(x: Float, y: Float) {
        touch(MotionEvent.ACTION_DOWN, x, y)
        touch(MotionEvent.ACTION_UP, x, y)
    }

    private fun swaps(graph: AppGraph) = Reference(graph.crystalSession.engine!!.board).swaps()
    private fun moves(graph: AppGraph) = graph.crystalSession.engine!!.moves

    private fun Phone.settle(graph: AppGraph) {
        idle(3400)
        assertEquals(-1f, graph.crystalSession.fx.clockMs)
    }

    @Test fun aSwipeFiresBeforeTheFingerLifts() = play("swipe") { graph, f ->
        val (a, b) = swaps(graph).first()
        val dx = f.x(b) - f.x(a)
        val dy = f.y(b) - f.y(a)
        touch(MotionEvent.ACTION_DOWN, f.x(a), f.y(a))
        touch(MotionEvent.ACTION_MOVE, f.x(a) + dx * .2f, f.y(a) + dy * .2f)
        assertEquals("a fifth of a cell is still a tap", 0, moves(graph))
        touch(MotionEvent.ACTION_MOVE, f.x(a) + dx * .3f, f.y(a) + dy * .3f)
        assertEquals("28% is a swap", 1, moves(graph))
        assertEquals(a to b, graph.crystalSession.engine!!.lastMove.let { it.from to it.to })
        // The rest of the same gesture belongs to nobody.
        touch(MotionEvent.ACTION_MOVE, f.x(a) + dx * 2, f.y(a) + dy * 2)
        touch(MotionEvent.ACTION_UP, f.x(a) + dx * 2, f.y(a) + dy * 2)
        assertEquals(1, moves(graph))
        settle(graph)
    }

    @Test fun tapsSelectMoveTheSelectionAndSwap() = play("taps") { graph, f ->
        val (a, b) = swaps(graph).first()
        val far = (0..63).first { !Grid.adjacent(it, a) && it != a && !Grid.adjacent(it, b) }
        tap(f.x(a), f.y(a))
        tap(f.x(a), f.y(a))
        tap(f.x(b), f.y(b))
        assertEquals("tapping twice puts it down, so this is a new choice", 0, moves(graph))
        tap(f.x(far), f.y(far))
        tap(f.x(a), f.y(a))
        assertEquals(0, moves(graph))
        idle(300)
        tap(f.x(b), f.y(b))
        assertEquals(1, moves(graph))
        settle(graph)
        val id = graph.crystalSession.engine!!.info.runId
        graph.crystalSession.forfeit()
        val move = runBlocking {
            graph.crystalTelemetry.flush()
            graph.crystalTelemetry.postMortem(id)!!.moves.single()
        }
        assertEquals("two changes of mind", 2, move.timing.hesitationSwitches)
        assertTrue("${move.timing}", move.timing.thinkMs >= 600 && move.timing.dragMs >= 300)
    }

    @Test fun invalidSwapsBounceAndCancelsDoNothing() = play("bounce") { graph, f ->
        val legal = swaps(graph)
        val a = (0..62).first { it % 8 < 7 && it to it + 1 !in legal }
        touch(MotionEvent.ACTION_DOWN, f.x(a), f.y(a))
        touch(MotionEvent.ACTION_MOVE, f.x(a) + f.g.cell * .5f, f.y(a))
        assertEquals(1, feedback.sounds.count { it == Sfx.CRYSTAL_INVALID })
        assertTrue("the bounce is running", graph.crystalSession.fx.clockMs >= 0f)
        touch(MotionEvent.ACTION_UP, f.x(a) + f.g.cell * .5f, f.y(a))
        idle(200)
        assertEquals("180 ms, then still", -1f, graph.crystalSession.fx.clockMs)
        assertEquals(0, moves(graph))
        // The system takes the gesture away: no selection, no swap.
        val (c, d) = legal.first()
        touch(MotionEvent.ACTION_DOWN, f.x(c), f.y(c))
        touch(MotionEvent.ACTION_CANCEL, f.x(c), f.y(c))
        tap(f.x(d), f.y(d))
        assertEquals(0, moves(graph))
    }

    @Test fun swipingRecomposesNothing() = play("still") { graph, f ->
        touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
        idle(100)
        val before = recompositions
        for (n in 1..12) touch(MotionEvent.ACTION_MOVE, f.x(27) + f.g.cell * .02f * n, f.y(27))
        assertEquals(0, moves(graph))
        assertEquals("a leaning gem is drawing, not composition", before, recompositions)
        touch(MotionEvent.ACTION_CANCEL, f.x(27), f.y(27))
    }

    @Test fun aimedAbilitiesFireWhereTheFingerLifts() = play("aim", CrystalMode.ARCANE) { graph, f ->
        val session = graph.crystalSession
        rewriteCrystals(graph, session.engine!!) { it.copy(charge = 100) }
        val saved = runBlocking { graph.crystalTelemetry.resume(CrystalMode.ARCANE)!! }
        session.switchMode(CrystalMode.ZEN)
        pumpUntil("zen") { !session.busy }
        rewriteCrystals(graph, saved) { it }
        session.switchMode(CrystalMode.ARCANE)
        pumpUntil("arcane") { !session.busy && session.mode == CrystalMode.ARCANE }
        idle(100)
        click("TRANSMUTE")
        click("BEAM H")
        assertEquals(CrystalAim.TRANSMUTE, session.aim)
        // Pressed in one place, slid to another, let go there.
        touch(MotionEvent.ACTION_DOWN, f.x(9), f.y(9))
        touch(MotionEvent.ACTION_MOVE, f.x(36), f.y(36))
        assertEquals("nothing until the finger lifts", 100, session.hud.charge)
        touch(MotionEvent.ACTION_UP, f.x(36), f.y(36))
        assertEquals(CrystalSpecial.BEAM_H, session.engine!!.board.special(36))
        assertEquals(CrystalAim.NONE, session.aim)
        settle(graph)
        click("SHATTER")
        assertTrue(shows("Tap any crystal to shatter it"))
        // Sliding off the board is a way out that keeps the ability armed.
        touch(MotionEvent.ACTION_DOWN, f.x(36), f.y(36))
        touch(MotionEvent.ACTION_MOVE, f.x(36), f.y(0) - f.g.cell * 2)
        touch(MotionEvent.ACTION_UP, f.x(36), f.y(0) - f.g.cell * 2)
        assertEquals(45, session.hud.charge)
        tap(f.x(36), f.y(36))
        assertEquals(5, session.hud.charge)
        assertTrue(Sfx.CRYSTAL_BEAM in feedback.sounds || graph.crystalSession.fx.clockMs >= 0f)
        settle(graph)
    }

    @Test fun rapidSwapsAreNeverLostToAFadingTail() = play("rapid", CrystalMode.ZEN) { graph, f ->
        graph.settings.update { it.copy(crystalFx = CrystalFxDensity.HYPER) }
        val fx = graph.crystalSession.fx
        repeat(8) { n ->
            val (a, b) = swaps(graph).first()
            touch(MotionEvent.ACTION_DOWN, f.x(a), f.y(a))
            touch(MotionEvent.ACTION_MOVE, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
            touch(MotionEvent.ACTION_UP, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
            assertEquals("swap ${n + 1}", n + 1, moves(graph))
            while (!fx.settled) idle(8)
        }
        assertTrue("the last light is still fading", fx.clockMs >= 0f)
        settle(graph)
    }

    /** Frames requested over [ms] of doing nothing at all. */
    private fun Phone.idleFrames(ms: Long = 4000): Int {
        val before = frames.requested
        idle(ms)
        return frames.requested - before
    }

    @Test fun aStillBoardAsksForNoFramesInEitherGame() {
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.PURE
        play("idle") { graph, f ->
            for (mode in listOf(CrystalMode.CLASSIC, CrystalMode.ZEN, CrystalMode.ARCANE)) {
                click(mode.name)
                pumpUntil("$mode") { !graph.crystalSession.busy && graph.crystalSession.mode == mode }
                idle(600)
                val (a, b) = swaps(graph).first()
                tap(f.x(a), f.y(a))
                val c = crystals()
                tap(c.x(b), c.y(b))
                settle(graph)
                assertEquals("$mode", 0, idleFrames())
                assertFalse(graph.crystalSession.ticking)
            }
            click("BLOCK")
            for (mode in listOf(GameMode.PURE, GameMode.FLUX, GameMode.ZEN)) {
                click(mode.name)
                pumpUntil("$mode") { !graph.session.busy && graph.session.engine?.info?.mode == mode }
                idle(600)
                val (slot, at) = Bot(1, 1.0).choose(graph.session.engine!!)!!
                assertNotNull(graph.session.grab(slot))
                assertTrue(graph.session.drop(slot, at / 8, at % 8, 0))
                idle(1500)
                assertEquals(-1f, graph.session.fx.clockMs)
                assertEquals("$mode", 0, idleFrames())
                assertFalse(graph.session.ticking)
            }
        }
    }

    /** Both BLITZ clocks: ten small updates a second on the board, and nothing anywhere else. */
    @Test fun blitzTicksOnlyWhileItsBoardIsOnScreen() {
        ModeMemory(RuntimeEnvironment.getApplication()).mode = GameMode.BLITZ
        play("blitzidle", CrystalMode.BLITZ) { graph, _ ->
            val gems = graph.crystalSession
            val block = graph.session
            assertTrue("ticking", idleFrames(2000) in 15..45)
            click("Seed and fairness")
            idle(900)
            assertEquals("under a sheet", 0, idleFrames())
            click("Close")
            idle(300)
            assertTrue(gems.ticking)
            click("TELEMETRY")
            await("No finished runs here")
            assertEquals("on another tab", 0, idleFrames())
            click("PLAY")
            idle(300)
            graph.setResumed(false)
            idle(300)
            assertEquals("in the background", 0, idleFrames())
            graph.setResumed(true)
            click("BLOCK")
            idle(600)
            val gemsLeft = gems.engine!!.blitzRemainingMs
            assertTrue(block.ticking && !gems.ticking)
            val blockLeft = block.engine!!.blitzRemainingMs
            idle(2000)
            assertEquals(gemsLeft, gems.engine!!.blitzRemainingMs)
            assertTrue(block.engine!!.blitzRemainingMs in blockLeft - 2200..blockLeft - 1800)
            // Out of time, with nobody touching anything.
            block.replay(RunInfo(GameMode.BLITZ, 5))
            pumpUntil("a full bank") { !block.busy }
            idle(91_000)
            assertNotNull(block.report)
            assertTrue(shows("Time's up"))
            assertFalse(shows("Killer piece"))
            assertEquals("after the end", 0, idleFrames())
        }
    }

    /** Spends the budget without waiting, so the last swap still has its whole chain to play. */
    private fun Phone.lastSwap(graph: AppGraph) {
        val s = graph.crystalSession
        s.startRun(crystalInfo(CrystalMode.CLASSIC, 21))
        pumpUntil("classic") { !s.busy }
        val bot = CrystalBot(3, .8)
        while (s.report == null) {
            val (a, b) = bot.choose(s.engine!!.board)
            assertTrue(s.swap(a, b, s.timing(0)))
        }
        idle(24)
        while (s.fx.settleMs - s.fx.clockMs > 150f) idle(8)
        assertFalse(s.fx.settled)
    }

    @Test fun leavingARunMidCascadeSilencesItAndForgetsTheWaitingSwap() = play("leave") { graph, _ ->
        val s = graph.crystalSession
        val exits = listOf<Pair<String, Phone.() -> Unit>>(
            "mode" to { click("ZEN") },
            "new run" to { s.playAgain() },
            "replay" to { s.replay(s.engine!!.info) },
            "reset" to { graph.resetAll { } },
            "other game" to { click("BLOCK") },
            "other tab" to { click("TELEMETRY") },
            "background" to { graph.setResumed(false) })
        for ((name, leave) in exits) {
            lastSwap(graph)
            var stale = false
            s.fx.whenSettled { stale = true }
            feedback.sounds.clear()
            leave()
            if (name == "reset") pumpUntil(name) { s.fx.clockMs < 0f }
            assertEquals(name, -1f, s.fx.clockMs)
            assertEquals(name, -1f, s.fx.boardMs)
            assertTrue(name, s.fx.settled)
            assertNull(name, s.fx.callout)
            assertEquals(name, 0, s.fx.shards.count + s.fx.lights.count)
            pumpUntil(name) { !s.busy && !graph.session.busy && !graph.wordSession.busy }
            idle(4000)
            assertFalse("$name: a stale swap ran", stale)
            assertEquals("$name is silent", emptyList<Sfx>(), feedback.sounds)
            graph.setResumed(true)
            click("PLAY")
            click("CRYSTAL")
            idle(50)
            assertTrue(name, s.active)
        }
    }
}
