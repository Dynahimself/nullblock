package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.ui.crystal.ShardPool
import dev.dyna.nullblock.ui.words.WordFxController
import dev.dyna.nullblock.words.*
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** The light on its own: how much of it, for how long, and whether it stops. */
class WordFxTest {
    private val feedback = RecordingFeedback()

    private class Tour(val frames: Int, val endedAt: Float, val shards: Int, val callouts: Set<String>, val shookAcross: Boolean,
        val shookDown: Boolean)

    /** Drives one playback at [hz] until it lets go of the frame clock. */
    private fun WordFxController.tour(hz: Int = 60, each: (Float) -> Unit = {}): Tour = runBlocking {
        val clock = BroadcastFrameClock()
        val job: Job = launch(clock, start = CoroutineStart.UNDISPATCHED) { run() }
        var frames = 0
        var most = 0
        var last = 0f
        var across = false
        var down = false
        val callouts = mutableSetOf<String>()
        var nanos = 1_000_000_000L
        while (job.isActive) {
            assertTrue("still going after $frames frames", frames < 600)
            most = maxOf(most, shards.count)
            callout?.let { callouts += listOf(it.title, it.detail).filter(String::isNotEmpty) }
            if (shake(clockMs, false) != 0f) across = true
            if (shake(clockMs, true) != 0f) down = true
            last = clockMs
            each(clockMs)
            clock.sendFrame(nanos)
            nanos += 1_000_000_000L / hz
            yield()
            frames++
        }
        assertFalse("someone is still waiting for a frame", clock.hasAwaiters)
        Tour(frames, last, most, callouts, across, down)
    }

    private fun WordFxController.assertAtRest(what: String = "") {
        assertEquals(what, -1f, clockMs)
        assertEquals(what, -1f, pillMs)
        assertEquals(what, -1f, dealMs)
        assertEquals(what, 0f, durationMs)
        assertNull(what, callout)
        assertEquals(what, 0, shards.count)
        assertTrue(what, settled)
        assertEquals(what, 0f, shake(clockMs, true) + shake(clockMs, false))
    }

    private fun WordFxController.show(density: WordFxDensity, game: WordEngine, act: WordEngine.() -> Unit) {
        capture(game)
        game.act()
        play(density, game.events, game.info.mode == WordMode.ZEN)
    }

    @Test fun everyPlaybackEndsAtRestInEveryModeAndDensity() {
        for (density in WordFxDensity.entries) for (mode in WordMode.entries) {
            val what = "$density $mode"
            val game = WordEngine(wordInfo(mode, WordCategory.NATURE, 31L + density.ordinal))
            val random = Random(density.ordinal * 7 + mode.ordinal)
            val fx = WordFxController(feedback)
            repeat(26) {
                if (game.isOver) return@repeat
                game.advanceActiveTime(random.nextLong(200, 6000))
                feedback.sounds.clear()
                val ability = WordAbility.entries.shuffled(random).firstOrNull { game.affords(it) }
                val streak = game.streak
                when {
                    ability != null -> {
                        fx.show(density, game) { assertTrue(use(ability)) }
                        fx.tour(120)
                        assertEquals(what, listOf(Sfx.WORD_HINT), feedback.sounds)
                    }
                    random.nextInt(4) == 0 -> {
                        fx.show(density, game) { assertEquals(WordSwipe.MISS, miss(4)) }
                        fx.tour(120)
                        assertEquals(what, listOf(Sfx.WORD_INVALID), feedback.sounds)
                    }
                    else -> {
                        val wave = game.wave
                        fx.show(density, game) { find(open().random(random), random.nextBoolean()) }
                        fx.tour(120)
                        val rises = Sfx.wordFind(if (mode == WordMode.ZEN) 0 else if (game.lastFind.assisted) streak else streak + 1)
                        assertEquals(what, rises, feedback.sounds.first())
                        assertEquals(what, 1, feedback.sounds.count { it.name.startsWith("WORD_FIND") })
                        assertEquals("$what: every rune is heard", game.lastFind.bonusCells, feedback.sounds.count { it == Sfx.WORD_BONUS })
                        assertEquals(what, game.wave > wave, Sfx.WORD_WAVE in feedback.sounds)
                        assertEquals(what, game.isOver, Sfx.WORD_ALL_FOUND in feedback.sounds)
                    }
                }
                fx.assertAtRest(what)
            }
        }
    }

    /** A word through a rune at the top of a streak: the brightest single find there is. */
    private fun brightest(density: WordFxDensity): Pair<WordFxController, WordEngine> {
        for (seed in 1L..200L) {
            val game = WordEngine(WordRunInfo(WordMode.CIPHER, seed, WordCategory.COSMOS))
            val rich = game.puzzle.words.indices.firstOrNull { i -> game.puzzle.words[i].path.cells().count(game.puzzle::isBonus) >= 2 } ?: continue
            for (i in game.open()) if (i != rich && game.foundCount < 3) game.find(i)
            val fx = WordFxController(feedback)
            fx.show(density, game) { find(rich) }
            assertEquals(10, game.lastFind.multiplierQuarters)
            return fx to game
        }
        error("No such board")
    }

