package dev.dyna.nullblock.ui

import android.view.MotionEvent
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.AppTheme
import dev.dyna.nullblock.data.BoardSurface
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.SwapHint
import dev.dyna.nullblock.data.WordTileStyle
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.engine.RunInfo
import dev.dyna.nullblock.ui.crystal.*
import dev.dyna.nullblock.ui.game.ModeMemory
import dev.dyna.nullblock.ui.theme.contrast
import dev.dyna.nullblock.ui.theme.palette
import dev.dyna.nullblock.ui.words.WordArt
import java.lang.management.ManagementFactory
import kotlin.math.abs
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

/**
 * Counts draw commands and paints nothing, so what is left to measure is what drawing itself allocates.
 * [silent] is a canvas without Robolectric's own bookkeeping.
 */
internal class DrawMeter(canvas: Canvas = silent(), private val scope: CanvasDrawScope = CanvasDrawScope()) : DrawScope by scope {
    private var ops = 0
    private val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean

    init {
        scope.drawContext.canvas = canvas
        bean.isThreadAllocatedMemoryEnabled = true
    }

    /** Letters go straight to the platform's canvas. */
    class Paper : android.graphics.Canvas() {
        override fun save() = 1
        override fun restore() {}
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
        override fun rotate(degrees: Float) {}
        override fun clipPath(path: android.graphics.Path) = true
        override fun clipPath(path: android.graphics.Path, op: android.graphics.Region.Op) = true
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: android.graphics.Paint) {}
    }

    companion object {
        private fun silent() = object : Canvas by Canvas(android.graphics.Canvas()) {
            override fun save() {}
            override fun restore() {}
            override fun translate(dx: Float, dy: Float) {}
            override fun scale(sx: Float, sy: Float) {}
            override fun rotate(degrees: Float) {}
            override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) {}
            override fun clipPath(path: Path, clipOp: ClipOp) {}
        }
    }

    override fun drawRoundRect(color: Color, topLeft: Offset, size: Size, cornerRadius: CornerRadius, style: DrawStyle, alpha: Float,
        colorFilter: ColorFilter?, blendMode: BlendMode) {
        ops++
    }
    override fun drawRoundRect(brush: Brush, topLeft: Offset, size: Size, cornerRadius: CornerRadius, alpha: Float, style: DrawStyle,
        colorFilter: ColorFilter?, blendMode: BlendMode) {
        ops++
    }
    override fun drawRect(color: Color, topLeft: Offset, size: Size, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?,
        blendMode: BlendMode) {
        ops++
    }
    override fun drawPath(path: Path, color: Color, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?, blendMode: BlendMode) {
        ops++
    }
    override fun drawPath(path: Path, brush: Brush, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?, blendMode: BlendMode) {
        ops++
    }
    override fun drawLine(color: Color, start: Offset, end: Offset, strokeWidth: Float, cap: StrokeCap, pathEffect: PathEffect?,
        alpha: Float, colorFilter: ColorFilter?, blendMode: BlendMode) {
        ops++
    }
    override fun drawCircle(color: Color, radius: Float, center: Offset, alpha: Float, style: DrawStyle, colorFilter: ColorFilter?,
        blendMode: BlendMode) {
        ops++
    }

    /** Median bytes per frame, once warm. */
    private fun bytes(frame: DrawScope.(Int) -> Unit): Double {
        fun sample(): Long {
            val start = bean.currentThreadAllocatedBytes
            repeat(256) { frame(it) }
            return bean.currentThreadAllocatedBytes - start
        }
        repeat(6) { sample() }
        return LongArray(5) { sample() }.sorted()[2] / 256.0
    }

    /** Fails if [frame] allocates more than the meter does over a few bare rectangles. */
    fun assertFree(what: String, frame: DrawScope.(Int) -> Unit) {
        val control = bytes { repeat(8) { drawRect(Color.Unspecified) } }
        val before = ops
        val bytes = bytes(frame)
        println("JUICE-ALLOC $what $bytes bytes/frame against $control, ${(ops - before) / 2816} commands/frame")
        assertTrue("$what draws something", ops > before)
        assertTrue("$what allocates $bytes bytes/frame against $control", bytes <= control + 1)
    }
}

