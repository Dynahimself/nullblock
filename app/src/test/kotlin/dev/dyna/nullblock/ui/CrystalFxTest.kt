package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.ui.crystal.CrystalFxController
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** The choreography on its own: does it end where the engine did, when it should, and then stop? */
class CrystalFxTest {
    private val feedback = RecordingFeedback()

    private class Tour(val frames: Int, val settledAt: Float, val shards: Int, val lights: Int, val callouts: Set<String>,
        val shook: Boolean)

    /** Drives one playback at [hz] until it lets go of the frame clock, watching the pools on the way. */
    private fun CrystalFxController.tour(hz: Int = 60, each: (Float) -> Unit = {}): Tour = runBlocking {
        val clock = BroadcastFrameClock()
        val job: Job = launch(clock, start = CoroutineStart.UNDISPATCHED) { run() }
        var frames = 0
        var shards = 0
        var lights = 0
        var settledAt = -1f
        var shook = false
        val callouts = mutableSetOf<String>()
        var nanos = 1_000_000_000L
        while (job.isActive) {
            assertTrue("still going after ${frames} frames", frames < 1200)
            clock.sendFrame(nanos)
            nanos += 1_000_000_000L / hz
            yield()
            if (!job.isActive) break
            frames++
            shards = maxOf(shards, this@tour.shards.count)
            lights = maxOf(lights, this@tour.lights.count)
            callout?.let { callouts += it.title }
            if (shake(clockMs, true) != 0f || shake(clockMs, false) != 0f) shook = true
            if (settledAt < 0f && settled) settledAt = frames * 1000f / hz
            each(clockMs)
        }
        // OFF lets go in the same frame it lands.
        if (settledAt < 0f) settledAt = (frames + 1) * 1000f / hz
        assertFalse("someone is still waiting for a frame", clock.hasAwaiters)
        Tour(frames, settledAt, shards, lights, callouts, shook)
    }

    private fun CrystalFxController.assertAtRest() {
        assertEquals(-1f, clockMs)
        assertEquals(-1f, boardMs)
        assertNull(callout)
        assertEquals(0, shards.count + lights.count)
        assertTrue(settled)
    }

    @Test fun everyPlaybackLandsExactlyOnTheEnginesBoard() {
        for (density in CrystalFxDensity.entries) for (mode in CrystalMode.entries) {
            val game = CrystalEngine(crystalInfo(mode, 31L + density.ordinal))
            val random = Random(density.ordinal * 7 + mode.ordinal)
            val bot = CrystalBot(density.ordinal, .8)
            val fx = CrystalFxController(feedback)
            repeat(22) {
                if (game.isOver) return@repeat
                fx.capture(game.board)
                val ability = game.charge >= 65
                if (ability) {
                    val cell = random.nextInt(64)
                    if (!(if (random.nextBoolean()) game.transmute(cell) else game.shatter(cell))) game.shatter(cell)
                } else bot.choose(game.board).let { (a, b) -> assertTrue(game.swap(a, b)) }
                fx.play(density, game.events, false)
                fx.tour(120)
                fx.assertAtRest()
                // The last picture is kept, so it can be held against the engine after the fact.
                for (i in 0..63) {
                    assertEquals("$density $mode swap $it cell $i", game.board.color(i), fx.hue[i].toInt())
                    assertEquals("$density $mode swap $it cell $i", game.board.special(i).ordinal, fx.kind[i].toInt())
                }
            }
        }
    }

