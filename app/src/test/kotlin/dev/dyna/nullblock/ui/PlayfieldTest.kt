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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.data.BlockStyle
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.data.ThumbLift
import dev.dyna.nullblock.data.TrayLayout
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.FxEvent
import dev.dyna.nullblock.ui.game.*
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
            if (tab == "SETTINGS") click("FEEL")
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
        click("DATA")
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

    /**
     * Every mode, tray, thumb lift and HUD on a 360 by 800 dp phone, with real touches: letting go over
     * the tray puts the piece back, and the bottom and top rows are both a plain drag away.
     */
    private fun everySetupCancelsOverTheTray(statusDp: Int, navDp: Int) {
        val graph = testGraph("matrix$statusDp", feedback)
        graph.session.setResumed(true)
        graph.session.start()
        onPhone({ NullBlockRoot(graph) }, statusDp, navDp) {
            pumpUntil("the board") { graph.session.engine != null && !graph.session.busy }
            var setups = 0
            for (mode in GameMode.entries) for (layout in TrayLayout.entries) for (hud in LiveHudMode.entries) for (lift in ThumbLift.entries) {
                graph.settings.update { it.copy(trayLayout = layout, thumbLift = lift, liveHud = hud) }
                graph.session.replay(if (mode == GameMode.PURE_DAILY) RunInfo.daily(java.time.LocalDate.now()) else RunInfo(mode, 21))
                pumpUntil("$mode") { !graph.session.busy }
                idle(32)
                val game = graph.session.engine!!
                assertEquals(mode, game.info.mode)
                val f = field(layout, lift)
                val where = "$mode $layout $hud $lift, $statusDp + $navDp dp bars"
                val def = game.piece(0)!!.def
                val bottom = (8 - def.height) * 8 + 2
                for ((name, y) in listOf("centre" to f.slotY, "centre + 40" to f.slotY + 40, "bottom" to f.trayBottom)) {
                    // Straight after arming, then after a visit to the bottom row and back.
                    drag(f.slotX(0), f.slotY, f.slotX(0) + 30, y, 2)
                    touch(MotionEvent.ACTION_UP, f.slotX(0) + 30, y)
                    assertEquals("$where: let go at the $name", 0, game.moves)
                    drag(f.slotX(0), f.slotY, f.fingerX(def, bottom), f.fingerY(def, bottom), 3)
                    for (x in listOf(f.fingerX(def, bottom), f.slotX(0))) touch(MotionEvent.ACTION_MOVE, x, y)
                    touch(MotionEvent.ACTION_UP, f.slotX(0), y)
                    assertEquals("$where: back from the board to the $name", 0, game.moves)
                }
                val fingerY = f.fingerY(def, bottom)
                assertTrue("$where: the bottom row needs a finger at $fingerY, the slot is at ${f.slotY}", fingerY < f.slotY - 45)
                // A fifth of a cell off on purpose: nobody is exact.
                drag(f.slotX(0), f.slotY, f.fingerX(def, bottom) + f.g.cell * .2f, fingerY - f.g.cell * .1f, 4)
                touch(MotionEvent.ACTION_UP, f.fingerX(def, bottom) + f.g.cell * .2f, fingerY - f.g.cell * .1f)
                assertEquals("$where: the bottom row", 1, game.moves)
                assertEquals(where, def.maskAt(bottom), game.board.mask.bits)
                val other = game.piece(1)!!.def
                val top = 8 - other.width
                assertTrue(where, game.board.canPlace(other, 0, top))
                drag(f.slotX(1), f.slotY, f.fingerX(other, top), f.fingerY(other, top), 4)
                touch(MotionEvent.ACTION_UP, f.fingerX(other, top), f.fingerY(other, top))
                assertEquals("$where: the top row", 2, game.moves)
                assertEquals(where, def.maskAt(bottom) or other.maskAt(top), game.board.mask.bits)
                setups++
            }
            println("AUDIT $setups setups with $statusDp + $navDp dp bars cancel over the tray and reach both end rows")
            assertEquals(90, setups)
        }
    }

    @Test fun everySetupCancelsOverTheTrayWithoutSystemBars() = everySetupCancelsOverTheTray(0, 0)
    @Test fun everySetupCancelsOverTheTrayBetweenTallSystemBars() = everySetupCancelsOverTheTray(40, 24)

    @Test fun aPiecePickedUpHighInItsSlotStillGoesBackAndStillReachesTheBottomRow() = play("high") { graph, f ->
        val game = graph.session.engine!!
        val def = game.piece(0)!!.def
        val grab = f.slotY - f.g.trayHeight / 2 + 6
        // A wobble instead of a tap.
        drag(f.slotX(0), grab, f.slotX(0) + 40, grab - 8, 3)
        touch(MotionEvent.ACTION_UP, f.slotX(0) + 40, grab - 8)
        assertEquals("wobble", 0, game.moves)
        val anchor = (8 - def.height) * 8 + 2
        drag(f.slotX(0), grab, f.fingerX(def, anchor), f.fingerY(def, anchor, grab))
        touch(MotionEvent.ACTION_MOVE, f.slotX(0), grab)
        touch(MotionEvent.ACTION_UP, f.slotX(0), grab)
        assertEquals("back where it was picked up", 0, game.moves)
        drag(f.slotX(0), grab, f.fingerX(def, anchor), f.fingerY(def, anchor, grab))
        touch(MotionEvent.ACTION_UP, f.fingerX(def, anchor), f.fingerY(def, anchor, grab))
        assertEquals(def.maskAt(anchor), game.board.mask.bits)
    }

    /** Top-left corner of the piece as drawn, read off its contact shadow. */
    private fun drawnAt(drag: DragController, piece: TrayPiece, lift: Float, art: BlockArt, g: PlayfieldGeometry): Offset {
        val shades = mutableListOf<Offset>()
        CanvasDrawScope().draw(Density(3f), LayoutDirection.Ltr, Canvas(ImageBitmap(8, 8)), Size(1080f, 1900f)) {
            val real = this
            val spy = object : DrawScope by real {
                override fun drawRoundRect(color: Color, topLeft: Offset, size: Size, cornerRadius: CornerRadius, style: DrawStyle,
                    alpha: Float, colorFilter: ColorFilter?, blendMode: BlendMode) {
                    if (color == art.palette.umbra && alpha == .34f) shades += topLeft
                }
            }
            spy.floating(drag, piece, lift, art, g, 3f)
        }
        assertEquals(piece.def.cellCount, shades.size)
        val first = piece.def.offset(0)
        return shades[0] - Offset(21 * .35f + first % 8 * g.cell, 21f + first / 8 * g.cell)
    }

    /** One slow pull from the bottom of the tray to above the board, for every height a phone can leave. */
    @Test fun theDrawnPieceIsAlwaysWhereItWouldLand() {
        val piece = TrayPiece(PieceCatalog["SQUARE_2x2"])
        val valid = BoardState().findAllValidPlacements(piece.def)
        var narrowest = Float.MAX_VALUE
        for (layout in TrayLayout.entries) for ((w, h) in listOf(996f to 1290f, 996f to 1400f, 996f to 1560f, 996f to 1900f,
            720f to 900f, 1700f to 1720f, 2000f to 1200f)) for (lifted in ThumbLift.entries) {
            val g = PlayfieldGeometry(w, h, 3f, layout)
            val art = BlockArt(AppTheme.CATPPUCCIN_MOCHA.palette, BlockStyle.MINIMAL_FLAT, g.cell)
            val lift = lifted.dp * 3
            for (grabY in listOf(g.trayTop - 10, g.trayTop + 20, g.slotCenterY, g.trayTop + g.trayHeight)) {
                val where = "$layout $w x $h $lifted from $grabY"
                val drag = DragController()
                drag.begin(1, piece, valid, g.slotCenterX(1) - 60, grabY)
                drag.lift = 1f
                val x = g.boardLeft + 4 * g.cell
                val rows = mutableSetOf<Int>()
                var bottomRow = 0
                var last = Float.MAX_VALUE
                var y = g.trayTop + g.trayHeight
                while (last > g.boardTop + 2 * g.cell - 6) {
                    // Sideways far enough to arm from the start.
                    drag.move(x, y, g, lift, 18f)
                    val bottom = g.bottomOf(y, lift, grabY)
                    assertTrue("$where: the piece slipped back at $y", bottom < last)
                    assertTrue("$where: the piece jumped at $y", last == Float.MAX_VALUE || last - bottom <= 3 * 3.5f)
                    last = bottom
                    if (y >= maxOf(minOf(grabY, g.slotCenterY), g.trayTop)) assertEquals("$where: caught at $y", -1, drag.anchor)
                    if (drag.anchor >= 0) {
                        rows += drag.anchor / 8
                        if (drag.anchor / 8 == 6) bottomRow++
                        val at = drawnAt(drag, piece, lift, art, g)
                        assertEquals(where, g.boardLeft + drag.anchor % 8 * g.cell, at.x, .6f)
                        assertEquals(where, g.rowOf(piece.def, y, lift, grabY), (at.y - g.boardTop) / g.cell, .01f)
                        assertTrue("$where: ghost and piece are apart at $y",
                            kotlin.math.abs((at.y - g.boardTop) / g.cell - drag.anchor / 8) <= SnapResolver.REACH + SnapResolver.HYSTERESIS)
                    }
                    // One dp at a time.
                    y -= 3
                }
                assertEquals("$where: every row in one pull", (0..6).toSet(), rows)
                if (w == 996f && grabY >= g.slotCenterY) narrowest = minOf(narrowest, bottomRow.toFloat())
            }
        }
        println("AUDIT the bottom row is at least $narrowest dp of finger travel tall")
        assertTrue("$narrowest dp", narrowest >= 18f)
    }

    @Test fun cancelStopsTheRunningLoopAndEverythingItStillOwed() = runBlocking {
        val clock = BroadcastFrameClock()
        val fx = FxPlaybackController(feedback)
        fx.capture(BoardState())
        fx.play(FxIntensity.FULL, 255uL, Lines(1), listOf(FxEvent.NovaBlast(27, 0, 255uL)), true, 4, 100, 7, true)
        val loop = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        clock.sendFrame(10_000_000)
        yield()
        assertNotNull(fx.callout)
        val sounds = feedback.sounds.size
        fx.cancel()
        fun assertGone() {
            assertEquals(-1f, fx.clockMs, 0f)
            assertEquals(0f, fx.durationMs, 0f)
            assertNull(fx.callout)
            assertEquals(0, fx.particles.count + fx.marks + fx.dealt)
            assertEquals(0uL, fx.removed)
            assertEquals("a cue outlived its playback", sounds, feedback.sounds.size)
        }
        assertGone()
        clock.sendFrame(600_000_000)
        yield()
        assertTrue(loop.isCompleted)
        assertGone()
        val idle = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        assertTrue("nothing left to run", idle.isCompleted)
        assertFalse(clock.hasAwaiters)
    }

    /** Plays carelessly, without waiting for effects, until [wanted] has just happened. */
    private fun playUntil(graph: AppGraph, mode: GameMode, wanted: (GameSession) -> Boolean) {
        graph.session.replay(RunInfo(mode, 8))
        pumpUntil("$mode") { !graph.session.busy }
        val bot = Bot(1, .0)
        while (!wanted(graph.session)) {
            val (slot, at) = bot.choose(graph.session.engine!!)!!
            assertNotNull(graph.session.grab(slot))
            assertTrue(graph.session.drop(slot, at / 8, at % 8, 0))
        }
    }

    @Test fun leavingARunMidEffectSilencesItAtOnce() = play("silence") { graph, _ ->
        val s = graph.session
        val exits = listOf<Pair<String, Phone.() -> Unit>>(
            "mode" to { click("FLUX") },
            "new run" to { s.playAgain() },
            "replay" to { s.replay(s.engine!!.info) },
            "reset" to { graph.resetAll { } },
            "other game" to { click("CRYSTAL") },
            "other tab" to { click("TELEMETRY") })
        val endings = listOf<Triple<GameMode, Sfx, (GameSession) -> Boolean>>(
            Triple(GameMode.ZEN, Sfx.ZEN_RELIEF) { it.engine!!.lastMove.reliefCells != 0uL && it.hud.moves > 0 },
            Triple(GameMode.PURE, Sfx.GAME_OVER) { it.report?.reason == DeathReason.NO_SPACE })
        for ((mode, cue, ending) in endings) for ((name, leave) in exits) {
            val where = "$mode, $name"
            playUntil(graph, mode, ending)
            idle(24)
            assertTrue("$where: playing", s.fx.clockMs >= 0f)
            feedback.sounds.clear()
            leave()
            assertEquals(where, -1f, s.fx.clockMs, 0f)
            assertEquals(where, 0f, s.fx.durationMs, 0f)
            assertNull(where, s.fx.callout)
            assertEquals(where, 0, s.fx.particles.count)
            pumpUntil(where) { !s.busy && !graph.crystalSession.busy && !graph.wordSession.busy }
            idle(1500)
            assertFalse("$where: heard ${feedback.sounds}", cue in feedback.sounds)
            assertEquals(where, -1f, s.fx.clockMs, 0f)
            click("PLAY")
            click("BLOCK")
            idle(50)
            assertTrue(where, s.active)
        }
    }
}