    @Test fun eachDensityAddsLightAndStaysUnderItsCap() {
        val (off, subtle, rich, hyper) = WordFxDensity.entries.map { brightest(it).first.tour() }
        println("WORD-FX shards ${listOf(off, subtle, rich, hyper).map { it.shards }}, ends " +
            "${listOf(off, subtle, rich, hyper).map { it.endedAt }} ms, callouts ${listOf(off, subtle, rich, hyper).map { it.callouts }}")
        assertEquals("OFF locks the pill in on the spot", 0, off.frames)
        assertEquals(0, off.shards)
        assertTrue(subtle.shards in 1..ShardPool.CAPACITY / 4)
        assertTrue(rich.shards in subtle.shards + 1..ShardPool.CAPACITY * 3 / 5)
        assertTrue(hyper.shards in rich.shards + 1..ShardPool.CAPACITY)
        for (calm in listOf(off, subtle)) {
            assertEquals(emptySet<String>(), calm.callouts)
            assertFalse(calm.shookAcross || calm.shookDown)
        }
        assertTrue("${rich.callouts}", rich.callouts.any { it.startsWith("+") } && "×2.5" in rich.callouts)
        assertTrue("${hyper.callouts}", "BLAZING ×2.5!" in hyper.callouts)
        assertTrue(subtle.endedAt < rich.endedAt && rich.endedAt < hyper.endedAt)
        assertTrue("a find never holds the light for longer than a second", hyper.endedAt < 1000f)
    }

    @Test fun aSolvedBoardAndAClearedWaveAreAnnounced() {
        fun last(mode: WordMode, density: WordFxDensity): Pair<WordFxController, Tour> {
            val game = WordEngine(WordRunInfo(mode, 77, WordCategory.ARCANA))
            while (game.open().size > 1) game.find(game.open().first())
            val fx = WordFxController(feedback)
            fx.show(density, game) { find(open().single()) }
            return fx to fx.tour()
        }
        assertTrue("SOLVED!" in last(WordMode.CLASSIC, WordFxDensity.HYPER).second.callouts)
        assertTrue("SOLVED" in last(WordMode.CLASSIC, WordFxDensity.RICH).second.callouts)
        with(last(WordMode.BLITZ, WordFxDensity.HYPER).second) {
            assertTrue("$callouts", "WAVE 1 CLEARED!" in callouts)
            assertTrue("a big clear lands", shookDown && !shookAcross)
        }
        with(last(WordMode.ZEN, WordFxDensity.HYPER).second) { assertFalse("but not in Zen", shookDown || shookAcross) }
        for (quiet in listOf(WordFxDensity.OFF, WordFxDensity.SUBTLE))
            assertEquals(emptySet<String>(), last(WordMode.CLASSIC, quiet).second.callouts)
        assertEquals("OFF waits for nothing", 0, last(WordMode.ZEN, WordFxDensity.OFF).second.frames)
    }

    /** The clock is capped, so a wave can be worth any part of its bonus. */
    @Test fun aSingleSecondIsNotSeconds() {
        for ((bonus, says) in listOf(1000L to "+1 SECOND", 1500L to "+1.5 SECONDS", 2000L to "+2 SECONDS")) {
            val game = WordEngine(WordRunInfo(WordMode.BLITZ, 77, WordCategory.ARCANA))
            while (game.open().size > 1) game.find(game.open().first())
            val own = WordFairnessSpec.timeBonusMs(game.puzzle.words[game.open().single()].text.length)
            game.advanceActiveTime(game.blitzRemainingMs - (WordMode.BLITZ.clockMs - bonus - own))
            val fx = WordFxController(feedback)
            fx.show(WordFxDensity.RICH, game) { find(open().single()) }
            assertEquals(bonus, game.events.filterIsInstance<WordFxEvent.WaveCleared>().single().timeBonusMs)
            assertTrue(says in fx.tour().callouts)
        }
    }

