package dev.dyna.nullblock.words

import dev.dyna.nullblock.engine.DailySeed
import dev.dyna.nullblock.engine.SeedCode
import java.time.LocalDate
import java.util.UUID

/** Seed codes are shared with the other games. Mode and category salt them into their own stream. */
@androidx.compose.runtime.Immutable
data class WordRunInfo(
    val mode: WordMode,
    val seed: Long,
    val category: WordCategory = WordCategory.MIXED,
    val dailyDate: LocalDate? = null,
    val runId: String = UUID.randomUUID().toString(),
    val startedAtMs: Long = System.currentTimeMillis()
) {
    init {
        require(runId.isNotBlank())
        require((mode == WordMode.DAILY) == (dailyDate != null))
        if (dailyDate != null) {
            require(seed == DailySeed.forDate(dailyDate.year, dailyDate.monthValue, dailyDate.dayOfMonth))
            require(category == WordFairnessSpec.dailyCategory(dailyDate))
        }
    }

    val seedCode = SeedCode.encode(seed)

    companion object {
        /** The date alone decides seed and category, so everyone gets the same board. */
        fun daily(date: LocalDate) = WordRunInfo(WordMode.DAILY, DailySeed.forDate(date.year, date.monthValue, date.dayOfMonth),
            WordFairnessSpec.dailyCategory(date), date)
    }
}

/** Whole-run counters. [waves] counts finished puzzles, [bonusCells] every rune a found word crossed. */
data class WordTotals(
    var words: Int = 0, var waves: Int = 0, var falseSwipes: Int = 0, var hints: Int = 0,
    var bonusCells: Int = 0, var maxStreak: Int = 0, var score: Long = 0, var activePlayMs: Long = 0
) {
    /** Found words per minute of play. */
    val wordsPerMinute get() = if (activePlayMs == 0L) 0.0 else words * 60_000.0 / activePlayMs
    /** Share of swipes that found a word, 0 to 100. Zero before the first swipe. */
    val accuracy get() = if (words + falseSwipes == 0) 0.0 else words * 100.0 / (words + falseSwipes)
}

data class WordSnapshot(
    val info: WordRunInfo,
    val puzzle: WordPuzzle,
    val rng: WordRngState,
    val totals: WordTotals,
    /** Indices into the puzzle's words, in the order they were found. */
    val found: List<Int>,
    /** Reveal level per word of the puzzle, see [WordAbility.level]. */
    val reveals: List<Int>,
    /** Words found over the whole run, per [WordDirection] ordinal. */
    val directionCounts: List<Int>,
    /** The same per length, starting at [WordDictionary.MIN_LENGTH]. */
    val lengthCounts: List<Int>,
    val streak: Int = 0,
    val charge: Int = 0,
    val blitzRemainingMs: Long = 0,
    /** Active play time of the latest find, and the false swipes since. */
    val lastFindAtMs: Long = 0,
    val missesSinceFind: Int = 0,
    val pendingAbilities: List<WordAbility> = emptyList(),
    val completed: Boolean = false
)

enum class WordEndReason { ALL_FOUND, TIME_UP, FORFEIT }

/** What a swipe came to. Only [FOUND] and [MISS] change anything. */
enum class WordSwipe {
    FOUND,
    /** A straight line over three or more letters that is no target. Counted. */
    MISS,
    /** A word that was already found. */
    REPEAT,
    /** Crooked, too short, off the board or after the end. */
    IGNORED
}

/** Scratch result valid through the next find. Misses and abilities leave it alone. */
class WordLastFind internal constructor() {
    /** Null until the first find. */
    var word: PlacedWord? = null
        internal set
    /** The swipe ran from the last letter to the first. */
    var reversed = false
        internal set
    var points = 0L
        internal set
    /** 4 is ×1. */
    var multiplierQuarters = 4
        internal set
    var bonusCells = 0
        internal set
    /** An ability had revealed part of this word. */
    var assisted = false
        internal set
    /** Active play time since the find before, or since the start. This is the time that was scored. */
    var findMs = 0L
        internal set
    /** False swipes since the find before. */
    var misses = 0
        internal set
    var wave = 1
        internal set
    var chargeGain = 0
        internal set
    /** Time actually banked in BLITZ, after the cap, wave bonus included. */
    var timeBonusMs = 0L
        internal set
    /** Abilities used since the find before, on any word. */
    var abilities = emptyList<WordAbility>()
        internal set
}

/** Single game-loop owner. Ignored actions leave every observable field unchanged.
 * A detached snapshot is the only state handed to an asynchronous consumer.
 */
class WordEngine private constructor(val info: WordRunInfo, state: WordSnapshot?) {
    constructor(info: WordRunInfo) : this(info, null)

    private val mode = info.mode
    private val rng = WordRng(info.seed, mode, info.category)
    private val totals = state?.totals?.copy() ?: WordTotals()
    private val found = IntArray(mode.wordCount)
    /** Place in the finding order, or -1. */
    private val order = IntArray(mode.wordCount) { -1 }
    private val reveals = IntArray(mode.wordCount)
    private val directionCounts = IntArray(WordDirection.entries.size)
    private val lengthCounts = IntArray(WordDictionary.MAX_LENGTH - WordDictionary.MIN_LENGTH + 1)
    private val buffer = WordEventBuffer()
    private var lastFindAtMs = state?.lastFindAtMs ?: 0L
    private var missesSinceFind = state?.missesSinceFind ?: 0
    private var pending = state?.pendingAbilities?.toList() ?: emptyList()