    /** One board, one combo, four settings. */
    private fun combo(density: CrystalFxDensity): Tour {
        val game = CrystalEngine.restore(CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, 5)).snapshot().let {
            it.copy(board = it.board.copy().apply {
                set(27, color(27), CrystalSpecial.NOVA)
                set(28, color(28), CrystalSpecial.BEAM_H)
                set(24, color(24), CrystalSpecial.PRISM)
            })
        })
        val fx = CrystalFxController(feedback)
        fx.capture(game.board)
        assertTrue(game.swap(27, 28))
        assertEquals(MegaComboKind.HYPER_CROSS, game.lastMove.metrics.megaComboKind)
        fx.play(density, game.events, false)
        val tour = fx.tour()
        fx.assertAtRest()
        return tour
    }

    @Test fun fourTiersAreFourDifferentShows() {
        val (off, subtle, rich, hyper) = CrystalFxDensity.entries.map(::combo)
        println("AUDIT crystal FX shards ${listOf(off, subtle, rich, hyper).map { it.shards }}, " +
            "lights ${listOf(off, subtle, rich, hyper).map { it.lights }}, settle ${listOf(off, subtle, rich, hyper).map { it.settledAt }} ms")
        assertEquals("OFF is only motion", 0, off.shards + off.lights)
        assertEquals(emptySet<String>(), off.callouts)
        assertFalse(off.shook || subtle.shook)
        assertTrue(rich.shook && hyper.shook)
        assertTrue(subtle.shards in 1..40)
        assertTrue(rich.shards in subtle.shards + 1..96)
        assertTrue(hyper.shards in rich.shards + 1..160)
        assertTrue(subtle.lights > 0 && rich.lights > 0 && hyper.lights in 1..48)
        assertTrue("HYPER CROSS" in hyper.callouts && "HYPER CROSS" in rich.callouts)
        assertTrue("${off.settledAt} < ${rich.settledAt}", off.settledAt < rich.settledAt)
    }

    private fun simpleSwap(): Pair<CrystalEngine, Pair<Int, Int>> {
        for (seed in 1L..200L) {
            val game = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seed))
            for ((a, b) in Reference(game.board).swaps()) {
                val trial = CrystalEngine(CrystalRunInfo(CrystalMode.CLASSIC, seed))
                trial.swap(a, b)
                if (trial.lastMove.metrics.cascadeDepth == 1 && trial.lastMove.metrics.crystalsCleared == 3 && a / 8 == b / 8 &&
                    trial.events.none { it is CrystalFxEvent.BoardShuffle }) return game to (a to b)
            }
        }
        error("No plain swap in 200 openings")
    }

    @Test fun plainSwapsAreQuickAndDeepChainsAreCapped() {
        for ((density, most) in listOf(CrystalFxDensity.OFF to 200f, CrystalFxDensity.SUBTLE to 420f, CrystalFxDensity.RICH to 480f,
            CrystalFxDensity.HYPER to 520f)) {
            val (game, swap) = simpleSwap()
            val fx = CrystalFxController(feedback)
            fx.capture(game.board)
            game.swap(swap.first, swap.second)
            fx.play(density, game.events, false)
            assertTrue("$density settles in ${fx.settleMs} ms", fx.settleMs <= most)
        }
        // The deepest chains a careful player finds in a thousand swaps.
        var longest = 0f
        val fx = CrystalFxController(feedback)
        val bot = CrystalBot(5, 1.0)
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 77))
        repeat(1000) {
            fx.capture(game.board)
            bot.choose(game.board).let { (a, b) -> game.swap(a, b) }
            fx.play(CrystalFxDensity.HYPER, game.events, false)
            if (fx.settleMs > longest) {
                longest = fx.settleMs
                val tour = fx.tour()
                assertTrue("depth ${game.lastMove.metrics.cascadeDepth} took ${tour.settledAt} ms",
                    tour.settledAt <= CrystalFxController.MAX_SETTLE_MS + 40)
            }
        }
        println("AUDIT longest crystal chain scheduled at $longest ms, played inside ${CrystalFxController.MAX_SETTLE_MS} ms")
    }

    @Test fun aTouchHurriesTheChainAndAQueuedSwapFiresOnLanding() {
        val (game, swap) = simpleSwap()
        val fx = CrystalFxController(feedback)
        fun start() {
            fx.capture(game.board)
            fx.play(CrystalFxDensity.RICH, game.events, false)
        }
        fx.capture(game.board)
        game.swap(swap.first, swap.second)
        fx.play(CrystalFxDensity.RICH, game.events, false)
        val calm = fx.tour().settledAt
        start()
        fx.hurry()
        val hurried = fx.tour().settledAt
        assertTrue("$hurried < $calm", hurried < calm)
        start()
        var fired = -1f
        fx.whenSettled { fail("far too early to queue") }
        val at = fx.settleMs
        fx.tour { clock -> if (fired < 0f && clock > at - 90f && clock < at) fx.whenSettled { fired = fx.clockMs } }
        assertTrue("$fired", fired >= at)
        fx.assertAtRest()
    }

    @Test fun aRefusedSwapSpringsBackWithinTheBudget() {
        val fx = CrystalFxController(feedback)
        fx.capture(quietBoard())
        feedback.sounds.clear()
        fx.refuse(CrystalFxDensity.OFF, 8, 9)
        assertTrue("the board never stopped being playable", fx.settled)
        val tour = fx.tour()
        assertTrue("${tour.frames}", tour.frames in 10..12)
        assertEquals(listOf(Sfx.CRYSTAL_INVALID), feedback.sounds)
        fx.assertAtRest()
    }

    @Test fun cascadesClimbInPitch() {
        val fx = CrystalFxController(feedback)
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 3))
        val bot = CrystalBot(9, 1.0)
        while (game.lastMove.metrics.cascadeDepth < 4) {
            fx.capture(game.board)
            bot.choose(game.board).let { (a, b) -> game.swap(a, b) }
        }
        feedback.sounds.clear()
        fx.play(CrystalFxDensity.RICH, game.events, false)
        fx.tour()
        val heard = feedback.sounds.filter { it in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 }
        assertEquals((1..4).map { Sfx.cascade(it) }, heard.distinct().take(4))
        assertEquals(Sfx.CRYSTAL_SWAP, feedback.sounds.first())
    }

    @Test fun cancelDropsTheChainItsSoundsAndTheWaitingSwap() = runBlocking {
        val fx = CrystalFxController(feedback)
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 3))
        val bot = CrystalBot(9, 1.0)
        while (game.lastMove.metrics.cascadeDepth < 3) {
            fx.capture(game.board)
            bot.choose(game.board).let { (a, b) -> game.swap(a, b) }
        }
        fx.play(CrystalFxDensity.HYPER, game.events, true)
        val clock = BroadcastFrameClock()
        val loop = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        var nanos = 1_000_000_000L
        while (fx.settleMs - fx.clockMs > 120f) {
            clock.sendFrame(nanos)
            nanos += 16_000_000
            yield()
        }
        assertTrue(!fx.settled && fx.boardMs >= 0f && fx.shards.count > 0)
        fx.whenSettled { fail("the waiting swap reached the next board") }
        feedback.sounds.clear()
        fx.cancel()
        fx.assertAtRest()
        assertEquals(0f, fx.durationMs)
        assertEquals(0f, fx.settleMs)
        repeat(30) {
            clock.sendFrame(nanos)
            nanos += 16_000_000
            yield()
        }
        assertTrue(loop.isCompleted)
        fx.assertAtRest()
        assertEquals(0f, fx.shake(10f, true))
        assertEquals("no game over, no cascade", emptyList<Sfx>(), feedback.sounds)
        val idle = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        assertTrue("nothing left to run", idle.isCompleted)
        assertFalse(clock.hasAwaiters)
    }
}
