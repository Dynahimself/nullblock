package dev.dyna.nullblock.telemetry

import androidx.compose.runtime.Immutable
import dev.dyna.nullblock.words.*
import java.time.LocalDate
import java.time.ZoneId

/**
 * [timing] holds the find time, the length of the swipe and the false swipes before it. [category]
 * is the word's own, also in a MIXED run. [start] is where the finger went down.
 */
data class WordFindRecord(
    val index: Int, val timing: MoveTiming, val word: String, val category: WordCategory, val direction: WordDirection,
    val start: Int, val end: Int, val reversedSwipe: Boolean, val bonusHit: Boolean, val hintAssisted: Boolean,
    val wave: Int, val points: Long, val scoreAfter: Long, val streakAfter: Int, val chargeAfter: Int,
    val timeBonusMs: Long, val abilities: List<WordAbility>
) {
    internal companion object {
        fun capture(game: WordEngine, dragMs: Long, timestampMs: Long) = with(game.lastFind) {
            val word = checkNotNull(word) { "Nothing found yet" }
            WordFindRecord(game.words, MoveTiming(findMs, dragMs, misses, timestampMs), word.text, word.category, word.direction,
                if (reversed) word.path.end else word.path.start, if (reversed) word.path.start else word.path.end,
                reversed, bonusCells > 0, assisted, wave, points, game.score, game.streak, game.charge, timeBonusMs, abilities)
        }
    }
}

/** Running totals of a run in progress. */
data class WordPace(val words: Int, val findMs: Long, val falseSwipes: Int) {
    val avgFindMs get() = if (words == 0) 0.0 else findMs.toDouble() / words
}

enum class WordModeFilter { ALL, CLASSIC, DAILY, ZEN, BLITZ, CIPHER }
/** The category a run was dealt from. MIXED means MIXED runs, not every run. */
enum class WordCategoryFilter { ALL, SYSTEMS, COSMOS, NATURE, PHILOSOPHY, ARCANA, EVERYDAY, MIXED }

/** Runs belong to the local calendar day they started. Windows include today. */
@Immutable
data class WordStatsFilter(
    val mode: WordModeFilter = WordModeFilter.ALL, val category: WordCategoryFilter = WordCategoryFilter.ALL,
    val window: TimeWindow = TimeWindow.ALL_TIME,
    val zone: ZoneId = ZoneId.systemDefault(), val today: LocalDate = LocalDate.now(zone)
) {
    private val scope = RunScope(if (mode == WordModeFilter.ALL) null else mode.name, window, zone, today,
        if (category == WordCategoryFilter.ALL) null else category.name)
    internal val where get() = scope.where
    internal fun argsThrough(last: Long) = scope.argsThrough(last)
    internal fun hour(ms: Long) = scope.hour(ms)
}

/**
 * All rates are percentages in 0..100. [wordsPerMinute] and [accuracy] weigh the whole selection
 * together, so a ten second run cannot outvote a ten minute one. ZEN keeps no streak.
 */
data class WordOverview(
    val highScore: Long, val avgScore: Double, val medianScore: Double, val totalRuns: Long,
    val activePlayMs: Long, val words: Long, val waves: Long, val wordsPerMinute: Double, val accuracy: Double,
    val falseSwipes: Long, val hintsUsed: Long, val bonusCells: Long, val avgFindMs: Double,
    val medianFindMs: Double, val p95FindMs: Long, val bestStreak: Int
)

/**
 * How well the player reads one direction. [found] and the shares cover every find. The times and
 * the speed leave out words found with an ability, because those measure the ability.
 */
data class WordDirectionStat(val direction: WordDirection, val found: Long, val sharePct: Double, val avgFindMs: Double,
    val medianFindMs: Double, val avgCharsPerSec: Double, val reversedSwipes: Long, val hintAssisted: Long)

/** Times and speed are unaided, as in [WordDirectionStat]. */
data class WordLengthStat(val length: Int, val found: Long, val avgFindMs: Double, val avgCharsPerSec: Double)

/**
 * The words' own category, so a MIXED run counts towards all six. [accuracy] sets the finds against
 * the false swipes that led up to them.
 */
data class WordCategoryStat(val category: WordCategory, val found: Long, val avgFindMs: Double, val avgCharsPerSec: Double,
    val accuracy: Double, val hintSharePct: Double)
data class WordMastery(val lengths: List<WordLengthStat>, val categories: List<WordCategoryStat>)

@Immutable
data class WordRunSummary(val runId: String, val mode: WordMode, val category: WordCategory, val seedCode: String,
    val dailyDate: LocalDate?, val startedAtMs: Long, val endedAtMs: Long, val activePlayMs: Long, val score: Long,
    val words: Int, val waves: Int, val falseSwipes: Int, val hintsUsed: Int, val bestStreak: Int,
    val wordsPerMinute: Double, val accuracy: Double, val endReason: WordEndReason)
/** [finalState] still holds the words that were not found, and where they were. */
data class WordPostMortem(val summary: WordRunSummary, val finalState: WordSnapshot, val finds: List<WordFindRecord>)
