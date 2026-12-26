package dev.dyna.nullblock.words

/** Where a word points when read from its first letter. Rows grow downwards. Names are persisted. */
enum class WordDirection(val dr: Int, val dc: Int) {
    E(0, 1), W(0, -1), S(1, 0), N(-1, 0), SE(1, 1), NW(-1, -1), SW(1, -1), NE(-1, 1);

    val isHorizontal get() = dr == 0
    val isVertical get() = dc == 0
    val isDiagonal get() = dr != 0 && dc != 0
    /** Against the grain of reading: right to left, or straight up. Half of the eight. */
    val isReverse get() = dc < 0 || dc == 0 && dr < 0
    val opposite get() = entries[ordinal xor 1]
    /** Opposite directions share one of the four axes. */
    internal val axis get() = ordinal shr 1

    companion object {
        /** Null unless the step is a straight line. */
        internal fun towards(dr: Int, dc: Int): WordDirection? {
            if (dr == 0 && dc == 0 || dr != 0 && dc != 0 && dr != dc && dr != -dc) return null
            val sr = Integer.signum(dr)
            val sc = Integer.signum(dc)
            return when {
                sr == 0 && sc > 0 -> E
                sr == 0 && sc < 0 -> W
                sr > 0 && sc == 0 -> S
                sr < 0 && sc == 0 -> N
                sr > 0 && sc > 0 -> SE
                sr < 0 && sc < 0 -> NW
                sr > 0 && sc < 0 -> SW
                sr < 0 && sc > 0 -> NE
                else -> null
            }
        }
    }
}

/**
 * A straight run of cells, in order from [start] to [end]. Packed into one Int, so following a
 * finger across the board allocates nothing.
 */
@JvmInline
value class WordPath private constructor(private val bits: Int) {
    /** Zero for [NONE]. */
    val length get() = bits and 15
    val exists get() = length > 0
    val direction get() = WordDirection.entries[bits shr 4 and 7]
    val start get() = bits shr 12
    val end get() = this[length - 1]
    private val step get() = direction.dr * (bits shr 7 and 31) + direction.dc

    operator fun get(i: Int) = start + i * step
    operator fun contains(cell: Int): Boolean {
        for (i in 0 until length) if (this[i] == cell) return true
        return false
    }
    fun cells() = IntArray(length) { this[it] }

    companion object {
        val NONE = WordPath(0)

        /** [NONE] when the run would leave a board of [size]. */
        internal fun of(size: Int, start: Int, direction: WordDirection, length: Int): WordPath {
            val row = start / size + direction.dr * (length - 1)
            val col = start % size + direction.dc * (length - 1)
            if (length < 1 || start !in 0 until size * size || row !in 0 until size || col !in 0 until size) return NONE
            return WordPath(length or (direction.ordinal shl 4) or (size shl 7) or (start shl 12))
        }

        /** The horizontal, vertical or 45° line between two different cells, otherwise [NONE]. */
        internal fun between(size: Int, from: Int, to: Int): WordPath {
            val limit = size * size
            if (from !in 0 until limit || to !in 0 until limit) return NONE
            val dr = to / size - from / size
            val dc = to % size - from % size
            val direction = WordDirection.towards(dr, dc) ?: return NONE
            return of(size, from, direction, 1 + maxOf(Math.abs(dr), Math.abs(dc)))
        }
    }
}

/** An immutable square of letters. Cells are row-major. */
class WordGrid(val size: Int, val letters: String) {
    init {
        require(size in WordDictionary.MIN_LENGTH..15 && letters.length == size * size)
        require(letters.all { it in 'A'..'Z' })
    }

    fun letter(cell: Int) = letters[cell]

    /** The cells a finger crosses from [from] to [to], in that order, or [WordPath.NONE] off a straight line. */
    fun resolveLine(from: Int, to: Int): WordPath = WordPath.between(size, from, to)

    fun read(path: WordPath): String = String(CharArray(path.length) { letters[path[it]] })

    internal fun spells(path: WordPath, text: String): Boolean {
        if (path.length != text.length) return false
        for (i in text.indices) if (letters[path[i]] != text[i]) return false
        return true
    }

    override fun toString() = letters.chunked(size).joinToString("\n") { it.toList().joinToString(" ") }
}

/** A target on the board. [path] runs from its first letter to its last. */
class PlacedWord(val text: String, val category: WordCategory, val clue: String, val path: WordPath) {
    val direction get() = path.direction
    /** A swipe counts from either end. */
    internal fun spans(from: Int, to: Int) = path.start == from && path.end == to || path.start == to && path.end == from
    override fun toString() = "$text ${path.start} $direction"
}

/** One finished deal. [words] are sorted longest first, which tells no more than the clue bank already shows. */
class WordPuzzle(val grid: WordGrid, val words: List<PlacedWord>, val bonusCells: List<Int>) {
    init {
        for (word in words) require(grid.spells(word.path, word.text)) { "Lost $word" }
        require(bonusCells.toSet().size == bonusCells.size && bonusCells.all { it in grid.letters.indices })
    }

    private val bonus = BooleanArray(grid.letters.length).also { for (cell in bonusCells) it[cell] = true }

    fun isBonus(cell: Int) = bonus[cell]

    /** The target between two cells, or -1. */
    fun indexOf(from: Int, to: Int): Int {
        for (i in words.indices) if (words[i].spans(from, to)) return i
        return -1
    }

    internal fun bonusOn(path: WordPath): Int {
        var n = 0
        for (i in 0 until path.length) if (bonus[path[i]]) n++
        return n
    }
}
