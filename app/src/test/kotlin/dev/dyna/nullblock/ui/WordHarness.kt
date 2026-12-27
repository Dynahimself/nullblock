package dev.dyna.nullblock.ui

import android.view.MotionEvent
import dev.dyna.nullblock.AppGraph
import dev.dyna.nullblock.ui.words.WordGeometry
import dev.dyna.nullblock.words.*
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.random.Random
import kotlinx.coroutines.runBlocking

/** Finds words the way people do: quickly along the grain, late against it, and with the odd wrong line. */
internal class WordBot(seed: Int, private val care: Double) {
    private val random = Random(seed)

    /** Milliseconds this player needs for [word]. */
    private fun search(word: PlacedWord): Long {
        val grain = when (word.direction) {
            WordDirection.E -> .62
            WordDirection.S -> .74
            WordDirection.SE -> .9
            WordDirection.NE -> 1.1
            WordDirection.SW -> 1.2
            WordDirection.W -> 1.35
            WordDirection.N -> 1.5
            WordDirection.NW -> 2.1
        }
        val length = 1.25 - word.text.length * .045
        return (7200 * grain * length * (1.5 - care) * exp(random.nextDouble(-.7, .8))).toLong() + 400
    }

    /** Plays and records until the run ends or [limit] words, leaving an unfinished run unfinished. */
    fun play(graph: AppGraph, game: WordEngine, limit: Int = Int.MAX_VALUE) {
        var at = game.info.startedAtMs
        graph.wordTelemetry.checkpoint(game, at)
        while (!game.isOver && game.words < limit) {
            val index = game.open().minBy { search(game.puzzle.words[it]) }
            // Eyes tire. Without this a good player's BLITZ would earn time faster than it runs out, for ever.
            val tired = if (game.info.mode == WordMode.BLITZ) 1 + game.words * .05 else 1.0
            val ms = (search(game.puzzle.words[index]) * tired).toLong()
            at += ms
            game.advanceActiveTime(ms)
            if (game.isOver) break
            if (random.nextDouble() > care + .25) game.miss(random.nextInt(3, 7))
            if (random.nextInt(3) == 0) WordAbility.entries.shuffled(random).firstOrNull { game.affords(it) }?.let { game.use(it, index) }
            check(game.find(index, backwards = random.nextInt(4) == 0) == WordSwipe.FOUND)
            graph.wordTelemetry.recordFind(game, random.nextLong(240, 900), at)
        }
        if (game.isOver) graph.wordTelemetry.checkpoint(game, at)
    }
}

/** Forty-eight finished word runs over the last five weeks, in all five modes and all seven categories. */
internal fun fillWordHistory(graph: AppGraph) {
    val random = Random(17)
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val cutoff = today.atTime(21, 30).atZone(zone).toInstant().toEpochMilli()
    repeat(48) { n ->
        val day = today.minusDays(((47 - n) * .75).toLong())
        val hour = listOf(7, 8, 12, 12, 15, 18, 20, 21, 21, 22, 23)[random.nextInt(11)]
        val at = minOf(day.atTime(hour, random.nextInt(60)).atZone(zone).toInstant().toEpochMilli(), cutoff - (48 - n) * 1_500_000L)
        val mode = listOf(WordMode.CLASSIC, WordMode.CIPHER, WordMode.DAILY, WordMode.BLITZ, WordMode.CLASSIC, WordMode.ZEN)[n % 6]
        val category = if (n % 3 == 0) WordCategory.MIXED else WordCategory.themes[n % 7 % 6]
        val info = if (mode == WordMode.DAILY) WordRunInfo.daily(day).copy(startedAtMs = at)
            else WordRunInfo(mode, seedOf(9000L + n), category, startedAtMs = at)
        val game = WordEngine(info)
        val bot = WordBot(n, .35 + n * .011)
        // Not every puzzle gets solved.
        val limit = if (mode == WordMode.ZEN) 13 + n / 3 else if (n % 8 == 1) 6 else Int.MAX_VALUE
        bot.play(graph, game, limit)
        if (!game.isOver) {
            game.forfeit()
            graph.wordTelemetry.checkpoint(game, at + 600_000)
        }
    }
    runBlocking { graph.wordTelemetry.flush() }
}

/** Replaces the saved word board in place, keeping the run row and its recorded finds. */
internal fun rewriteWords(graph: AppGraph, game: WordEngine, change: (WordSnapshot) -> WordSnapshot) = runBlocking {
    graph.wordTelemetry.flush()
    graph.wordTelemetry.read {
        execSQL("UPDATE word_saved_sessions SET snapshot_json=? WHERE mode=?",
            arrayOf(WordSnapshotCodec.encode(change(game.snapshot())), game.info.mode.name))
    }
}

/** Letter board geometry as laid out on the test phone, in root pixels. */
internal class WordField(val g: WordGeometry, private val left: Float, private val top: Float) {
    fun x(cell: Int) = left + g.centerX(cell)
    fun y(cell: Int) = top + g.centerY(cell)
}

internal fun Phone.letters(size: Int): WordField {
    val b = bounds("Letter board")
    return WordField(WordGeometry(size, b.width, b.height, scale), b.left, b.top)
}

/** Presses the first cell of [path], follows it in steps of half a cell and stops on the last without lifting. */
internal fun Phone.trace(f: WordField, path: WordPath) =
    drag(f.x(path.start), f.y(path.start), f.x(path.end), f.y(path.end), steps = (path.length - 1) * 2)

internal fun Phone.lift(f: WordField, cell: Int, action: Int = MotionEvent.ACTION_UP) = touch(action, f.x(cell), f.y(cell))

internal fun Phone.swipe(f: WordField, path: WordPath) {
    trace(f, path)
    lift(f, path.end)
}

internal fun WordPath.reversed(size: Int) = WordPath.between(size, end, start)

/** A straight line of [length] cells that is no target of [puzzle]. */
internal fun noWord(puzzle: WordPuzzle, length: Int = 4): WordPath {
    val cells = puzzle.grid.letters.indices
    for (from in cells) for (to in cells) {
        val path = puzzle.grid.resolveLine(from, to)
        if (path.length == length && puzzle.indexOf(from, to) < 0) return path
    }
    error("Every line is a word")
}
