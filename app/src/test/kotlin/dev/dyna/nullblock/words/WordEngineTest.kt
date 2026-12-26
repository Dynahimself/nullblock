package dev.dyna.nullblock.words

import com.sun.management.ThreadMXBean
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.engine.DailySeed
import dev.dyna.nullblock.engine.GameMode
import java.lang.management.ManagementFactory
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class WordEngineTest {
    private val endless = WordMode.entries.filter { it.endless }

    // Geometry

    @Test fun directionsCoverTheCompass() {
        assertEquals(listOf("E", "W", "S", "N", "SE", "NW", "SW", "NE"), WordDirection.entries.map { it.name })
        assertEquals(8, WordDirection.entries.map { it.dr to it.dc }.toSet().size)
        for (d in WordDirection.entries) {
            assertEquals(-d.dr to -d.dc, d.opposite.dr to d.opposite.dc)
            assertEquals(d.axis, d.opposite.axis)
            assertEquals(1, listOf(d.isHorizontal, d.isVertical, d.isDiagonal).count { it })
            assertNotEquals("one of each pair reads backwards", d.isReverse, d.opposite.isReverse)
        }
        assertEquals("W N NW SW", WordDirection.entries.filter { it.isReverse }.joinToString(" "))
        assertEquals(4, WordDirection.entries.map { it.axis }.toSet().size)
    }

    @Test fun linesResolveBetweenEveryPairOfCells() {
        for (mode in listOf(WordMode.CLASSIC, WordMode.BLITZ)) {
            val puzzle = WordRng(3, mode, WordCategory.COSMOS).next()
            val grid = puzzle.grid
            val runs = WordReference(puzzle).runs()
            for (from in grid.letters.indices) for (to in grid.letters.indices) {
                val path = grid.resolveLine(from, to)
                val expected = runs[from to to]
                assertEquals(expected != null, path.exists)
                if (expected == null) continue
                assertEquals(expected, path.cells().toList())
                assertEquals(listOf(from, to, expected.size), listOf(path.start, path.end, path.length))
                assertEquals(expected.map { grid.letter(it) }.joinToString(""), grid.read(path))
                assertTrue(expected.all { it in path })
                assertEquals(expected.size, grid.letters.indices.count { it in path })
                assertEquals(path.direction.opposite, grid.resolveLine(to, from).direction)
            }
            for (bad in listOf(-1 to 3, 3 to -1, 0 to grid.letters.length, grid.letters.length to 0)) {
                assertFalse(grid.resolveLine(bad.first, bad.second).exists)
            }
            assertEquals(0, WordPath.NONE.cells().size)
        }
    }

    // The deal

    @Test fun moreThanFiveHundredPuzzlesKeepEveryPromise() {
        var puzzles = 0
        var crossings = 0
        val directions = IntArray(8)
        val seen = mutableListOf<Set<WordDirection>>()
        for (mode in WordMode.entries) for (category in WordCategory.entries) for (seed in 0L until 15) {
            val info = wordInfo(mode, category, seed)
            val rng = WordRng(info.seed, mode, info.category)
            repeat(if (mode.endless) 3 else 1) {
                val puzzle = rng.next()
                checkPuzzle(puzzle, mode, category)
                puzzles++
                crossings += puzzle.crossings
                for (word in puzzle.words) directions[word.direction.ordinal]++
                seen += puzzle.words.map { it.direction }.toSet()
            }
        }
        println("WORDS $puzzles puzzles checked, ${"%.2f".format(crossings.toDouble() / puzzles)} crossings each, " +
            "directions ${WordDirection.entries.zip(directions.toList())}")
        assertTrue("$puzzles", puzzles >= 500)
        assertTrue("words really cross", crossings >= 4 * puzzles)
        assertTrue("every puzzle uses at least seven directions", seen.all { it.size >= 7 })
        assertTrue("and nearly every one all eight", seen.count { it.size == 8 } >= seen.size * 97 / 100)
        val even = directions.sum() / 8.0
        assertTrue(directions.toList().toString(), directions.all { it in (even * .9).toInt()..(even * 1.1).toInt() })
    }

    /** What a swipe means must be exactly what the letters under it say. */
    @Test fun aSwipeCountsExactlyWhenItSpellsATarget() {
        for (mode in WordMode.entries) for (seed in 0L until 4) {
            val puzzle = WordEngine(wordInfo(mode, WordCategory.entries[seed.toInt()], seed)).puzzle
            val targets = puzzle.words.map { it.text }
            for ((ends, cells) in WordReference(puzzle).runs()) {
                val text = cells.map { puzzle.grid.letter(it) }.joinToString("")
                val expected = targets.indexOfFirst { it == text || it == text.reversed() }
                assertEquals(text, expected, puzzle.indexOf(ends.first, ends.second))
            }
        }
    }

    @Test fun theSameSeedDealsTheSamePuzzleEverywhere() {
        fun look(p: WordPuzzle) = listOf(p.grid.letters, p.words.toString(), p.bonusCells.toString())
        for (mode in WordMode.entries) for (category in WordCategory.entries) for (seed in listOf(0L, -1L, Long.MIN_VALUE, 77L)) {
            val info = wordInfo(mode, category, seed and 1023)
            assertEquals(look(WordEngine(info).puzzle), look(WordEngine(info.copy(runId = "again", startedAtMs = 5)).puzzle))
        }
        // Mode, category and seed each change the deal.
        val boards = WordMode.entries.filter { it != WordMode.DAILY }.flatMap { mode ->
            WordCategory.entries.flatMap { category -> (0L..4).map { WordEngine(WordRunInfo(mode, it, category)).puzzle.grid.letters } }
        }
        assertEquals(boards.size, boards.toSet().size)
        // One shared seed code, three games, no shared stream.
        val salts = WordMode.entries.flatMap { m -> WordCategory.entries.map { m.salt or (it.ordinal + 1L shl 56) } } +
            GameMode.entries.map { it.salt } + CrystalMode.entries.map { it.salt }
        assertEquals(salts.size, salts.toSet().size)
    }

    @Test fun ruleset1ReferenceBoards() {
        // Frozen. A change here breaks every shared seed, daily board and saved replay.
        val boards = listOf(WordRunInfo(WordMode.CLASSIC, 0, WordCategory.SYSTEMS), WordRunInfo.daily(LocalDate.of(2026, 12, 25)),
            WordRunInfo(WordMode.ZEN, -1, WordCategory.MIXED), WordRunInfo(WordMode.BLITZ, 42, WordCategory.ARCANA),
            WordRunInfo(WordMode.CIPHER, 42, WordCategory.EVERYDAY)).map { info ->
            val puzzle = WordEngine(info).puzzle
            println("WORDS ${info.mode} ${info.category} ${info.seedCode}\n${puzzle.grid}")
            for (word in puzzle.words) println("  $word: ${word.clue}")
            println("  runes ${puzzle.bonusCells}")
            java.util.zip.CRC32().apply { update((puzzle.grid.letters + puzzle.words + puzzle.bonusCells).toByteArray()) }.value
        }
        println("WORDS reference $boards")
        assertEquals(REFERENCE, boards)
    }

    @Test fun everyoneGetsTheSameDaily() {
        val monday = LocalDate.of(2026, 12, 21)
        assertEquals(DayOfWeek.MONDAY, monday.dayOfWeek)
        for (n in 0L until 400) {
            val date = monday.plusDays(n)
            val info = WordRunInfo.daily(date)
            assertEquals(WordCategory.entries[(n % 7).toInt()], info.category)
            assertEquals(DailySeed.forDate(date.year, date.monthValue, date.dayOfMonth), info.seed)
        }
        val a = WordEngine(WordRunInfo.daily(monday)).puzzle
        val b = WordEngine(WordRunInfo.daily(monday)).puzzle
        assertEquals(a.grid.letters, b.grid.letters)
        assertNotEquals(a.grid.letters, WordEngine(WordRunInfo.daily(monday.plusDays(7))).puzzle.grid.letters)
        val daily = WordRunInfo.daily(monday)
        for (broken in listOf<() -> WordRunInfo>({ daily.copy(category = WordCategory.MIXED) }, { daily.copy(seed = 1) },
            { daily.copy(dailyDate = null) }, { daily.copy(mode = WordMode.CLASSIC) }, { daily.copy(runId = " ") })) {
            assertThrows(IllegalArgumentException::class.java) { broken() }
        }
    }

    @Test fun endlessRunsUseUpACategoryBeforeRepeatingAWord() {
        for (mode in endless) for (category in WordCategory.entries) {
            val rng = WordRng(5, mode, category)
            val seen = mutableMapOf<WordTier, MutableSet<String>>()
            val waves = 40
            repeat(waves) { wave ->
                for ((tier, words) in rng.next().words.groupBy { WordTier.of(it.text.length) }) {
                    val met = seen.getOrPut(tier) { mutableSetOf() }
                    val fresh = words.count { met.add(it.text) }
                    // A theme holds at least 30 words a tier. Clashes may strand a few of them.
                    if ((wave + 1) * words.size <= 24) assertEquals("$mode $category wave $wave $tier", words.size, fresh)
                }
            }
            if (category != WordCategory.MIXED) {
                val pool = WordDictionary.words(category).filter { it.text.length <= mode.size }
                val never = pool.map { it.text }.toSet() - seen.values.flatten().toSet()
                assertTrue("$mode $category never dealt $never", never.size <= pool.size / 10)
            }
        }
    }

    /** The heart of the fairness claim: nothing the player does can change what is dealt next. */
    @Test fun theDealIgnoresThePlayer() {
        for (mode in endless) {
            val runs = List(4) { player ->
                val game = WordEngine(WordRunInfo(mode, 9, WordCategory.NATURE))
                val random = Random(player)
                val boards = mutableListOf(game.puzzle.grid.letters)
                while (!game.isOver && game.wave < 6) {
                    game.advanceActiveTime(player * 700L)
                    repeat(player) { game.miss() }
                    val wave = game.wave
                    assertEquals(WordSwipe.FOUND, game.find(game.open().random(random), player % 2 == 0))
                    if (game.wave != wave) boards += game.puzzle.grid.letters
                }
                boards
            }
            for (boards in runs) assertEquals(runs[0], boards)
        }
    }

    /** A letter that only a target could explain would give it away. */
    @Test fun rareLettersAlsoTurnUpInTheFiller() {
        val real = IntArray(26)
        val filler = IntArray(26)
        for (seed in 0L until 700) {
            val puzzle = WordRng(seed, WordMode.entries[(seed % 5).toInt()], WordCategory.entries[(seed % 7).toInt()]).next()
            val onWords = puzzle.wordCells.toSet()
            for (cell in puzzle.grid.letters.indices) (if (cell in onWords) real else filler)[puzzle.grid.letter(cell) - 'A']++
            for (letter in "QZXJ") if (puzzle.words.any { letter in it.text }) {
                assertTrue("$letter\n${puzzle.grid}", puzzle.grid.letters.indices.any { it !in onWords && puzzle.grid.letter(it) == letter })
            }
        }
        // Per letter, how much likelier it is to stand on a word than in the filler.
        val lean = ('A'..'Z').associateWith { real[it - 'A'].toDouble() / real.sum() / (filler[it - 'A'].toDouble() / filler.sum()) }
        println("WORDS ${filler.sum()} filler cells, word to filler lean ${lean.mapValues { "%.1f".format(it.value) }}")
        assertTrue(lean.toString(), lean.values.all { it in .3..3.0 })
    }

    // Rules

    @Test fun everyAwardIsWholeAndCapped() {
        assertEquals(4, WordFairnessSpec.multiplierQuarters(1, 60_000))
        assertEquals(10, WordFairnessSpec.multiplierQuarters(50, 0))
        for (streak in 1..9) for (ms in listOf(0L, 5_000, 5_001, 10_000, 10_001, 20_000, 20_001, Long.MAX_VALUE)) {
            val quarters = WordFairnessSpec.multiplierQuarters(streak, ms)
            val speed = listOf(20_000L, 10_000L, 5_000L).count { ms <= it }
            assertEquals(4 + minOf(streak - 1, 3) + speed, quarters)
            for (length in 4..10) for (bonus in listOf(false, true)) for (mode in WordMode.entries) {
                val exact = 40.0 * length * quarters / 4 * (if (bonus) 2 else 1) * if (mode == WordMode.BLITZ) 1.5 else 1.0
                assertEquals(exact, WordFairnessSpec.points(length, quarters, bonus, mode).toDouble(), .0)
            }
        }
        assertEquals(listOf(4L, 5L, 6L, 7L, 8L, 8L, 8L), (4..10).map { WordFairnessSpec.timeBonusMs(it) / 1000 })
    }

    @Test fun classicCountsStreaksSpeedAndHonestMistakes() {
        for (info in listOf(WordRunInfo(WordMode.CLASSIC, 4, WordCategory.COSMOS), WordRunInfo.daily(LocalDate.of(2026, 12, 25)))) {
            val game = WordEngine(info)
            assertEquals(listOf(0, 1, 0), listOf(game.words, game.wave, game.streak))
            assertEquals(0L, game.score)
            game.advanceActiveTime(3_000)
            assertEquals(WordSwipe.FOUND, game.find(0))
            val first = game.puzzle.words[0]
            assertEquals(40L * first.text.length * 7 / 4, game.score)
            assertEquals(listOf(true, false), listOf(game.isFound(0), game.isFound(1)))
            assertFalse(game.lastFind.reversed)
            game.advanceActiveTime(30_000)
            assertEquals("backwards counts the same", WordSwipe.FOUND, game.find(1, backwards = true))
            assertTrue(game.lastFind.reversed)
            assertEquals(5, game.lastFind.multiplierQuarters)
            assertEquals(30_000L, game.lastFind.findMs)

            val before = WordSnapshotCodec.encode(game.snapshot())
            val events = game.events
            for (backwards in listOf(false, true)) assertEquals(WordSwipe.REPEAT, game.find(0, backwards))
            assertEquals("too short", WordSwipe.IGNORED, game.swipe(0, 1))
            assertEquals("a tap", WordSwipe.IGNORED, game.swipe(5, 5))
            assertEquals("crooked", WordSwipe.IGNORED, game.swipe(0, 12))
            assertEquals("off the board", WordSwipe.IGNORED, game.swipe(-1, 400))
            assertEquals(before, WordSnapshotCodec.encode(game.snapshot()))
            assertSame(events, game.events)

            assertEquals(2, game.streak)
            repeat(2) { assertEquals(WordSwipe.MISS, game.miss(4)) }
            assertEquals(listOf(0, 2, 2), listOf(game.streak, game.falseSwipes, game.words))
            // Part of a word, or a word with a tail, is a mistake too.
            val long = game.puzzle.words[2].path
            assertEquals(WordSwipe.MISS, game.swipe(long.start, long[long.length - 2]))
            assertEquals(3, game.falseSwipes)
            assertFalse(game.isFound(2))
            game.advanceActiveTime(12_000)
            assertEquals(WordSwipe.FOUND, game.find(2))
            assertEquals(listOf(5, 3, 1), listOf(game.lastFind.multiplierQuarters, game.lastFind.misses, game.streak))
            while (!game.isOver) {
                game.advanceActiveTime(1_000)
                assertEquals(WordSwipe.FOUND, game.find(game.open().last()))
            }
            assertEquals(10, game.lastFind.multiplierQuarters)
            assertEquals(0, game.lastFind.misses)
            assertEquals(WordEndReason.ALL_FOUND, game.endReason)
            assertEquals(WordEndReason.ALL_FOUND, game.forfeit())
            val totals = game.snapshot().totals
            assertEquals(WordTotals(10, 1, 3, 0, 0, 8, game.score, 52_000), totals)
            assertEquals(10 * 60_000.0 / 52_000, totals.wordsPerMinute, 1e-9)
            assertEquals(1000.0 / 13, totals.accuracy, 1e-9)
            game.advanceActiveTime(500)
            assertEquals("the clock stops with the run", 52_000L, game.activePlayMs)
            assertEquals(WordSwipe.IGNORED, game.miss())
            assertEquals("colours wrap after eight", (0..9).map { it % 8 }, game.snapshot().found.map(game::slot))
        }
        assertEquals(0.0, WordTotals().accuracy, .0)
        assertEquals(0.0, WordTotals().wordsPerMinute, .0)
    }

    @Test fun zenNeverPunishesAndNeverEnds() {
        val game = WordEngine(WordRunInfo(WordMode.ZEN, 6, WordCategory.PHILOSOPHY))
        var letters = 0
        repeat(35) { n ->
            repeat(n % 3) { assertEquals(WordSwipe.MISS, game.miss()) }
            game.advanceActiveTime(if (n % 2 == 0) 100 else 90_000)
            val index = game.open().first()
            letters += game.puzzle.words[index].text.length
            assertEquals(WordSwipe.FOUND, game.find(index))
            assertEquals("flat rate, however slow or clumsy", 40L * letters, game.score)
            assertEquals(0, game.streak)
        }
        assertEquals(listOf(4, 35, 5), listOf(game.wave, game.words, game.foundCount))
        val totals = game.snapshot().totals
        assertEquals(listOf(3, 0, (0 until 35).sumOf { it % 3 }), listOf(totals.waves, totals.maxStreak, totals.falseSwipes))
        assertFalse(game.isOver)
        assertEquals(0L, game.blitzRemainingMs)
        assertEquals(WordEndReason.FORFEIT, game.forfeit())
        assertEquals("the board stays for the post-mortem", 5, game.foundCount)
        assertEquals(WordSwipe.IGNORED, game.find(game.open().first()))
    }

    @Test fun blitzRunsOnFoundWords() {
        val game = WordEngine(WordRunInfo(WordMode.BLITZ, 8, WordCategory.SYSTEMS))
        assertEquals(90_000L, game.blitzRemainingMs)
        assertEquals(WordSwipe.FOUND, game.find(0))
        assertEquals("a full bank takes nothing", 0L, game.lastFind.timeBonusMs)
        assertEquals(90_000L, game.blitzRemainingMs)
        assertEquals(40L * game.puzzle.words[0].text.length * 7 / 4 * 3 / 2, game.score)
        game.advanceActiveTime(3_000)
        assertEquals(WordSwipe.FOUND, game.find(1))
        assertEquals("only what fits", 3_000L, game.lastFind.timeBonusMs)
        assertEquals(90_000L, game.blitzRemainingMs)
        assertEquals(WordSwipe.MISS, game.miss())
        assertEquals("a miss costs no time", 90_000L, game.blitzRemainingMs)
        game.advanceActiveTime(60_000)
        while (game.foundCount < 7) {
            val left = game.blitzRemainingMs
            val word = game.puzzle.words[game.open().first()]
            game.find(game.open().first())
            assertEquals(minOf(word.text.length, 8) * 1000L, game.blitzRemainingMs - left)
        }
        val solved = game.puzzle
        val left = game.blitzRemainingMs
        val last = solved.words[game.open().single()]
        assertEquals(WordSwipe.FOUND, game.find(game.open().single()))
        val bonus = last.text.length * 1000L + 12_000
        assertEquals(left + bonus, game.blitzRemainingMs)
        assertEquals(bonus, game.lastFind.timeBonusMs)
        assertEquals(listOf(2, 0, 8), listOf(game.wave, game.foundCount, game.words))
        assertEquals("the find belongs to the wave it closed", 1, game.lastFind.wave)
        assertNotEquals(solved.grid.letters, game.puzzle.grid.letters)
        assertTrue((0 until 8).none(game::isFound))
        val cleared = game.events.last() as WordFxEvent.WaveCleared
        assertSame(solved, cleared.solved)
        assertEquals(listOf(1L, 12_000L), listOf(cleared.wave.toLong(), cleared.timeBonusMs))

        // Wave bonus against the cap: the word is banked first.
        repeat(7) { game.find(game.open().first()) }
        game.advanceActiveTime(game.blitzRemainingMs - 85_000)
        val closing = game.puzzle.words[game.open().single()].text.length * 1000L
        game.find(game.open().single())
        assertEquals(90_000L, game.blitzRemainingMs)
        assertEquals(5_000L, game.lastFind.timeBonusMs)
        assertEquals((5_000 - closing).coerceAtLeast(0), (game.events.last() as WordFxEvent.WaveCleared).timeBonusMs)

        val played = game.activePlayMs
        game.advanceActiveTime(89_999)
        assertFalse(game.isOver)
        game.advanceActiveTime(5_000)
        assertEquals(WordEndReason.TIME_UP, game.endReason)
        assertEquals("time past zero was not played", played + 90_000, game.activePlayMs)
        assertEquals(WordSwipe.IGNORED, game.find(0))
        assertEquals(WordEndReason.TIME_UP, game.forfeit())
        assertEquals(WordEndReason.FORFEIT, WordEngine(WordRunInfo(WordMode.BLITZ, 1)).forfeit())
    }

    // Cipher

    private fun cipher(charge: Int = 0, seed: Long = 11) =
        WordEngine.restore(WordEngine(WordRunInfo(WordMode.CIPHER, seed, WordCategory.COSMOS)).snapshot().copy(charge = charge))

    @Test fun cipherShowsCluesUntilAWordIsFoundOrBought() {
        val game = cipher(100)
        assertTrue((0..9).none(game::isNamed))
        game.find(3)
        assertEquals(listOf(3), (0..9).filter(game::isNamed))
        assertTrue(game.use(WordAbility.HINT_FIRST, 0))
        assertFalse("a first cell names nothing", game.isNamed(0))
        assertTrue(game.use(WordAbility.HINT_LETTER, 0))
        assertTrue(game.isNamed(0))
        assertTrue(WordEngine(WordRunInfo(WordMode.CLASSIC, 1)).let { g -> (0..9).all(g::isNamed) })
    }

    @Test fun runesDoubleOnceAndChargeMore() {
        var single = 0
        var several = 0
        for (seed in 0L until 40) {
            val game = cipher(seed = seed)
            for (index in 0..9) {
                game.advanceActiveTime(30_000)
                val word = game.puzzle.words[index]
                val runes = word.path.cells().count(game.puzzle::isBonus)
                val charge = game.charge
                val hit = game.snapshot().totals.bonusCells
                game.find(index)
                val streak = minOf(index, 3)
                assertEquals(40L * word.text.length * (4 + streak) / 4 * if (runes > 0) 2 else 1, game.lastFind.points)
                assertEquals(minOf(100, charge + 8 + 2 * streak + 10 * runes), game.charge)
                assertEquals(game.charge - charge, game.lastFind.chargeGain)
                assertEquals(runes, game.lastFind.bonusCells)
                assertEquals(hit + runes, game.snapshot().totals.bonusCells)
                val events = game.events.filterIsInstance<WordFxEvent.BonusCellHit>()
                assertEquals(word.path.cells().filter(game.puzzle::isBonus), events.map { it.cell })
                assertTrue(events.all { word.path[it.letter] == it.cell })
                if (runes == 1) single++ else if (runes > 1) several++
            }
            assertEquals(WordEndReason.ALL_FOUND, game.endReason)
        }
        assertTrue("$single and $several", single > 40 && several > 0)
    }

    @Test fun surgeRevealsButNeverSolves() {
        for (ability in WordAbility.entries) {
            val poor = cipher(ability.cost - 1)
            val before = WordSnapshotCodec.encode(poor.snapshot())
            assertFalse(poor.affords(ability) || poor.use(ability) || poor.use(ability, 2))
            assertEquals(before, WordSnapshotCodec.encode(poor.snapshot()))

            val game = cipher(ability.cost)
            assertTrue(game.use(ability, 4))
            assertEquals(0, game.charge)
            assertEquals(ability.level, game.reveal(4))
            assertEquals("still to be swiped", listOf(0, 0), listOf(game.words, game.foundCount))
            assertEquals(0L, game.score)
            assertFalse(game.isFound(4))
            assertEquals(listOf(ability), game.snapshot().pendingAbilities)
            val event = game.events.single() as WordFxEvent.AbilityUsed
            val path = game.puzzle.words[4].path
            assertEquals(path.cells().take(listOf(1, 2, path.length)[ability.ordinal]), event.cells)
            assertEquals(listOf(4, ability, game.puzzle.words[4]), listOf(event.index, event.ability, event.word))

            // An aided find pays its letters, keeps the streak where it was and earns no charge.
            game.find(0)
            assertEquals(listOf(ability), game.lastFind.abilities)
            assertFalse("the ability was spent on another word", game.lastFind.assisted)
            val charge = game.charge
            assertEquals(1, game.streak)
            game.find(4)
            assertTrue(game.lastFind.assisted)
            assertTrue(game.lastFind.abilities.isEmpty())
            val rune = game.lastFind.bonusCells > 0
            assertEquals(40L * path.length * if (rune) 2 else 1, game.lastFind.points)
            assertEquals(listOf(1, charge, 0), listOf(game.streak, game.charge, game.lastFind.chargeGain))
            assertEquals(1, game.snapshot().totals.hints)
        }
    }

    @Test fun surgeNeverSellsNothing() {
        val game = cipher(100)
        assertTrue(game.use(WordAbility.SOLAR_SWEEP, 1))
        fun refill() = WordEngine.restore(game.snapshot().copy(charge = 100))
        for (ability in WordAbility.entries) assertFalse("already shown", refill().use(ability, 1))
        for (index in listOf(-1, 10, 99)) assertFalse(refill().use(WordAbility.HINT_FIRST, index))
        val next = refill()
        next.find(0)
        assertFalse("already found", next.use(WordAbility.HINT_FIRST, 0))
        assertTrue(next.use(WordAbility.HINT_FIRST))
        assertEquals("the first in the bank that gains from it", listOf(0, 3, 1), listOf(next.reveal(0), next.reveal(1), next.reveal(2)))
        // Only finds that are already fully shown are left: no ability can add to them.
        val shown = WordEngine.restore(game.snapshot().copy(charge = 100, reveals = List(10) { 3 }))
        for (ability in WordAbility.entries) assertFalse(shown.use(ability))
        assertEquals(100, shown.charge)
        for (mode in WordMode.entries - WordMode.CIPHER) {
            val other = WordEngine(wordInfo(mode, WordCategory.MIXED, 2))
            assertTrue(WordAbility.entries.none { other.affords(it) || other.use(it) })
            other.find(0)
            assertEquals(0, other.charge)
        }
        val done = cipher(100).apply { forfeit() }
        assertFalse(done.affords(WordAbility.HINT_FIRST) || done.use(WordAbility.HINT_FIRST))
        val full = cipher(99)
        full.find(0)
        assertEquals(listOf(100, 1), listOf(full.charge, full.lastFind.chargeGain))
    }

    // Choreography

    @Test fun eventsTellTheWholeStoryAndOutliveIt() {
        for (mode in WordMode.entries) {
            val game = WordEngine(wordInfo(mode, WordCategory.MIXED, 3))
            assertTrue(game.events.isEmpty())
            val kept = mutableListOf<Pair<List<WordFxEvent>, String>>()
            fun tell(events: List<WordFxEvent>) = events.joinToString { e ->
                when (e) {
                    is WordFxEvent.WordFound -> "${e.word} ${e.index} ${e.path.cells().toList()} ${e.slot} ${e.points} ${e.multiplierQuarters} ${e.streak} ${e.timeBonusMs}"
                    is WordFxEvent.BonusCellHit -> "${e.cell} ${e.letter}"
                    is WordFxEvent.WordInvalid -> "${e.path.cells().toList()} ${e.lostStreak}"
                    is WordFxEvent.WaveCleared -> "${e.wave} ${e.solved.grid.letters} ${e.timeBonusMs}"
                    is WordFxEvent.AbilityUsed -> "${e.ability} ${e.index} ${e.cells}"
                    is WordFxEvent.AllFound -> e.puzzle.grid.letters
                }
            }
            while (!game.isOver && game.words < 2 * mode.wordCount) {
                val puzzle = game.puzzle
                val streak = game.streak
                if (game.words % 4 == 3) {
                    game.miss()
                    val miss = game.events.single() as WordFxEvent.WordInvalid
                    assertEquals(streak, miss.lostStreak)
                    kept += game.events to tell(game.events)
                }
                val index = game.open().last()
                val order = game.foundCount
                game.advanceActiveTime(2_000)
                game.find(index, backwards = true)
                val events = game.events
                kept += events to tell(events)
                val found = events.first() as WordFxEvent.WordFound
                assertSame(puzzle.words[index], found.word)
                assertEquals(listOf(found.word.path.end, found.word.path.start), listOf(found.path.start, found.path.end))
                assertEquals(listOf(order % 8, game.lastFind.multiplierQuarters, game.streak), listOf(found.slot, found.multiplierQuarters, found.streak))
                assertEquals(game.lastFind.points, found.points)
                assertEquals(game.lastFind.timeBonusMs, found.timeBonusMs + events.filterIsInstance<WordFxEvent.WaveCleared>().sumOf { it.timeBonusMs })
                val closing = order == mode.wordCount - 1
                assertEquals(closing && mode.endless, events.last() is WordFxEvent.WaveCleared)
                assertEquals(closing && !mode.endless, events.last() is WordFxEvent.AllFound)
                assertSame(events, game.events)
            }
            for ((events, story) in kept) assertEquals(story, tell(events))
        }
    }

    // Persistence

    @Test fun snapshotsResumeBitForBit() {
        for (mode in WordMode.entries) for (category in WordCategory.entries) {
            val game = WordEngine(wordInfo(mode, category, 21))
            val random = Random(category.ordinal)
            var steps = 0
            while (!game.isOver && steps++ < 30) {
                val json = WordSnapshotCodec.encode(game.snapshot())
                val restored = WordEngine.restore(WordSnapshotCodec.decode(json))
                assertEquals(json, WordSnapshotCodec.encode(restored.snapshot()))
                // The copy plays on exactly like the original, through later waves as well.
                val choice = random.nextLong()
                assertEquals(step(game, Random(choice)), step(restored, Random(choice)))
                assertEquals(WordSnapshotCodec.encode(game.snapshot()), WordSnapshotCodec.encode(restored.snapshot()))
                with(game.lastFind) {
                    assertEquals(listOf(points, findMs, misses, assisted, chargeGain, timeBonusMs, abilities, wave),
                        with(restored.lastFind) { listOf(points, findMs, misses, assisted, chargeGain, timeBonusMs, abilities, wave) })
                }
                assertEquals(game.endReason, restored.endReason)
            }
            assertTrue(steps > 5)
            val open = WordEngine(wordInfo(mode, category, 21)).apply { find(0); forfeit() }
            assertEquals(WordEndReason.FORFEIT, WordEngine.restore(WordSnapshotCodec.decode(WordSnapshotCodec.encode(open.snapshot()))).endReason)
        }
    }

    @Test fun damagedSnapshotsAreRejected() {
        val game = WordEngine(WordRunInfo(WordMode.CIPHER, 5, WordCategory.ARCANA))
        repeat(3) { game.find(it) }
        val state = game.snapshot()
        fun rejects(why: String, change: (WordSnapshot) -> WordSnapshot) {
            assertThrows(why, IllegalArgumentException::class.java) { WordEngine.restore(change(state)) }
        }
        assertEquals(WordSnapshotCodec.encode(state), WordSnapshotCodec.encode(WordEngine.restore(state).snapshot()))
        rejects("found twice") { it.copy(found = listOf(0, 0, 1)) }
        rejects("found nowhere") { it.copy(found = listOf(0, 1, 10)) }
        rejects("count") { it.copy(found = listOf(0, 1)) }
        rejects("reveal") { it.copy(reveals = List(10) { 4 }) }
        rejects("directions") { it.copy(directionCounts = List(8) { 0 }) }
        rejects("lengths") { it.copy(lengthCounts = List(6) { 0 }) }
        rejects("charge") { it.copy(charge = 101) }
        rejects("streak") { it.copy(streak = 4) }
        rejects("clock outside BLITZ") { it.copy(blitzRemainingMs = 1) }
        rejects("find in the future") { it.copy(lastFindAtMs = 1) }
        rejects("misses") { it.copy(missesSinceFind = 1) }
        rejects("wave") { it.copy(rng = it.rng.copy(wave = 2)) }
        rejects("used") { it.copy(rng = it.rng.copy(used = listOf(1))) }
        rejects("other mode") { it.copy(info = it.info.copy(mode = WordMode.CLASSIC)) }
        rejects("other board") { it.copy(info = it.info.copy(mode = WordMode.BLITZ)) }
        rejects("a word without a category of its own") {
            val words = it.puzzle.words.mapIndexed { i, w -> if (i == 4) PlacedWord(w.text, WordCategory.MIXED, w.clue, w.path) else w }
            it.copy(puzzle = WordPuzzle(it.puzzle.grid, words, it.puzzle.bonusCells))
        }
        val json = WordSnapshotCodec.encode(state)
        val letters = state.puzzle.grid.letters
        for ((from, to) in listOf("\"v\":1" to "\"v\":2", letters to letters.reversed(), letters to letters.drop(1), letters to letters.lowercase(),
            "\"bonus\":[${state.puzzle.bonusCells[0]}" to "\"bonus\":[100")) {
            assertTrue(from, from in json)
            assertThrows(IllegalArgumentException::class.java) { WordSnapshotCodec.decode(json.replace(from, to)) }
        }
    }

    // Cost

    @Test fun seventeenThousandDealsStayFastAndClean() {
        val times = mutableListOf<Long>()
        var most = 0
        var redone = 0
        for (round in 0..1) {
            times.clear()
            for (mode in WordMode.entries) for (category in WordCategory.entries) for (seed in 0L until 500) {
                val info = wordInfo(mode, category, seed)
                val rng = WordRng(info.seed, mode, info.category)
                val start = System.nanoTime()
                val puzzle = rng.next()
                times += System.nanoTime() - start
                if (round == 0) continue
                most = maxOf(most, rng.layouts)
                if (rng.layouts > 1) redone++
                val reference = WordReference(puzzle)
                for (word in puzzle.words) assertEquals("$info $word\n${puzzle.grid}", 1, reference.places(word.text).size)
            }
        }
        times.sort()
        val mean = times.average() / 1e6
        println("WORDS ${times.size} deals (ms) mean=$mean p99=${times[times.size * 99 / 100] / 1e6} max=${times.last() / 1e6}, " +
            "$redone laid out more than once, at most $most times")
        assertEquals(17_500, times.size)
        assertTrue("$mean ms", mean < 5.0)
        // 64 layouts at most before other words get their turn. This range holds a deal that needed
        // them, so the last resort is checked above like any other puzzle.
        assertTrue("$most", most in 65..128)
    }

    @Test fun swipesDoNotAllocate() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        fun measure(mode: WordMode): Long {
            val games = Array(200) { WordEngine(WordRunInfo(mode, it.toLong(), runId = "probe")) }
            // One short of a clear, which deals the next puzzle.
            val start = bean.currentThreadAllocatedBytes
            for (game in games) for (i in 0 until mode.wordCount - 1) {
                game.advanceActiveTime(900)
                val path = game.puzzle.words[i].path
                check(game.swipe(path.start, path[path.length - 2]) == WordSwipe.MISS)
                check(game.swipe(path.end, path.start) == WordSwipe.FOUND)
                check(game.swipe(path.start, path.end) == WordSwipe.REPEAT)
            }
            return bean.currentThreadAllocatedBytes - start
        }
        for (mode in listOf(WordMode.CLASSIC, WordMode.BLITZ, WordMode.CIPHER)) {
            repeat(20) { measure(mode) }
            val bytes = measure(mode)
            println("WORDS $mode allocated $bytes bytes in ${200 * (mode.wordCount - 1) * 3} swipes")
            assertEquals(0L, bytes)
        }
    }

    private companion object {
        val REFERENCE = listOf(950903709L, 3746149052, 3412978961, 3073066122, 4000098553)
    }
}
