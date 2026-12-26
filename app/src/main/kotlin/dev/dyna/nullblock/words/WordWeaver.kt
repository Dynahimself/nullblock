package dev.dyna.nullblock.words

import dev.dyna.nullblock.engine.SplitMix64

/** Lays words out and fills the gaps, in scratch arrays it owns. Rules in [WordFairnessSpec]. */
internal class WordWeaver(private val mode: WordMode) {
    private val size = mode.size
    private val cells = size * size
    private val board = CharArray(cells)
    /** One bit per axis of the words through a cell. Zero is filler. */
    private val axes = IntArray(cells)
    private val paths = IntArray(mode.wordCount)
    private val bag = IntArray(16)
    private val weights = IntArray(26)
    private var totalWeight = 0
    /** Set by [bestCrossing]. */
    private var choices = 0
    /** Layouts tried so far, for measurement only. */
    var layouts = 0
        private set

    /** False when these words resist, which asks for other words rather than for endless patience. */
    fun weave(words: Array<WordEntry?>, layout: SplitMix64, fillers: SplitMix64): Boolean {
        repeat(MAX_LAYOUTS) {
            layouts++
            if (place(words, layout, it >= STRICT_LAYOUTS) && fill(words, fillers)) return true
        }
        return false
    }

    fun puzzle(words: Array<WordEntry?>, fillers: SplitMix64): WordPuzzle {
        val placed = List(words.size) { i ->
            with(words[i]!!) { PlacedWord(text, category, clue, WordPath.of(size, paths[i] shr 3, direction(paths[i] and 7), text.length)) }
        }
        return WordPuzzle(WordGrid(size, String(board)), java.util.Collections.unmodifiableList(placed), runes(fillers))
    }

    // Layout

    /** The first eight words take all eight directions, or seven when [lenient]. */
    private fun place(words: Array<WordEntry?>, layout: SplitMix64, lenient: Boolean): Boolean {
        board.fill(OPEN)
        axes.fill(0)
        for (i in bag.indices) bag[i] = i % 8
        layout.shuffle(bag, 0, 8)
        layout.shuffle(bag, 8, 16)
        var swaps = if (lenient) 1 else 0
        for (i in words.indices) {
            val text = words[i]!!.text
            var pick = lead(text, i, (i / 8 + 1) * 8)
            if (pick < 0 && i < 8 && swaps-- > 0) pick = lead(text, 8, 16)
            if (pick < 0) return false
            val direction = bag[pick]
            bag[pick] = bag[i]
            bag[i] = direction
            val best = bestCrossing(text, direction)
            var skip = layout.bounded(choices)
            for (start in 0 until cells) if (crossings(text, start, direction) == best && skip-- == 0) {
                put(text, start, direction)
                paths[i] = start shl 3 or direction
                break
            }
        }
        return true
    }

    /** Where the first direction that crosses a word stands in the bag, else the first that fits, else -1. */
    private fun lead(text: String, from: Int, end: Int): Int {
        var pick = -1
        for (k in from until end) {
            val found = bestCrossing(text, bag[k])
            if (found > 0) return k
            if (found == 0 && pick < 0) pick = k
        }
        return pick
    }

    /** The most crossings any legal start offers, or -1 without one. Counts the starts that tie. */
    private fun bestCrossing(text: String, direction: Int): Int {
        var best = -1
        choices = 0
        for (start in 0 until cells) {
            val n = crossings(text, start, direction)
            if (n > best) {
                best = n
                choices = 0
            }
            if (n >= 0 && n == best) choices++
        }
        return best
    }

    /** -1 when [text] cannot start here. */
    private fun crossings(text: String, start: Int, direction: Int): Int {
        if (!fits(text.length, start, direction)) return -1
        val step = step(direction)
        val axis = 1 shl (direction shr 1)
        var n = 0
        var cell = start
        for (letter in text) {
            if (board[cell] != OPEN) {
                if (board[cell] != letter || axes[cell] and axis != 0) return -1
                n++
            }
            cell += step
        }
        return n
    }

    private fun put(text: String, start: Int, direction: Int) {
        for (i in text.indices) {
            val cell = start + i * step(direction)
            board[cell] = text[i]
            axes[cell] = axes[cell] or (1 shl (direction shr 1))
        }
    }

    private fun direction(ordinal: Int) = WordDirection.entries[ordinal]
    private fun step(ordinal: Int) = direction(ordinal).dr * size + direction(ordinal).dc