    /** Never changes in place. An endless run swaps in a new one per wave. */
    var puzzle: WordPuzzle
        private set
    /** Found on the current puzzle. */
    var foundCount = 0
        private set
    val lastFind = WordLastFind()
    val score get() = totals.score
    /** Found over the whole run. */
    val words get() = totals.words
    /** The puzzle being played, from 1. */
    val wave get() = rng.wave
    val falseSwipes get() = totals.falseSwipes
    val activePlayMs get() = totals.activePlayMs
    /** Unaided finds since the last false swipe. Always zero in ZEN. */
    var streak = state?.streak ?: 0
        private set
    /** Always zero outside BLITZ. */
    var blitzRemainingMs = state?.blitzRemainingMs ?: mode.clockMs
        private set
    /** CIPHER Surge meter, 0 to 100. Always zero in every other mode. */
    var charge = state?.charge ?: 0
        private set
    var endReason: WordEndReason? = null
        private set
    val isOver get() = endReason != null
    /** Choreography of the latest find, miss or ability. */
    val events: List<WordFxEvent> get() = buffer.events()

    init {
        if (state == null) {
            puzzle = rng.next()
        } else {
            puzzle = state.puzzle
            rng.restore(state.rng)
            restore(state)
        }
    }

    companion object {
        const val PALETTE_SLOTS = 8
        fun restore(state: WordSnapshot) = WordEngine(state.info, state)
    }

    private fun restore(state: WordSnapshot) {
        val size = mode.wordCount
        require(puzzle.grid.size == mode.size && puzzle.words.size == size)
        require(puzzle.words.all { it.text.length in WordDictionary.MIN_LENGTH..WordDictionary.MAX_LENGTH })
        // A run can be MIXED. A word always has a category of its own.
        require(puzzle.words.all { it.category != WordCategory.MIXED })
        require(state.found.size <= size && state.found.toSet().size == state.found.size)
        require(state.found.all { it in 0 until size })
        require(state.reveals.size == size && state.reveals.all { it in 0..WordAbility.entries.size })
        require(state.directionCounts.size == directionCounts.size && state.directionCounts.all { it >= 0 })
        require(state.lengthCounts.size == lengthCounts.size && state.lengthCounts.all { it >= 0 })
        require(state.directionCounts.sum() == totals.words && state.lengthCounts.sum() == totals.words)
        val cleared = state.found.size == size
        require(with(totals) {
            minOf(falseSwipes, hints, bonusCells) >= 0 && minOf(score, activePlayMs) >= 0 && streak in 0..maxStreak &&
                maxStreak <= words && words == (wave - 1) * size + state.found.size &&
                waves == wave - 1 + if (cleared) 1 else 0
        })
        require(if (mode.endless) !cleared else wave == 1)
        require(blitzRemainingMs in 0..mode.clockMs)
        require(lastFindAtMs in 0..activePlayMs && missesSinceFind in 0..falseSwipes)
        require(mode != WordMode.ZEN || totals.maxStreak == 0)
        require(if (mode == WordMode.CIPHER) charge in 0..WordFairnessSpec.maxCharge && pending.size <= totals.hints
            else charge == 0 && pending.isEmpty() && totals.hints == 0 && totals.bonusCells == 0 &&
                puzzle.bonusCells.isEmpty() && state.reveals.all { it == 0 })
        for (index in state.found) {
            order[index] = foundCount
            found[foundCount++] = index
        }
        state.reveals.toIntArray().copyInto(reveals)
        state.directionCounts.toIntArray().copyInto(directionCounts)
        state.lengthCounts.toIntArray().copyInto(lengthCounts)
        endReason = finished() ?: if (state.completed) WordEndReason.FORFEIT else null
    }

    fun snapshot() = WordSnapshot(info, puzzle, rng.save(), totals.copy(), List(foundCount) { found[it] }, reveals.toList(),
        directionCounts.toList(), lengthCounts.toList(), streak, charge, blitzRemainingMs, lastFindAtMs, missesSinceFind,
        pending.toList(), isOver)

    // Words of the current puzzle

    fun isFound(index: Int) = order[index] >= 0

    /** Palette index of a found word, 0 to 7 in finding order, or -1. */
    fun slot(index: Int) = if (order[index] < 0) -1 else order[index] % PALETTE_SLOTS

    /** What abilities have shown of a word, see [WordAbility.level]. */
    fun reveal(index: Int) = reveals[index]

    /** False while the bank may show only the clue and the length. */
    fun isNamed(index: Int) = mode != WordMode.CIPHER || isFound(index) || reveals[index] >= WordAbility.HINT_LETTER.level

    // Time

