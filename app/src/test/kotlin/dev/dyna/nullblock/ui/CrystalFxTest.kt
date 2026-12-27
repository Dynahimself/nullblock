package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.ui.crystal.CrystalFxController
import dev.dyna.nullblock.ui.crystal.hintGlow
import dev.dyna.nullblock.ui.crystal.swapped
import dev.dyna.nullblock.ui.game.CalloutTone
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** Sends frames until [run] lets go of them, and returns how many it took. For playbacks without a screen. */
internal fun playOut(hz: Int = 60, each: () -> Unit = {}, run: suspend () -> Unit): Int = runBlocking {
    val clock = BroadcastFrameClock()
    val job: Job = launch(clock, start = CoroutineStart.UNDISPATCHED) { run() }
    var frames = 0
    while (job.isActive) {
        check(frames++ < 2400) { "Still going" }
        clock.sendFrame(1_000_000_000L + frames * 1_000_000_000L / hz)
        yield()
        each()
    }
    check(!clock.hasAwaiters) { "Someone is still waiting for a frame" }
    frames
}

/** A run on which one swap sets off at least [depth] matches in a row, and that swap. */
internal fun deepSwap(mode: CrystalMode, depth: Int): Triple<CrystalRunInfo, Int, Int> {
    for (seed in 1L..4000L) {
        val info = crystalInfo(mode, seed)
        for ((a, b) in Reference(CrystalEngine(info).board).swaps().take(6)) {
            val game = CrystalEngine(info)
            if (game.swap(a, b) && game.events.maxOf { it.depth } >= depth) return Triple(info, a, b)
        }
    }
    error("No such board")
}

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
        assertNull(cheer)
        assertEquals(0, shards.count + lights.count)
        assertTrue(settled)
        assertEquals(1f, zoom(clockMs))
        for (i in 0..63) assertEquals(0f, squash(i, clockMs))
    }

    @Test fun everyPlaybackLandsExactlyOnTheEnginesBoard() {
        for (juice in listOf(JuiceLevel.LIVELY, JuiceLevel.ARCADE)) for (density in CrystalFxDensity.entries) for (mode in CrystalMode.entries) {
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
                fx.play(density, game.events, false, juiciness = juice)
                fx.tour(120)
                fx.assertAtRest()
                // The last picture is kept, so it can be held against the engine after the fact.
                for (i in 0..63) {
                    assertEquals("$juice $density $mode swap $it cell $i", game.board.color(i), fx.hue[i].toInt())
                    assertEquals("$juice $density $mode swap $it cell $i", game.board.special(i).ordinal, fx.kind[i].toInt())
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

    /** What ARCADE adds is travel, not waiting: the board is playable again in the time a plain swap may take. */
    @Test fun arcadeTakesNoLongerThanItMay() {
        for ((density, most) in listOf(CrystalFxDensity.OFF to 200f, CrystalFxDensity.SUBTLE to 520f, CrystalFxDensity.RICH to 600f,
            CrystalFxDensity.HYPER to 640f)) {
            val (game, swap) = simpleSwap()
            val fx = CrystalFxController(feedback)
            fx.capture(game.board)
            game.swap(swap.first, swap.second)
            fx.play(density, game.events, false, juiciness = JuiceLevel.ARCADE)
            println("ARCADE plain swap at $density settles in ${fx.settleMs} ms")
            assertTrue("$density settles in ${fx.settleMs} ms", fx.settleMs <= most)
        }
        val fx = CrystalFxController(feedback)
        val bot = CrystalBot(5, 1.0)
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 77))
        var longest = 0f
        repeat(300) {
            fx.capture(game.board)
            bot.choose(game.board).let { (a, b) -> game.swap(a, b) }
            fx.play(CrystalFxDensity.HYPER, game.events, false, juiciness = JuiceLevel.ARCADE)
            if (fx.settleMs > longest) {
                longest = fx.settleMs
                assertTrue(fx.tour().settledAt <= CrystalFxController.MAX_SETTLE_MS + 40)
            }
        }
    }

    @Test fun theCurtainShowsTheEnginesBoardAndGoes() {
        val game = CrystalEngine(CrystalRunInfo(CrystalMode.ZEN, 9))
        for (juice in JuiceLevel.entries) for (density in CrystalFxDensity.entries) {
            val shown = juice == JuiceLevel.ARCADE && density != CrystalFxDensity.OFF
            val fx = CrystalFxController(feedback)
            feedback.sounds.clear()
            fx.arrive(game.board, density, juice)
            assertEquals("$juice $density", !shown, fx.settled)
            if (shown) {
                assertTrue("playable in ${fx.settleMs} ms", fx.settleMs < 560f)
                fx.tour()
                for (i in 0..63) assertEquals(game.board.color(i), fx.hue[i].toInt())
            }
            fx.assertAtRest()
            fx.bow(game.board, density, juice)
            assertEquals("$juice $density", shown, fx.durationMs > 0f)
            assertTrue("nobody waits for a bow", fx.settled)
            if (shown) fx.tour()
            fx.assertAtRest()
            assertEquals("a picture, not a noise", emptyList<Sfx>(), feedback.sounds)
        }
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

    private class Feel(val settle: Float, val squash: Float, val stretch: Float, val zoom: Float, val shake: Float, val shards: Int, val frames: Int)

    /** The same deep chain, felt at one [juice]. */
    private fun feel(juice: JuiceLevel, density: CrystalFxDensity = CrystalFxDensity.RICH): Feel {
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 4)
        val game = CrystalEngine(info)
        val fx = CrystalFxController(feedback)
        fx.capture(game.board)
        assertTrue(game.swap(a, b))
        fx.play(density, game.events, false, 0f, juice)
        val settle = fx.settleMs
        var squash = 0f
        var stretch = 0f
        var zoom = 1f
        var shake = 0f
        val tour = fx.tour(120) { now ->
            for (i in 0..63) {
                squash = maxOf(squash, fx.squash(i, now))
                stretch = minOf(stretch, fx.squash(i, now))
            }
            zoom = maxOf(zoom, fx.zoom(now))
            shake = maxOf(shake, abs(fx.shake(now, true)))
        }
        fx.assertAtRest()
        return Feel(settle, squash, stretch, zoom, shake, tour.shards, tour.frames)
    }

    @Test fun eachJuiceIsMoreRubberyThanTheLast() {
        val (calm, lively, juicy) = JuiceLevel.entries.map { feel(it) }
        println("CRYSTAL-JUICE settle ${listOf(calm, lively, juicy).map { it.settle }}, squash ${listOf(calm, lively, juicy).map { it.squash }}, " +
            "zoom ${listOf(calm, lively, juicy).map { it.zoom }}, shake ${listOf(calm, lively, juicy).map { it.shake }}")
        assertEquals("CALM gems are stone", 0f, calm.squash - calm.stretch)
        assertEquals(1f, calm.zoom)
        assertTrue("a crisp give: ${lively.squash}", lively.squash in .06f..<.15f)
        assertTrue("a lush one: ${juicy.squash}", juicy.squash in .16f..<.3f)
        assertTrue(juicy.stretch < lively.stretch && lively.stretch < 0f)
        assertTrue(calm.settle < lively.settle && lively.settle < juicy.settle)
        assertTrue("juice is feel, not waiting: ${juicy.settle - calm.settle}", juicy.settle - calm.settle < 700f)
        assertTrue(calm.zoom < lively.zoom && lively.zoom < juicy.zoom && juicy.zoom < 1.04f)
        assertTrue(calm.shake < lively.shake && lively.shake < juicy.shake)
        assertTrue(calm.shards < lively.shards && lively.shards <= juicy.shards)
    }

    /** People who switched the light off get none of the rubber either. */
    @Test fun offStaysStiffAndSilentOfLightAtEveryJuice() {
        for (juice in JuiceLevel.entries) with(feel(juice, CrystalFxDensity.OFF)) {
            assertEquals("$juice", 0f, squash - stretch)
            assertEquals("$juice", 1f, zoom)
            assertEquals("$juice", 0, shards)
        }
        assertEquals(1, JuiceLevel.entries.map { feel(it, CrystalFxDensity.OFF).settle }.distinct().size)
    }

    @Test fun aSwapOvershootsWithJuiceAndEndsOnItsCell() {
        val reach = CrystalFxController.juices.map { j -> (0..200).maxOf { swapped(it / 200f, j.spring, false) } }
        assertEquals("CALM never passes its cell", 1f, reach[0])
        assertTrue("$reach", reach[1] in 1.05f..1.12f && reach[2] in 1.13f..1.25f)
        for (j in CrystalFxController.juices) for (tapped in listOf(true, false)) {
            assertEquals(0f, swapped(0f, j.spring, tapped), 1e-4f)
            assertEquals(1f, swapped(1f, j.spring, tapped), 1e-4f)
            // Nobody pulled a tapped pair, so it draws back first. A swiped one is already on its way.
            assertEquals(tapped && j.spring > 0f, (0..100).minOf { swapped(it / 100f, j.spring, tapped) } < -.01f)
        }
    }

    @Test fun aNewBestIsCheeredOnceWhenTheBoardHasLanded() {
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 3)
        for (density in CrystalFxDensity.entries) {
            val game = CrystalEngine(info)
            val fx = CrystalFxController(feedback)
            fx.capture(game.board)
            assertTrue(game.swap(a, b))
            feedback.sounds.clear()
            feedback.haptics.clear()
            // The last move of the run: triumph takes the place of the dirge.
            fx.play(density, game.events, true, record = 12_345)
            var early = false
            var gold = 0
            fx.tour {
                if (!fx.settled && Sfx.NEW_BEST in feedback.sounds) early = true
                fx.cheer?.let { cheer ->
                    assertEquals("NEW BEST!" to "12,345", cheer.title to cheer.detail)
                    assertEquals(CalloutTone.GOLD, cheer.tone)
                }
                gold = maxOf(gold, (0 until fx.shards.count).count { fx.shards.color[it] < 0 })
            }
            assertFalse("$density: not over a cascade", early)
            assertEquals("$density", 1, feedback.sounds.count { it == Sfx.NEW_BEST })
            assertFalse("$density", Sfx.GAME_OVER in feedback.sounds)
            assertTrue("$density", Haptic.COMBO in feedback.haptics)
            assertEquals("$density: $gold", density != CrystalFxDensity.OFF, gold >= 14)
            fx.assertAtRest()
        }
    }

    /** The best moment of a run must not be cut short by a player in full flight. */
    @Test fun theCheerSurvivesAQuickNextSwap() {
        val (info, a, b) = deepSwap(CrystalMode.ZEN, 2)
        val game = CrystalEngine(info)
        val fx = CrystalFxController(feedback)
        fx.capture(game.board)
        assertTrue(game.swap(a, b))
        fx.play(CrystalFxDensity.RICH, game.events, false, record = 900)
        feedback.sounds.clear()
        var left = -1f
        var next = false
        playOut(each = {
            if (!next && fx.settled) {
                next = true
                fx.capture(game.board)
                val (c, d) = Reference(game.board).swaps().first()
                assertTrue(game.swap(c, d))
                fx.play(CrystalFxDensity.RICH, game.events, false)
                left = fx.cheer!!.let { it.atMs + it.lifeMs }
                assertTrue("the shower keeps falling", (0 until fx.shards.count).any { fx.shards.color[it] < 0 })
                assertTrue(fx.durationMs >= left)
            }
        }) { fx.run() }
        assertTrue("$left", next && left in 1000f..1250f)
        playOut { fx.run() }
        fx.assertAtRest()
        assertEquals(1, feedback.sounds.count { it == Sfx.NEW_BEST })
    }

    @Test fun aHintIsOneShortGlintAndThenNothing() {
        val game = CrystalEngine(crystalInfo(CrystalMode.CLASSIC, 5))
        for (density in CrystalFxDensity.entries) for (juice in JuiceLevel.entries) {
            val fx = CrystalFxController(feedback)
            feedback.sounds.clear()
            fx.capture(game.board)
            fx.hint(density, 20, 21, juice)
            assertTrue("a finger may act through it", fx.settled)
            assertFalse(fx.moving)
            val frames = playOut {
                fx.run()
                fx.run()
            }
            assertTrue("$density $juice: $frames frames", frames in 57..60)
            assertEquals(-1 to -1, fx.hintFrom to fx.hintTo)
            assertEquals("it is a picture, not a noise", emptyList<Sfx>(), feedback.sounds)
            fx.assertAtRest()
        }
        assertEquals("gone at both ends", 0f, hintGlow(0f) + hintGlow(1f))
        assertTrue("clear in the middle", (20..70).all { hintGlow(it / 100f) > .7f })
    }
}
