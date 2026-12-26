package dev.dyna.nullblock.ui

import android.view.MotionEvent
import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.ThumbLift
import dev.dyna.nullblock.data.TrayLayout
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.FxEvent
import dev.dyna.nullblock.ui.game.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

/** Real touches through the real view tree: what a finger does, and what it must not do. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class PlayfieldTest : GraphTest() {
    private val feedback = RecordingFeedback()

    private fun play(name: String, block: Phone.(AppGraph, Field) -> Unit) {
        val graph = testGraph(name, feedback)
        graph.session.setResumed(true)
        graph.session.start()
        onPhone({ NullBlockRoot(graph) }) {
            pumpUntil("the board") { graph.session.engine != null && !graph.session.busy }
            graph.session.replay(RunInfo(GameMode.PURE, 21))
            pumpUntil("the seeded board") { graph.session.engine?.info?.seed == 21L && !graph.session.busy }
            idle(600)
            block(graph, field())
        }
    }

    private fun lastMove(graph: AppGraph) = runBlocking {
        graph.session.forfeit()
        graph.telemetry.flush()
        graph.telemetry.postMortem(graph.session.engine!!.info.runId)!!.moves.last()
    }

    @Test fun draggingPlacesAndRecordsHesitation() = play("place") { graph, f ->
        val game = graph.session.engine!!
        val def = game.piece(1)!!.def
        drag(f.slotX(1), f.slotY, f.fingerX(def, 9), f.fingerY(def, 9))
        val before = feedback.sounds.count { it == Sfx.GRID_TICK }
        // Two deliberate changes of mind, each one cell to the right.
        for (cell in 10..11) {
            touch(MotionEvent.ACTION_MOVE, f.fingerX(def, cell), f.fingerY(def, cell))
            idle(120)
        }
        assertEquals(2, feedback.sounds.count { it == Sfx.GRID_TICK } - before)
        touch(MotionEvent.ACTION_UP, f.fingerX(def, 11), f.fingerY(def, 11))
        assertEquals(1, game.moves)
        assertEquals(def.maskAt(11), game.board.mask.bits)
        val move = lastMove(graph)
        assertTrue("${move.timing}", move.timing.hesitationSwitches >= 2)
        assertTrue("${move.timing}", move.timing.dragMs >= 240 && move.timing.thinkMs >= 600)
    }

    @Test fun tapsCancelsAndMissesNeverPlace() = play("cancel") { graph, f ->
        val game = graph.session.engine!!
        val def = game.piece(0)!!.def
        fun target(action: Int) = touch(action, f.fingerX(def, 27), f.fingerY(def, 27))

        touch(MotionEvent.ACTION_DOWN, f.slotX(0), f.slotY)
        touch(MotionEvent.ACTION_UP, f.slotX(0), f.slotY)
        idle(400)
        assertEquals("tap", 0, game.moves)

        drag(f.slotX(0), f.slotY, f.fingerX(def, 27), f.fingerY(def, 27))
        target(MotionEvent.ACTION_CANCEL)
        idle(400)
        assertEquals("system cancel", 0, game.moves)

        drag(f.slotX(0), f.slotY, f.slotX(0) + 90, f.slotY + 40)
        touch(MotionEvent.ACTION_UP, f.slotX(0) + 90, f.slotY + 40)
        idle(400)
        assertEquals("released over the tray", 0, game.moves)

        drag(f.slotX(0), f.slotY, f.fingerX(def, 27), f.fingerY(def, 27))
        graph.session.setResumed(false)
        idle(50)
        graph.session.setResumed(true)
        idle(50)
        target(MotionEvent.ACTION_UP)
        assertEquals("interrupted by a pause", 0, game.moves)

        drag(f.slotX(0), f.slotY, f.fingerX(def, 27), f.fingerY(def, 27))
        target(MotionEvent.ACTION_UP)
        assertEquals("and the next honest drop still works", 1, game.moves)
    }

    @Test fun nothingRequestsFramesAtRestAndAHeldPieceDoesNotRecompose() = play("idle") { graph, f ->
        fun assertStill(what: String) {
            idle(900)
            val frames = frames.requested
            idle(4000)
            assertEquals("$what still asks for frames", frames, this.frames.requested)
        }
        assertStill("the board")
        val def = graph.session.engine!!.piece(2)!!.def
        drag(f.slotX(2), f.slotY, f.fingerX(def, 18), f.fingerY(def, 18))
        assertStill("a motionless held piece")
        val before = recompositions
        repeat(60) {
            // Circles inside one snapped cell: pure pointer motion.
            touch(MotionEvent.ACTION_MOVE, f.fingerX(def, 18) + it % 7 * 4, f.fingerY(def, 18) - it % 5 * 5)
        }
        assertEquals("pointer motion recomposed the tree", before, recompositions)
        repeat(72) {
            val anchor = if (it % 2 == 0) 19 else 18
            touch(MotionEvent.ACTION_MOVE, f.fingerX(def, anchor), f.fingerY(def, anchor))
        }
        assertEquals("moving between empty targets recomposed the tree", before, recompositions)
        println("AUDIT 132 ACTION_MOVE events: ${recompositions - before} recompositions")
        touch(MotionEvent.ACTION_UP, f.fingerX(def, 18), f.fingerY(def, 18))
        assertEquals(0f, graph.session.fx.clockMs, 40f)
        idle(620)
        assertEquals("effects ran past their budget", -1f, graph.session.fx.clockMs)
        assertStill("the board after a drop")
        // Database answers arrive in real time, so wait for what they put on screen.
        for ((tab, landmark) in listOf("TELEMETRY" to "No finished runs here", "SETTINGS" to "Thumb lift", "PLAY" to "Board, ")) {
            click(tab)
            await(landmark)
            assertStill(tab)
        }
    }

    @Test fun openSheetsAndBothResetDialogsGoIdle() = play("sheets-idle") { _, _ ->
        fun still(label: String) {
            idle(900)
            val before = frames.requested
            idle(4000)
            assertEquals(label, before, frames.requested)
        }
        for (title in listOf("New run", "Seed and fairness")) {
            click(title)
            still(title)
            click("Close")
        }
        click("SETTINGS")
        await("RESET ALL STATS")
        click("RESET ALL STATS")
        await("Reset all stats?")
        still("reset")
        click("CONTINUE")
        await("Delete everything now?")
        still("confirmation")
        click("CANCEL")
    }

    @Test fun supersededFrameCannotAdvanceNewEffectsOrFireTheirCues() = runBlocking {
        val clock = BroadcastFrameClock()
        val fx = FxPlaybackController(feedback)
        fun trigger() {
            fx.capture(BoardState())
            fx.play(FxIntensity.FULL, 255uL, Lines(1), emptyList(), false, 1, 100, 0, false)
        }
        trigger()
        val old = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        clock.sendFrame(10_000_000)
        yield()
        trigger()
        val sounds = feedback.sounds.size
        // The next vsync arrives before LaunchedEffect has cancelled the old job.
        clock.sendFrame(150_000_000)
        yield()
        assertEquals(0f, fx.clockMs, 0f)
        assertEquals(sounds, feedback.sounds.size)
        assertTrue(old.isCompleted)
        val current = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        for (ms in listOf(160L, 190L, 720L)) {
            clock.sendFrame(ms * 1_000_000)
            yield()
        }
        assertEquals(sounds + 1, feedback.sounds.size)
        assertEquals(-1f, fx.clockMs, 0f)
        assertTrue(current.isCompleted)
    }

    @Test fun effectsStayInsideTheirPoolAndTimeBudget() {
        val fx = FxPlaybackController(feedback)
        val board = BoardState()
        for (i in 0..63) board.setCell(i, (i % 8).toByte(), SpecialTileType.NONE, 0)
        val everything = ULong.MAX_VALUE
        val chain = (0..12).map { FxEvent.NovaBlast(it * 5 % 64, it, 0x0707uL) } + FxEvent.PerfectClear(13, everything, 300)
        for (level in FxIntensity.entries) {
            fx.capture(board)
            fx.play(level, everything, Lines(0xff), chain, true, 9, 5000, 7, true)
            val limit = when (level) {
                FxIntensity.FULL -> 96
                FxIntensity.REDUCED -> 32
                FxIntensity.MINIMAL -> 0
            }
            assertTrue("$level used ${fx.particles.count}", fx.particles.count <= limit)
            assertEquals(level != FxIntensity.MINIMAL, fx.particles.count > 0)
            assertTrue("$level lasts ${fx.durationMs}", fx.durationMs <= 550f)
            assertTrue("$level outlives playback", fx.vanishAt.all { it < 550f })
        }
    }

    @Test fun snapTargetsHoldUntilARivalIsClearlyCloser() {
        val open = ULong.MAX_VALUE
        assertEquals(2, SnapResolver.resolve(open, 2.45f, 0f, -1))
        assertEquals(3, SnapResolver.resolve(open, 2.55f, 0f, -1))
        // Wobbling around the midpoint keeps whichever cell was held.
        for (x in listOf(2.45f, 2.55f, 2.5f, 2.62f)) assertEquals(2, SnapResolver.resolve(open, x, 0f, 2))
        for (x in listOf(2.55f, 2.45f, 2.38f)) assertEquals(3, SnapResolver.resolve(open, x, 0f, 3))
        assertEquals(3, SnapResolver.resolve(open, 2.7f, 0f, 2))
        assertEquals(2, SnapResolver.resolve(open, 2.3f, 0f, 3))
        // Blocked cells never win, and nothing is offered far from any legal one.
        val only = 1uL shl 27
        assertEquals(27, SnapResolver.resolve(only, 3.4f, 3.4f, -1))
        assertEquals(-1, SnapResolver.resolve(only, 4f, 3f, -1))
        assertEquals(-1, SnapResolver.resolve(only, 5.2f, 3f, 27))
        assertEquals(-1, SnapResolver.resolve(open, -3f, -3f, -1))
    }

    @Test fun geometryFitsEveryPieceOnTallShortAndWideScreens() {
        for (layout in TrayLayout.entries) for ((w, h) in listOf(1080f to 1700f, 1080f to 1150f, 720f to 900f, 2000f to 1200f)) {
            val g = PlayfieldGeometry(w, h, 3f, layout)
            val where = "$layout $w x $h"
            assertTrue(where, g.wellLeft >= 0 && g.wellTop >= 0 && g.wellLeft + g.well <= w)
            assertTrue(where, g.trayTop >= g.wellTop + g.well && g.trayTop + g.trayHeight <= h + .5f)
            for (def in PieceCatalog.dealt) {
                assertTrue("$where ${def.id}", def.width * g.trayCell(def) <= g.slotWidth && def.height * g.trayCell(def) <= g.trayHeight)
            }
            for (slot in 0..2) assertEquals(where, slot, g.slotAt(g.slotCenterX(slot), g.slotCenterY))
            assertEquals(where, 63, g.cellAt(g.boardLeft + g.board - 1, g.boardTop + g.board - 1))
            assertEquals(where, -1, g.cellAt(g.boardLeft - 9, g.boardTop))
        }
        assertEquals(listOf(44f, 72f, 104f), listOf(ThumbLift.LOW, ThumbLift.MEDIUM, ThumbLift.HIGH).map { it.dp })
    }
}
