package dev.dyna.nullblock.words

import dev.dyna.nullblock.engine.SplitMix64
import java.time.LocalDate

/**
 * Names are persisted. [size] keeps a cell at 33 dp or more on a phone 360 dp wide. [clockMs] is
 * zero without a countdown. An [endless] run deals its next puzzle the moment one is cleared.
 */
enum class WordMode(internal val salt: Long, val size: Int, internal val short: Int, internal val medium: Int,
    internal val long: Int, val clockMs: Long = 0, val endless: Boolean = false) {
    CLASSIC(0x57434c415353, 10, 3, 4, 3),
    DAILY(0x574441494c59, 10, 3, 4, 3),
    ZEN(0x575a454e, 10, 3, 4, 3, endless = true),
    BLITZ(0x57424c49545a, 9, 3, 3, 2, 90_000, true),
    CIPHER(0x57434950484552, 10, 3, 4, 3);

    val wordCount get() = short + medium + long
}

/**
 * Spent from the CIPHER Surge meter. Each one also shows everything the cheaper ones would. None
 * of them finds the word: the player still has to swipe it.
 */
enum class WordAbility(val cost: Int) {
    /** The first cell. */
    HINT_FIRST(35),
    /** The word itself in the clue bank, and its first two cells. */
    HINT_LETTER(55),
    /** The whole path. */
    SOLAR_SWEEP(80);

    /** Reveal level of a word this was used on. An untouched word is at 0. */
    val level get() = ordinal + 1
    fun cells(length: Int) = if (this == SOLAR_SWEEP) length else level
}

/**
 * V1 rules. The deal reads the seed, mode, category and wave. It never reads the score, streak,
 * clock or anything else the player did, so puzzle n of a run is the same for everyone.
 *
 * WORDS. The seed drives two SplitMix64 streams. The first picks words and lays them out, the
 * second fills the gaps and places runes. Every puzzle mixes short (4-5), medium (6-7) and long
 * (8-10) words: 3+4+3, or 3+3+2 of at most nine letters on the smaller BLITZ board. MIXED touches
 * all six categories in each puzzle. A word comes back only once every word of its category and
 * tier has had its turn, or when only clashing ones are left. Two words clash when one hides in the
 * other, in either direction, or is named in the other's clue.
 *
 * LAYOUT. Longest first. Directions come from a shuffled bag of all eight, so no puzzle hides
 * everything the same way and the direction statistics get even samples. A word takes the first
 * direction left in the bag that crosses a word already down, where it crosses the most. Words
 * cross only at an angle and never share a stretch of line. A layout that gets stuck starts over.
 * After twelve of those one word may borrow from the next bag, which still leaves seven
 * directions. After 64 the puzzle draws other words.
 *
 * FILLER. Half the weight of each letter comes from ordinary English and half from the words on the
 * board. A target with a J, Q, X or Z gets at least one decoy of that letter, so it is never a
 * giveaway. Filler that completes a second copy of a target, or a crude word, is drawn again.
 *
 * SCORE. A word pays 40 per letter. Streak and speed add quarters, from ×1 to ×2.5. A rune doubles
 * a CIPHER word once, and BLITZ pays ×1.5. 40 is the smallest multiple of ten that keeps every
 * one of those products whole. ZEN always pays ×1 and keeps no streak, so there is nothing to lose.
 *
 * FALSE SWIPES. A straight swipe over three or more letters that is not a target counts. It
 * ends the streak and costs nothing else. Repeating a found word is not a mistake.
 *
 * SURGE (CIPHER only). Unaided finds charge the meter by [surgeGain]. A word found with help pays
 * its letters and rune at ×1, charges nothing and leaves the streak where it was. So every
 * ability is paid for by searching.
 */
object WordFairnessSpec {
    const val version = 1
    const val letterPoints = 40
    const val minSwipe = 3
    const val maxCharge = 100
    const val waveBonusMs = 12_000L

    /** Monday is SYSTEMS, then in order to MIXED on Sunday. */
    fun dailyCategory(date: LocalDate) = WordCategory.entries[date.dayOfWeek.value - 1]

    private fun streakSteps(streak: Int) = (streak - 1).coerceIn(0, 3)
    private fun speedSteps(findMs: Long) = when {
        findMs <= 5_000 -> 3
        findMs <= 10_000 -> 2
        findMs <= 20_000 -> 1
        else -> 0
    }

    /** 4 is ×1 and 10 is ×2.5. [streak] includes the word being scored. */
    fun multiplierQuarters(streak: Int, findMs: Long) = 4 + streakSteps(streak) + speedSteps(findMs)

