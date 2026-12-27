package dev.dyna.nullblock.ui

import androidx.compose.runtime.BroadcastFrameClock
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.JuiceLevel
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
        assertNull(what, cheer)
        assertEquals(what, -1, hintCell)
        assertEquals(what, 0, shards.count)
        assertTrue(what, settled)
        assertEquals(what, 0f, shake(clockMs, true) + shake(clockMs, false))
    }

    private fun WordFxController.show(density: WordFxDensity, game: WordEngine, juice: JuiceLevel = JuiceLevel.LIVELY, act: WordEngine.() -> Unit) {
        capture(game)
        game.act()
        play(density, game.events, game.info.mode == WordMode.ZEN, juice)
    }

    @Test fun everyPlaybackEndsAtRestInEveryModeAndDensity() {
        for (juice in listOf(JuiceLevel.LIVELY, JuiceLevel.ARCADE)) for (density in WordFxDensity.entries) for (mode in WordMode.entries) {
            val what = "$juice $density $mode"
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
                        fx.show(density, game, juice) { assertTrue(use(ability)) }
                        fx.tour(120)
                        assertEquals(what, listOf(Sfx.WORD_HINT), feedback.sounds)
                    }
                    random.nextInt(4) == 0 -> {
                        fx.show(density, game, juice) { assertEquals(WordSwipe.MISS, miss(4)) }
                        fx.tour(120)
                        assertEquals(what, listOf(Sfx.WORD_INVALID), feedback.sounds)
                    }
                    else -> {
                        val wave = game.wave
                        fx.show(density, game, juice) { find(open().random(random), random.nextBoolean()) }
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

    @Test fun theCurtainComesAndGoesInSilence() {
        for (juice in JuiceLevel.entries) for (density in WordFxDensity.entries) {
            val what = "$juice $density"
            val shown = juice == JuiceLevel.ARCADE && density != WordFxDensity.OFF
            val fx = WordFxController(feedback)
            feedback.sounds.clear()
            fx.arrive(density, juice)
            assertEquals(what, shown, fx.durationMs > 0f)
            if (shown) assertTrue("$what: ${fx.durationMs} ms", fx.durationMs in 200f..560f)
            if (shown) fx.tour()
            fx.assertAtRest(what)
            // A finger on the page puts every letter in its place at once.
            fx.arrive(density, juice)
            fx.land()
            fx.assertAtRest(what)
            fx.bow(density, juice)
            assertEquals(what, shown, fx.durationMs > 0f)
            if (shown) fx.tour()
            fx.assertAtRest(what)
            assertEquals(what, emptyList<Sfx>(), feedback.sounds)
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

    /** The [juice] of one bright find: how long its pill springs, and the most light it threw. */
    private fun feel(density: WordFxDensity, juice: JuiceLevel): Triple<Float, Int, Int> {
        val (_, game) = brightest(density)
        val fx = WordFxController(feedback)
        fx.capture(game)
        assertEquals(WordSwipe.FOUND, game.find(game.open().first()))
        fx.play(density, game.events, juiciness = juice)
        var pill = 0f
        var scraps = 0
        val shards = fx.tour(120) {
            pill = maxOf(pill, fx.pillMs)
            scraps = maxOf(scraps, (0 until fx.shards.count).count { !fx.shards.twinkle[it] })
        }.shards
        fx.assertAtRest()
        return Triple(pill, shards, scraps)
    }

    @Test fun eachJuiceSpringsLongerAndThrowsMore() {
        for (density in listOf(WordFxDensity.RICH, WordFxDensity.HYPER)) {
            val (calm, lively, juicy) = JuiceLevel.entries.map { feel(density, it) }
            println("WORD-JUICE $density $calm $lively $juicy")
            assertTrue("$density", calm.first < lively.first && lively.first < juicy.first)
            assertTrue("$density", calm.second < lively.second && lively.second < juicy.second)
            assertEquals("no paper for CALM", 0, calm.third)
            assertTrue("$density", lively.third in 1..8 && juicy.third > lively.third * 2)
            assertTrue("never in the way of the next word", juicy.first < 700f)
        }
        assertEquals("a subtle board throws no paper at any juice", 0, JuiceLevel.entries.sumOf { feel(WordFxDensity.SUBTLE, it).third })
        for (juice in JuiceLevel.entries) assertEquals("$juice", Triple(0f, 0, 0), feel(WordFxDensity.OFF, juice))
    }

    @Test fun springsSwingAsOftenAsTheirJuiceSays() {
        val (calm, lively, juicy) = WordFxController.juices
        for (j in WordFxController.juices) assertEquals("still at both ends", 0f, j.swing(0f) + j.swing(1f))
        assertEquals("CALM is a highlight and nothing else", 0f, calm.pop + calm.hop + calm.snap + calm.halo)
        val pops = listOf(lively, juicy).map { j -> 1 + j.pop * (0..100).maxOf { j.swing(it / 100f) } }
        assertTrue("$pops", pops[0] in 1.08f..1.14f && pops[1] in 1.18f..1.28f)
        assertTrue("LIVELY goes out once", (1..99).all { lively.swing(it / 100f) > 0f })
        assertTrue("JUICY comes back past the middle", (1..99).any { juicy.swing(it / 100f) < -.1f })
    }

    @Test fun aNewBestIsCheeredOnceWhenThePillShuts() {
        for (density in WordFxDensity.entries) for (last in listOf(false, true)) {
            val what = "$density, last $last"
            val game = WordEngine(wordInfo(WordMode.CLASSIC, WordCategory.NATURE, 8))
            if (last) while (game.open().size > 1) game.find(game.open().first())
            val fx = WordFxController(feedback)
            fx.capture(game)
            assertEquals(WordSwipe.FOUND, game.find(game.open().first()))
            assertEquals(what, last, game.isOver)
            feedback.sounds.clear()
            var at = -1f
            fx.play(density, game.events, record = 4_321)
            if (density == WordFxDensity.OFF) assertEquals("$what: at once", 1, feedback.sounds.count { it == Sfx.NEW_BEST })
            fx.tour {
                if (at < 0f && Sfx.NEW_BEST in feedback.sounds) at = fx.clockMs
                fx.cheer?.let { assertEquals("NEW BEST!" to "4,321", it.title to it.detail) }
            }
            assertEquals(what, 1, feedback.sounds.count { it == Sfx.NEW_BEST })
            if (density != WordFxDensity.OFF) assertTrue("$what: $at", at >= WordFxController.tiers[density.ordinal].lock)
            fx.assertAtRest(what)
        }
    }

    @Test fun theCheerSurvivesAQuickNextWord() {
        val game = WordEngine(wordInfo(WordMode.CLASSIC, WordCategory.NATURE, 8))
        val fx = WordFxController(feedback)
        feedback.sounds.clear()
        fun find(record: Long) {
            fx.capture(game)
            assertEquals(WordSwipe.FOUND, game.find(game.open().first()))
            fx.play(WordFxDensity.RICH, game.events, record = record)
        }
        find(700)
        // The next word comes before the pill has even shut, and the one after that under the banner.
        assertNull(fx.cheer)
        find(0)
        assertEquals(0, feedback.sounds.count { it == Sfx.NEW_BEST })
        var third = false
        playOut(each = {
            if (!third && fx.cheer != null) {
                third = true
                find(0)
                assertEquals("NEW BEST!", fx.cheer!!.title)
                assertTrue(fx.durationMs >= fx.cheer!!.let { it.atMs + it.lifeMs })
            }
        }) { fx.run() }
        assertTrue(third)
        playOut { fx.run() }
        fx.assertAtRest()
        assertEquals(1, feedback.sounds.count { it == Sfx.NEW_BEST })
    }

    @Test fun aHintIsOneShortGlintAndThenNothing() {
        val grid = WordEngine(wordInfo(WordMode.CLASSIC, WordCategory.NATURE, 8)).puzzle.grid
        for (density in WordFxDensity.entries) for (juice in JuiceLevel.entries) {
            val fx = WordFxController(feedback)
            feedback.sounds.clear()
            fx.hint(density, grid, 34, juice)
            assertTrue("the letters stay where they are", fx.settled)
            assertEquals(-1f, fx.pillMs)
            val frames = playOut { fx.run() }
            assertTrue("$density $juice: $frames frames", frames in 57..60)
            assertEquals("it is a picture, not a noise", emptyList<Sfx>(), feedback.sounds)
            fx.assertAtRest("$density $juice")
        }
    }
}