    private fun fits(length: Int, start: Int, direction: Int): Boolean {
        val row = start / size + direction(direction).dr * (length - 1)
        val col = start % size + direction(direction).dc * (length - 1)
        return row in 0 until size && col in 0 until size
    }

    // Filler

    private fun fill(words: Array<WordEntry?>, fillers: SplitMix64): Boolean {
        weights.fill(0)
        var letters = 0
        for (word in words) {
            letters += word!!.text.length
            for (letter in word.text) weights[letter - 'A'] += ENGLISH_TOTAL
        }
        for (i in 0..25) weights[i] += ENGLISH[i] * letters
        totalWeight = weights.sum()
        for (cell in 0 until cells) if (board[cell] == OPEN) board[cell] = letter(fillers)
        // A new letter can complete something else, so go again until a whole pass finds nothing.
        repeat(MAX_PASSES) {
            var clean = !plant(words, fillers)
            for (i in words.indices) {
                val result = scrub(words[i]!!.text, paths[i], fillers)
                if (result and STUCK != 0) return false
                if (result != 0) clean = false
            }
            // Target letters alone can spell something crude only by crossing. Leave that be.
            for (text in blocked) if (scrub(text, -1, fillers) and CHANGED != 0) clean = false
            if (clean) return true
        }
        return false
    }

    /** A lone Q would point straight at its word. Returns whether a decoy had to be added. */
    private fun plant(words: Array<WordEntry?>, fillers: SplitMix64): Boolean {
        var planted = false
        for (letter in RARE) {
            if (words.none { letter in it!!.text }) continue
            if ((0 until cells).any { axes[it] == 0 && board[it] == letter }) continue
            var cell: Int
            do cell = fillers.bounded(cells) while (axes[cell] != 0 || board[cell] in RARE)
            board[cell] = letter
            planted = true
        }
        return planted
    }

    private fun letter(fillers: SplitMix64): Char {
        var roll = fillers.bounded(totalWeight)
        var i = 0
        while (roll >= weights[i]) roll -= weights[i++]
        return 'A' + i
    }

    /** Breaks every copy of [text] except the one at [own]. Returns CHANGED and STUCK bits. */
    private fun scrub(text: String, own: Int, fillers: SplitMix64): Int {
        var result = 0
        for (start in 0 until cells) {
            if (board[start] != text[0]) continue
            for (direction in 0..7) {
                if (start shl 3 or direction == own || !reads(text, start, direction)) continue
                val cell = filler(text.length, start, direction)
                if (cell < 0) {
                    result = result or STUCK
                    continue
                }
                val old = board[cell]
                while (board[cell] == old) board[cell] = letter(fillers)
                result = result or CHANGED
            }
        }
        return result
    }

    private fun reads(text: String, start: Int, direction: Int): Boolean {
        if (!fits(text.length, start, direction)) return false
        for (i in text.indices) if (board[start + i * step(direction)] != text[i]) return false
        return true
    }

    private fun filler(length: Int, start: Int, direction: Int): Int {
        for (i in 0 until length) (start + i * step(direction)).let { if (axes[it] == 0) return it }
        return -1
    }

    /**
     * Four to six cells of CIPHER, drawn from the whole board so that a rune says nothing about its
     * own cell, except that at least two of them always lie on words.
     */
    private fun runes(fillers: SplitMix64): List<Int> {
        if (mode != WordMode.CIPHER) return emptyList()
        val count = 4 + fillers.bounded(3)
        while (true) {
            val drawn = sortedSetOf<Int>()
            while (drawn.size < count) drawn += fillers.bounded(cells)
            if (drawn.count { axes[it] != 0 } >= 2) return java.util.Collections.unmodifiableList(drawn.toList())
        }
    }

    private companion object {
        const val OPEN = '\u0000'
        const val MAX_LAYOUTS = 64
        const val STRICT_LAYOUTS = 12
        const val MAX_PASSES = 32
        const val CHANGED = 1
        const val STUCK = 2
        /** At most two per thousand in ordinary English. */
        const val RARE = "JQXZ"
        /** Letters per thousand of ordinary English, A to Z. */
        val ENGLISH = intArrayOf(82, 15, 28, 43, 127, 22, 20, 61, 70, 2, 8, 40, 24, 67, 75, 19, 1, 60, 63, 91, 28, 10, 24, 2, 20, 1)
        val ENGLISH_TOTAL = ENGLISH.sum()
        val blocked = WordBank.BLOCKED.split(' ')
    }
}