    fun points(length: Int, quarters: Int, bonus: Boolean, mode: WordMode): Long =
        letterPoints.toLong() * length * quarters * (if (bonus) 2 else 1) * (if (mode == WordMode.BLITZ) 3 else 2) / 8

    fun surgeGain(streak: Int, findMs: Long, bonusCells: Int) =
        8 + 2 * streakSteps(streak) + 4 * speedSteps(findMs) + 10 * bonusCells

    /** One second a letter, from four to eight. */
    fun timeBonusMs(length: Int) = 1000L * length.coerceIn(4, 8)
}

/** [used] marks the words already dealt in this cycle, one bit per dictionary index. */
data class WordRngState(val words: Long, val fillers: Long, val wave: Int, val used: List<Long>)

/** Deals puzzle after puzzle. Rules in [WordFairnessSpec]. */
class WordRng(seed: Long, private val mode: WordMode, private val category: WordCategory) {
    private val salt = mode.salt or (category.ordinal + 1L shl 56)
    private val words = SplitMix64(seed xor salt)
    private val fillers = SplitMix64(seed xor salt xor 0x46494c4c4552)
    private val used = LongArray((WordDictionary.all.size + 63) / 64)
    /** Clashing words ruled out while one slot is being filled. */
    private val barred = LongArray(used.size)
    private val chosen = arrayOfNulls<WordEntry>(mode.wordCount)
    private val themes = IntArray(WordCategory.themes.size)
    private val weaver = WordWeaver(mode)
    /** Puzzles dealt so far. */
    var wave = 0
        private set
    internal val layouts get() = weaver.layouts

    fun next(): WordPuzzle {
        do draw() while (!weaver.weave(chosen, words, fillers))
        for (word in chosen) used.set(word!!.index)
        wave++
        return weaver.puzzle(chosen, fillers)
    }

    /** Longest first within the tiers as well. The sort is stable. */
    private fun draw() {
        if (category == WordCategory.MIXED) {
            for (i in themes.indices) themes[i] = i
            words.shuffle(themes, 0, themes.size)
        }
        chosen.fill(null)
        for (slot in chosen.indices) {
            val tier = if (slot < mode.long) WordTier.LONG else if (slot < mode.long + mode.medium) WordTier.MEDIUM else WordTier.SHORT
            val theme = if (category == WordCategory.MIXED) WordCategory.themes[themes[slot % themes.size]] else category
            val word = pick(theme, tier)
            var at = slot
            while (at > 0 && chosen[at - 1]!!.text.length < word.text.length) chosen[at] = chosen[--at]
            chosen[at] = word
        }
    }

    /** Uniform over the words left that clash with none already chosen. A clash is drawn again. */
    private fun pick(theme: WordCategory, tier: WordTier): WordEntry {
        val range = WordDictionary.range(theme)
        barred.fill(0)
        while (true) {
            var count = range.count { open(it, tier) }
            if (count == 0) {
                for (i in range) if (WordDictionary.all[i].tier == tier) used.unset(i)
                count = range.count { open(it, tier) }
            }
            var skip = words.bounded(count)
            val word = WordDictionary.all[range.first { open(it, tier) && skip-- == 0 }]
            if (chosen.none { it != null && it.clashes(word) }) return word
            barred.set(word.index)
        }
    }

    private fun open(index: Int, tier: WordTier): Boolean {
        val word = WordDictionary.all[index]
        return word.tier == tier && word.text.length <= mode.size && !used.has(index) && !barred.has(index)
    }

    private fun LongArray.has(bit: Int) = this[bit shr 6] ushr bit and 1L != 0L
    private fun LongArray.set(bit: Int) { this[bit shr 6] = this[bit shr 6] or (1L shl bit) }
    private fun LongArray.unset(bit: Int) { this[bit shr 6] = this[bit shr 6] and (1L shl bit).inv() }

    fun save() = WordRngState(words.state, fillers.state, wave, used.toList())

    internal fun restore(state: WordRngState) {
        require(state.wave > 0 && state.used.size == used.size)
        words.state = state.words
        fillers.state = state.fillers
        wave = state.wave
        state.used.toLongArray().copyInto(used)
    }
}

/** Fisher-Yates on part of an array, from last to first. */
internal fun SplitMix64.shuffle(list: IntArray, from: Int, end: Int) {
    for (i in end - 1 downTo from + 1) {
        val j = from + bounded(i - from + 1)
        val held = list[i]
        list[i] = list[j]
        list[j] = held
    }
}
