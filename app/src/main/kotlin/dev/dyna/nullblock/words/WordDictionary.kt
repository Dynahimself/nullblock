package dev.dyna.nullblock.words

/** Names and order are persisted. [MIXED] is a way to deal, never the category of a word. */
enum class WordCategory {
    SYSTEMS, COSMOS, NATURE, PHILOSOPHY, ARCANA, EVERYDAY, MIXED;

    companion object {
        /** The six that own words. */
        val themes: List<WordCategory> = entries - MIXED
    }
}

/** Every puzzle mixes all three. */
internal enum class WordTier(val lengths: IntRange) {
    SHORT(4..5), MEDIUM(6..7), LONG(8..10);

    companion object {
        fun of(length: Int) = if (length <= 5) SHORT else if (length <= 7) MEDIUM else LONG
    }
}

class WordEntry internal constructor(internal val index: Int, val text: String, val category: WordCategory, val clue: String) {
    internal val tier = WordTier.of(text.length)

    /**
     * True when both words cannot share a puzzle: one hides in the other, read in either
     * direction, or one is named in the clue of the other.
     */
    internal fun clashes(other: WordEntry) = hides(text, other.text) || hides(other.text, text) ||
        clue.contains(other.text, ignoreCase = true) || other.clue.contains(text, ignoreCase = true)

    override fun toString() = text

    private companion object {
        fun hides(part: String, whole: String): Boolean {
            for (start in 0..whole.length - part.length) {
                if (whole.regionMatches(start, part, 0, part.length)) return true
                var i = 0
                while (i < part.length && whole[start + i] == part[part.length - 1 - i]) i++
                if (i == part.length) return true
            }
            return false
        }
    }
}

/** Bundled with the app and parsed once, on first use. Nothing here ever touches the network. */
object WordDictionary {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 10
    private val ranges: List<IntRange>
    /** Grouped by category, in the order of [WordCategory.themes]. */
    val all: List<WordEntry>

    init {
        val list = ArrayList<WordEntry>(700)
        ranges = with(WordBank) { listOf(SYSTEMS, COSMOS, NATURE, PHILOSOPHY, ARCANA, EVERYDAY) }.mapIndexed { i, text ->
            val first = list.size
            for (line in text.lineSequence()) {
                val gap = line.indexOf(' ')
                if (gap > 0) list += WordEntry(list.size, line.substring(0, gap), WordCategory.themes[i], line.substring(gap + 1))
            }
            first until list.size
        }
        all = java.util.Collections.unmodifiableList(list)
    }

    /** Indices into [all]. MIXED covers every word. */
    internal fun range(category: WordCategory) = if (category == WordCategory.MIXED) all.indices else ranges[category.ordinal]

    fun words(category: WordCategory): List<WordEntry> = range(category).let { all.subList(it.first, it.last + 1) }
}