    /** The solved board stays until it has dissolved. The engine is already a wave ahead. */
    @Test fun aWaveChangeKeepsTheOldBoardUntilItHasLeft() {
        val game = WordEngine(WordRunInfo(WordMode.ZEN, 5, WordCategory.NATURE))
        while (game.open().size > 1) game.find(game.open().first())
        val before = game.puzzle
        val fx = WordFxController(feedback)
        fx.show(WordFxDensity.RICH, game) { find(open().single()) }
        assertNotSame(before, game.puzzle)
        assertSame(before, fx.solved)
        assertFalse(fx.settled)
        var settledAt = -1f
        val tour = fx.tour(120) { now -> if (settledAt < 0f && fx.settled) settledAt = now }
        assertEquals(fx.tier.lock + fx.tier.hold + fx.tier.fade + fx.tier.enter, settledAt, 10f)
        assertTrue("a wave costs the player ${settledAt} ms", settledAt < 900f)
        assertTrue(tour.endedAt >= settledAt)
        fx.assertAtRest()
        // A finger that is already down gets the next board at once, and the light plays on.
        while (game.open().size > 1) game.find(game.open().first())
        fx.show(WordFxDensity.RICH, game) { find(open().single()) }
        fx.land()
        assertTrue(fx.settled)
        assertTrue(fx.clockMs >= 0f)
        fx.tour { assertTrue(fx.settled) }
        fx.assertAtRest()
    }

    @Test fun aMissNudgesAlongTheSwipeAndOnlyWhenAsked() {
        fun missed(density: WordFxDensity, mode: WordMode, across: Boolean): Tour {
            val game = WordEngine(WordRunInfo(mode, 4, WordCategory.SYSTEMS))
            val path = game.puzzle.grid.letters.indices.firstNotNullOf { from ->
                val to = from + if (across) 3 else 3 * mode.size
                game.puzzle.grid.takeIf { it.resolveLine(from, to).length == 4 && game.puzzle.indexOf(from, to) < 0 }?.resolveLine(from, to)
            }
            val fx = WordFxController(feedback)
            fx.show(density, game) { swipe(path.start, path.end) }
            return fx.tour()
        }
        feedback.haptics.clear()
        assertTrue(missed(WordFxDensity.RICH, WordMode.CLASSIC, true).let { it.shookAcross && !it.shookDown })
        assertTrue(missed(WordFxDensity.HYPER, WordMode.CLASSIC, false).let { it.shookDown && !it.shookAcross })
        assertEquals(listOf(Haptic.DENIED, Haptic.DENIED), feedback.haptics)
        for ((density, mode) in listOf(WordFxDensity.OFF to WordMode.CLASSIC, WordFxDensity.SUBTLE to WordMode.CLASSIC, WordFxDensity.HYPER to WordMode.ZEN))
            assertFalse("$density $mode", missed(density, mode, true).let { it.shookAcross || it.shookDown })
        assertEquals("Zen does not scold", Haptic.GRID_TICK, feedback.haptics.last())
        assertTrue("brief", WordFxDensity.entries.all { missed(it, WordMode.CLASSIC, true).endedAt <= 320f })
        assertEquals("a miss throws no light", 0, missed(WordFxDensity.HYPER, WordMode.CLASSIC, true).shards)
    }

    @Test fun cancelTakesEverythingWithItAndANewerPlaybackTakesOver() = runBlocking {
        val clock = BroadcastFrameClock()
        val (fx, game) = brightest(WordFxDensity.HYPER)
        val loop = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        for (n in 0..3) {
            clock.sendFrame(n * 16_000_000L)
            yield()
        }
        assertTrue(fx.clockMs > 0f && fx.shards.count > 0)
        val owed = game.lastFind.bonusCells - feedback.sounds.count { it == Sfx.WORD_BONUS }
        assertTrue("a rune is still to come", owed > 0)
        feedback.sounds.clear()
        fx.cancel()
        fx.assertAtRest("cancelled")
        clock.sendFrame(80_000_000L)
        yield()
        assertTrue(loop.isCompleted)
        assertFalse(clock.hasAwaiters)
        assertEquals("nothing is heard afterwards", emptyList<Sfx>(), feedback.sounds)
        val idle = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        assertTrue("nothing left to run", idle.isCompleted)

        // Two quick finds: the first loop hands over and must not end the second one's light.
        fx.show(WordFxDensity.HYPER, game) { find(open().first()) }
        val first = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        clock.sendFrame(100_000_000L)
        yield()
        fx.show(WordFxDensity.HYPER, game) { find(open().first()) }
        val second = launch(clock, start = CoroutineStart.UNDISPATCHED) { fx.run() }
        clock.sendFrame(116_000_000L)
        yield()
        assertTrue(first.isCompleted && second.isActive)
        assertTrue(fx.clockMs >= 0f)
        var nanos = 132_000_000L
        while (second.isActive) {
            clock.sendFrame(nanos)
            nanos += 16_000_000L
            yield()
            check(nanos < 4_000_000_000L)
        }
        fx.assertAtRest("after both")
    }

    @Test fun theLightLastsAsLongAtAnyRefreshRate() {
        val ends = listOf(30, 60, 120).map { brightest(WordFxDensity.HYPER).first.tour(it).endedAt }
        assertTrue("$ends", ends.max() - ends.min() <= 34f)
    }
}
