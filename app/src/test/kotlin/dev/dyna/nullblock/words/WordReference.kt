package dev.dyna.nullblock.words

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.*

/** Reads a board the slow way, as whole lines of text. Shares no code with the generator. */
internal class WordReference(puzzle: WordPuzzle) {
    private val letters = puzzle.grid.letters
    /** Every full row, column and diagonal, both ways, with the cells it covers. */
    private val lines: List<Pair<String, List<Int>>> = with(0 until puzzle.grid.size) {
        val n = puzzle.grid.size
        val rows = map { r -> map { c -> r * n + c } }
        val cols = map { c -> map { r -> r * n + c } }
        val falling = (1 - n until n).map { d -> filter { it + d in this }.map { r -> r * n + r + d } }
        val rising = (0..2 * n - 2).map { s -> filter { s - it in this }.map { r -> r * n + s - r } }
        (rows + cols + falling + rising).flatMap { listOf(it, it.reversed()) }.map { way ->
            way.map { letters[it] }.joinToString("") to way
        }
    }

    /** The cells of every place where [text] can be read. */
    fun places(text: String): List<List<Int>> = buildList {
        for ((line, cells) in lines) {
            var at = line.indexOf(text)
            while (at >= 0) {
                add(cells.subList(at, at + text.length))
                at = line.indexOf(text, at + 1)
            }
        }
    }

    /** Every straight run of two or more cells, by its two ends. */
    fun runs(): Map<Pair<Int, Int>, List<Int>> = buildMap {
        for ((_, cells) in lines) for (a in cells.indices) for (b in a + 1 until cells.size) put(cells[a] to cells[b], cells.subList(a, b + 1))
    }
}

internal val WordPuzzle.wordCells get() = words.flatMap { it.path.cells().toList() }

/** Cells where two words cross. */
internal val WordPuzzle.crossings get() = wordCells.groupingBy { it }.eachCount().count { it.value > 1 }

/** Everything [WordFairnessSpec] promises about one deal. */
internal fun checkPuzzle(puzzle: WordPuzzle, mode: WordMode, category: WordCategory) {
    val what = "$mode $category\n${puzzle.grid}\n${puzzle.words}"
    val reference = WordReference(puzzle)
    assertEquals(mode.size, puzzle.grid.size)
    assertEquals(what, mode.wordCount, puzzle.words.size)
    assertTrue(what, puzzle.grid.letters.all { it in 'A'..'Z' })
    for (word in puzzle.words) {
        // Exactly one copy on the whole board, and it is the one the puzzle knows.
        assertEquals("$word in $what", listOf(word.path.cells().toList()), reference.places(word.text))
        for (other in puzzle.words) if (other !== word) {
            assertFalse("$word hides in $other", word.text in other.text || word.text.reversed() in other.text)
            assertFalse("$other names $word", other.clue.contains(word.text, ignoreCase = true))
        }
        val entry = WordDictionary.all.single { it.text == word.text }
        assertEquals(entry.category to entry.clue, word.category to word.clue)
    }
    assertEquals(listOf(mode.long, mode.medium, mode.short), listOf(8..10, 6..7, 4..5).map { tier -> puzzle.words.count { it.text.length in tier } })
    assertEquals(puzzle.words.map { it.text.length }.sortedDescending(), puzzle.words.map { it.text.length })
    if (category == WordCategory.MIXED) assertEquals(what, WordCategory.themes.toSet(), puzzle.words.map { it.category }.toSet())
    else assertTrue(what, puzzle.words.all { it.category == category })
    // Words cross at an angle only, so a pill never lies on another.
    val axes = puzzle.words.flatMap { w -> w.path.cells().map { it to Math.floorMod(w.direction.dr * 3 + w.direction.dc, 8).let { d -> minOf(d, 8 - d) } } }
    assertEquals(what, axes.size, axes.toSet().size)
    val onWords = puzzle.wordCells.toSet()
    for (bad in WordBank.BLOCKED.split(' ')) assertTrue("$bad in $what", reference.places(bad).all { it.all(onWords::contains) })
    if (mode == WordMode.CIPHER) {
        assertTrue(puzzle.bonusCells.size in 4..6)
        assertTrue(puzzle.bonusCells.count { it in onWords } >= 2)
        assertEquals(puzzle.bonusCells.toSet(), puzzle.grid.letters.indices.filter(puzzle::isBonus).toSet())
    } else {
        assertTrue(puzzle.bonusCells.isEmpty())
    }
}

/** A run of [mode] in [category]. A daily run takes the [seed]th week, on the weekday of that category. */
internal fun wordInfo(mode: WordMode, category: WordCategory, seed: Long) = if (mode == WordMode.DAILY)
    WordRunInfo.daily(LocalDate.of(2026, 1, 5).plusDays(7 * seed + category.ordinal)) else WordRunInfo(mode, seed, category)

internal fun WordEngine.find(index: Int, backwards: Boolean = false): WordSwipe = with(puzzle.words[index].path) {
    if (backwards) swipe(end, start) else swipe(start, end)
}

internal fun WordEngine.open() = puzzle.words.indices.filter { !isFound(it) }

/** A straight line of [length] cells that is no target. */
internal fun WordEngine.miss(length: Int = 3): WordSwipe {
    for (from in puzzle.grid.letters.indices) for (to in puzzle.grid.letters.indices) {
        if (puzzle.grid.resolveLine(from, to).length == length && puzzle.indexOf(from, to) < 0) return swipe(from, to)
    }
    error("Every line is a word")
}

/** One step of a clumsy player: time passes, sometimes a miss or a hint, then a find. */
internal fun step(game: WordEngine, random: Random): Boolean {
    game.advanceActiveTime(random.nextLong(200, 9_000))
    if (game.isOver) return false
    if (random.nextInt(4) == 0) game.miss(random.nextInt(3, 7))
    if (random.nextInt(3) == 0) game.use(WordAbility.entries.random(random))
    return game.find(game.open().random(random), random.nextBoolean()) == WordSwipe.FOUND
}