    /** A cleared board or a spent clock ends the run by itself. Any other finished run was forfeited. */
    private fun finished(): WordEndReason? = when {
        foundCount == puzzle.words.size -> WordEndReason.ALL_FOUND
        mode.clockMs > 0 && blitzRemainingMs == 0L -> WordEndReason.TIME_UP
        else -> null
    }

    /**
     * Supply foreground elapsed time from a monotonic clock. Wall-clock gaps never count.
     * In BLITZ this can end the run. Time past the last tick was not played and is not counted.
     */
    fun advanceActiveTime(deltaMs: Long) {
        require(deltaMs >= 0)
        if (isOver) return
        val timed = mode.clockMs > 0
        val spent = if (timed) minOf(deltaMs, blitzRemainingMs) else deltaMs
        totals.activePlayMs = Math.addExact(activePlayMs, spent)
        if (timed) blitzRemainingMs -= spent
        endReason = finished()
    }

    /** Ends any active run. Once ended, the original reason is returned unchanged. */
    fun forfeit(): WordEndReason = endReason ?: WordEndReason.FORFEIT.also { endReason = it }

    // Swipes

    /** Bring the clock up to date first. A target counts from either end. */
    fun swipe(from: Int, to: Int): WordSwipe {
        if (isOver) return WordSwipe.IGNORED
        val path = puzzle.grid.resolveLine(from, to)
        if (path.length < WordFairnessSpec.minSwipe) return WordSwipe.IGNORED
        val index = puzzle.indexOf(from, to)
        if (index < 0) return miss(path)
        if (isFound(index)) return WordSwipe.REPEAT
        find(index, path)
        return WordSwipe.FOUND
    }

    private fun miss(path: WordPath): WordSwipe {
        totals.falseSwipes++
        missesSinceFind++
        buffer.invalid(path, streak)
        streak = 0
        return WordSwipe.MISS
    }

    private fun find(index: Int, path: WordPath) {
        val solved = puzzle
        val word = solved.words[index]
        val length = word.text.length
        val assisted = reveals[index] > 0
        val findMs = activePlayMs - lastFindAtMs
        if (!assisted && mode != WordMode.ZEN) streak++
        val runes = solved.bonusOn(path)
        val quarters = if (assisted || mode == WordMode.ZEN) 4 else WordFairnessSpec.multiplierQuarters(streak, findMs)

        lastFind.word = word
        lastFind.reversed = path.start != word.path.start
        lastFind.points = WordFairnessSpec.points(length, quarters, runes > 0, mode)
        lastFind.multiplierQuarters = quarters
        lastFind.bonusCells = runes
        lastFind.assisted = assisted
        lastFind.findMs = findMs
        lastFind.misses = missesSinceFind
        lastFind.wave = wave
        lastFind.chargeGain = if (mode != WordMode.CIPHER || assisted) 0
            else minOf(WordFairnessSpec.surgeGain(streak, findMs, runes), WordFairnessSpec.maxCharge - charge)
        lastFind.abilities = pending
        lastFind.timeBonusMs = bank(WordFairnessSpec.timeBonusMs(length))

        totals.words++
        totals.score += lastFind.points
        totals.bonusCells += runes
        totals.maxStreak = maxOf(totals.maxStreak, streak)
        directionCounts[word.direction.ordinal]++
        lengthCounts[length - WordDictionary.MIN_LENGTH]++
        charge += lastFind.chargeGain
        order[index] = foundCount
        found[foundCount++] = index
        lastFindAtMs = activePlayMs
        missesSinceFind = 0
        pending = emptyList()
        buffer.found(solved, index, path, slot(index), lastFind, streak, lastFind.timeBonusMs)
        if (foundCount == solved.words.size) clear()
    }

    private fun clear() {
        totals.waves++
        if (!mode.endless) {
            endReason = finished()
            buffer.cleared(wave, 0, true)
            return
        }
        val bonus = bank(WordFairnessSpec.waveBonusMs)
        lastFind.timeBonusMs += bonus
        buffer.cleared(wave, bonus, false)
        puzzle = rng.next()
        foundCount = 0
        order.fill(-1)
        reveals.fill(0)
    }

    /** The clock never holds more than it started with. */
    private fun bank(ms: Long): Long {
        if (mode.clockMs == 0L) return 0
        return minOf(ms, mode.clockMs - blitzRemainingMs).also { blitzRemainingMs += it }
    }

    // Surge

    fun affords(ability: WordAbility) = mode == WordMode.CIPHER && !isOver && charge >= ability.cost

    /** Whether [ability] would show anything new about an unfound word. */
    fun helps(ability: WordAbility, index: Int) = index in reveals.indices && !isFound(index) && reveals[index] < ability.level

    /** Reveals more of the word at [index]. Without a choice, the first in the bank that still gains from it. */
    fun use(ability: WordAbility, index: Int? = null): Boolean {
        if (!affords(ability)) return false
        val target = index ?: reveals.indices.firstOrNull { helps(ability, it) } ?: return false
        if (!helps(ability, target)) return false
        charge -= ability.cost
        totals.hints++
        pending = pending + ability
        reveals[target] = ability.level
        buffer.ability(ability, puzzle, target)
        return true
    }
}