/** Real touches on the crystal board, and proof that nothing runs once it is still. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class CrystalPlayfieldTest : GraphTest() {
    private val feedback = RecordingFeedback()

    /** [look] is in place before the screen opens, because a change of theme moves the test phone's bars. */
    private fun play(name: String, mode: CrystalMode = CrystalMode.CLASSIC, seed: Long = 21, look: (AppSettings) -> AppSettings = { it },
        block: Phone.(AppGraph, CrystalField) -> Unit) {
        CrystalModeMemory(RuntimeEnvironment.getApplication()).mode = mode
        val graph = testGraph(name, feedback)
        graph.settings.update(look)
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

    // Juice, the new best and the idle hint

    private fun Phone.swap(f: CrystalField, a: Int, b: Int) {
        touch(MotionEvent.ACTION_DOWN, f.x(a), f.y(a))
        touch(MotionEvent.ACTION_MOVE, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
        touch(MotionEvent.ACTION_UP, f.x(a) + (f.x(b) - f.x(a)) * .4f, f.y(a) + (f.y(b) - f.y(a)) * .4f)
    }

    @Test fun everyJuiceComesToACompleteRest() = play("juice", CrystalMode.ZEN) { graph, f ->
        val fx = graph.crystalSession.fx
        for (juice in JuiceLevel.entries) {
            graph.settings.update { it.copy(juice = juice, crystalFx = CrystalFxDensity.HYPER) }
            // Chains raise the peak, so its badge jumps along.
            val (info, a, b) = deepSwap(CrystalMode.ZEN, 4)
            graph.crystalSession.startRun(info)
            pumpUntil("the board") { !graph.crystalSession.busy }
            idle(600)
            swap(f, a, b)
            while (!fx.settled) idle(8)
            idle(16)
            assertEquals("$juice: only rubber outlasts the fall", juice != JuiceLevel.CALM, fx.boardMs >= 0f)
            assertFalse("and the finger need not wait for it", fx.moving)
            settle(graph)
            assertEquals("$juice", 0, idleFrames(2000))
        }
    }

    /** A gem can be picked up while it still wobbles from its landing. It is drawn once, under the finger. */
    @Test fun aWobblingGemCanBeTaken() = play("wobble", CrystalMode.ZEN) { graph, f ->
        graph.settings.update { it.copy(juice = JuiceLevel.JUICY) }
        val fx = graph.crystalSession.fx
        swaps(graph).first().let { (a, b) -> swap(f, a, b) }
        while (!fx.settled) idle(8)
        val (c, d) = swaps(graph).first()
        swap(f, c, d)
        assertEquals(2, moves(graph))
        settle(graph)
    }

    @Test fun theIdleHintIsOneBurstOfFramesInAnHourOfNone() = play("hint") { graph, f ->
        val s = graph.crystalSession
        graph.settings.update { it.copy(swapHint = SwapHint.FAST_8S) }
        idle(50)
        assertTrue(s.hintPending)
        assertEquals("waiting costs nothing", 0, idleFrames(7000))
        assertTrue(s.hintPending)
        idle(1100)
        assertTrue("pointing", s.fx.hintFrom >= 0)
        val shown = idleFrames(3000)
        assertTrue("$shown frames", shown in 30..70)
        assertEquals(-1f, s.fx.boardMs)
        assertEquals("and never again", 0, idleFrames(60_000))
        // A finger on the board, however briefly, asks for the next one.
        tap(f.x(0), f.y(0))
        tap(f.x(0), f.y(0))
        idle(8100)
        assertTrue(s.fx.hintFrom >= 0)
        val before = recompositions
        touch(MotionEvent.ACTION_DOWN, f.x(27), f.y(27))
        assertEquals("gone under the finger", -1 to -1f, s.fx.hintFrom to s.fx.boardMs)
        assertFalse(s.hintPending)
        assertTrue("${recompositions - before}", recompositions - before <= 1)
        assertEquals("a resting finger holds it back", 0, idleFrames(20_000))
        touch(MotionEvent.ACTION_CANCEL, f.x(27), f.y(27))
        assertTrue(s.hintPending)
        // A sheet over the board: no wait, no glint, and a new wait when it closes.
        click("Seed and fairness")
        idle(900)
        assertFalse(s.hintPending)
        assertEquals(0, idleFrames(20_000))
        click("Close")
        idle(300)
        assertTrue(s.hintPending)
        idle(8000)
        assertTrue(s.fx.hintFrom >= 0)
        click("Seed and fairness")
        assertEquals("a glint does not play on under a sheet", -1f, s.fx.clockMs)
    }

    /** Pale themes are where a glint gets lost. The outline has to stand out from the cells and from the frame between them. */
    @Test fun theHintStandsOutOnEveryTheme() {
        for (theme in AppTheme.entries) {
            val p = theme.palette
            val gems = CrystalInk(p, 120f).pointer
            println("HINT-CONTRAST $theme cell ${contrast(gems, p.cell)} well ${contrast(gems, p.well)}")
            assertTrue("$theme on a cell", contrast(gems, p.cell) >= 4.5f)
            assertTrue("$theme on the frame", contrast(gems, p.well) >= 3f)
            for (tiles in WordTileStyle.entries) for (surface in BoardSurface.entries) {
                val art = WordArt(p, 97f, 3f, tiles, surface)
                assertTrue("$theme: a coin on the page", contrast(art.pointer, art.page) >= 4.5f)
                assertTrue("$theme: the letter on it", contrast(art.pointed, art.pointer) >= 4.5f)
            }
        }
    }

    /** The last swap of a run beats the best: the cheer is seen before the results take the screen. */
    @Test fun aRecordOnTheLastMoveIsCheeredBeforeTheResults() = play("encore") { graph, _ ->
        val s = graph.crystalSession
        val past = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seedOf(77)))
        CrystalBot(1, .0).play(graph, past, 1)
        past.forfeit()
        graph.crystalTelemetry.checkpoint(past)
        // One point below what the bot is about to score, so that only its last swap gets past it.
        val bot = CrystalBot(3, .8)
        val rehearsal = CrystalEngine(crystalInfo(CrystalMode.CLASSIC, 21))
        var before = 0L
        while (!rehearsal.isOver) {
            before = rehearsal.score
            bot.choose(rehearsal.board).let { (a, b) -> assertTrue(rehearsal.swap(a, b)) }
        }
        runBlocking {
            graph.crystalTelemetry.flush()
            graph.crystalTelemetry.read { execSQL("UPDATE crystal_runs SET final_score=$before WHERE is_completed=1") }
        }
        s.startRun(crystalInfo(CrystalMode.CLASSIC, 21))
        pumpUntil("the run") { !s.busy }
        assertEquals(before, s.best)
        val again = CrystalBot(3, .8)
        // The margin beside the board darkens with the results, and with nothing else.
        fun margin() = render().getPixel(12, 1000)
        val bare = margin()
        while (s.report == null) again.choose(s.engine!!.board).let { (a, b) -> assertTrue(s.swap(a, b, s.timing(0))) }
        assertTrue(s.report!!.newBest)
        assertTrue(s.report!!.revealMs >= s.fx.settleMs + 700)
        while (s.fx.cheer == null) idle(8)
        assertFalse(Sfx.GAME_OVER in feedback.sounds)
        idle(600)
        assertEquals("still the board's moment", bare, margin())
        idle(1500)
        assertNotEquals("the results are up", bare, margin())
        assertTrue(shows("Moves spent"))
        assertEquals(1, feedback.sounds.count { it == Sfx.NEW_BEST })
        assertEquals("a finished board is still", 0, idleFrames())
    }

    /** Hitting an exact tie with the prior best keeps "Best X" until a later move strictly passes it. */
    @Test fun anExactTieDoesNotShowNewBestUntilPassed() = play("crystal_tie") { graph, _ ->
        val s = graph.crystalSession
        s.startRun(crystalInfo(CrystalMode.CLASSIC, 21))
        pumpUntil("past run") { !s.busy }
        val first = CrystalBot(3, .8).choose(s.engine!!.board)
        assertTrue(s.swap(first.first, first.second, s.timing(0)))
        val tieScore = s.hud.score
        s.forfeit()
        pumpUntil("forfeit") { !s.busy }
        runBlocking { graph.crystalTelemetry.flush() }

        s.startRun(crystalInfo(CrystalMode.CLASSIC, 21))
        pumpUntil("crystal tie run") { !s.busy }
        idle(200)
        assertEquals(tieScore, s.priorBest)
        feedback.sounds.clear()

        assertTrue(s.swap(first.first, first.second, s.timing(0)))
        idle(2500)
        assertEquals(tieScore, s.hud.score)
        assertFalse("exact tie must not claim New best", shows("New best"))
        assertTrue(shows("Best "))
        assertEquals(0, feedback.sounds.count { it == Sfx.NEW_BEST })

        val second = CrystalBot(3, .8).choose(s.engine!!.board)
        assertTrue(s.swap(second.first, second.second, s.timing(0)))
        idle(2500)
        assertTrue(s.hud.score > tieScore)
        assertTrue("passing priorBest shows New best", shows("New best"))
        assertEquals(1, feedback.sounds.count { it == Sfx.NEW_BEST })
    }

    /** Swap, landing, cheer and glint, each drawn all the way through by a warm renderer. */
    @Test fun juiceDrawsWithoutAllocating() {
        val g = CrystalGeometry(996f, 1200f, 3f)
        val art = CrystalArt(AppTheme.SAKURA_CREAM.palette, g.cell)
        val ink = CrystalInk(art.palette, g.cell)
        for (juice in listOf(JuiceLevel.JUICY, JuiceLevel.ARCADE)) freeAt(juice, DrawMeter(), art, ink, g)
    }

    private fun freeAt(juice: JuiceLevel, meter: DrawMeter, art: CrystalArt, ink: CrystalInk, g: CrystalGeometry) {
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 4)
        val game = CrystalEngine(info)
        val fx = CrystalFxController(feedback)
        fx.capture(game.board)
        assertTrue(game.swap(a, b))
        fx.play(CrystalFxDensity.HYPER, game.events, false, 0f, juice, 9_000)
        meter.assertFree("$juice crystal rubbery swap with its gleam") { drawMotion(fx, 10f + it * .5f, art, ink, g) }
        val clock = BroadcastFrameClock()
        val job = CoroutineScope(Dispatchers.Unconfined + clock).launch { fx.run() }
        var nanos = 0L
        fun until(what: String, condition: () -> Boolean) {
            while (!condition()) {
                clock.sendFrame(nanos)
                nanos += 8_000_000
                check(nanos < 8_000_000_000L) { what }
            }
        }
        if (juice == JuiceLevel.ARCADE) {
            until("gems on their way out") { (0..63).any { fx.goneMs[it] in 1f..fx.clockMs } }
            val leaving = fx.clockMs
            meter.assertFree("$juice crystals leaving") {
                drawMotion(fx, leaving + it * .3f, art, ink, g)
                fx.twist(leaving + it * .3f)
            }
        }
        until("a landing") { (0..63).count { fx.squash(it, fx.clockMs) > .08f } >= 3 && fx.lights.count > 0 }
        val landing = fx.clockMs
        meter.assertFree("crystal landing squash") { drawMotion(fx, landing + it * .2f, art, ink, g) }
        meter.assertFree("crystal chain light, ${fx.shards.count} shards") { drawLight(fx, landing + it * .2f, art, ink, g) }
        until("the cheer") { fx.cheer != null && fx.clockMs > fx.cheer!!.atMs + 120f }
        val cheer = fx.clockMs
        meter.assertFree("crystal new best, ${fx.shards.count} shards") {
            drawMotion(fx, cheer + it * .2f, art, ink, g)
            drawLight(fx, cheer + it * .2f, art, ink, g)
        }
        job.cancel()
        fx.cancel()
        fx.capture(game.board)
        fx.hint(CrystalFxDensity.RICH, 27, 35, juice)
        meter.assertFree("$juice crystal idle hint") { drawMotion(fx, it * 3.7f, art, ink, g) }
        if (juice != JuiceLevel.ARCADE) return
        fx.cancel()
        fx.arrive(game.board, CrystalFxDensity.HYPER, juice)
        meter.assertFree("$juice crystal rain") { drawMotion(fx, 100f + it * 1.7f, art, ink, g) }
        fx.cancel()
        fx.bow(game.board, CrystalFxDensity.HYPER, juice)
        meter.assertFree("$juice crystal bow") { drawMotion(fx, it * 2f, art, ink, g) }
        fx.cancel()
    }

    // Pictures of moments that only exist for a few frames.

    @Test fun captureAJuicyCascadeThatIsANewBest() = play("cascade", CrystalMode.ARCANE,
        look = { it.copy(theme = AppTheme.SAKURA_CREAM, juice = JuiceLevel.JUICY, crystalFx = CrystalFxDensity.HYPER) }) { graph, f ->
        val s = graph.crystalSession
        // Something small to beat, so that this swap is also a new best.
        val past = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, seedOf(77)))
        CrystalBot(1, .0).play(graph, past, 1)
        past.forfeit()
        graph.crystalTelemetry.checkpoint(past)
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 5)
        s.startRun(info)
        pumpUntil("the board") { !s.busy && s.mode == CrystalMode.ZEN }
        idle(600)
        swap(crystals(), a, b)
        // The top of the chain: called out in full, while the gems that made the match still wobble from their fall.
        while (s.fx.callout?.title != "5× CASCADE" || s.fx.clockMs - s.fx.callout!!.atMs < 60f) {
            assertFalse("missed it", s.fx.settled)
            idle(8)
        }
        assertTrue("caught mid-wobble", (0..63).count { abs(s.fx.squash(it, s.fx.boardMs)) > .03f } >= 3)
        png("v4_crystal_juicy_cascade")
        while (s.fx.cheer == null) idle(8)
        idle(300)
        png("v4_crystal_new_best")
    }

    @Test fun captureTheIdleHint() = play("hintshot", look = { it.copy(theme = AppTheme.MATCHA_GARDEN, swapHint = SwapHint.FAST_8S) }) { graph, _ ->
        val fx = graph.crystalSession.fx
        while (fx.hintFrom < 0) idle(16)
        while (fx.boardMs < 200f) idle(8)
        png("v4_crystal_swap_hint")
    }
}
