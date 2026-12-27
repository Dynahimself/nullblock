package dev.dyna.nullblock.ui.words

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.data.WordTelemetryRepository
import dev.dyna.nullblock.engine.SeedCode
import dev.dyna.nullblock.telemetry.WordPace
import dev.dyna.nullblock.telemetry.WordRunSummary
import dev.dyna.nullblock.ui.LiveSession
import dev.dyna.nullblock.ui.crystal.IdleHint
import dev.dyna.nullblock.words.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Header, badge, bank and live-strip figures, rebuilt once per action. */
@Immutable
data class WordHud(
    val score: Long = 0,
    /** Found on this puzzle, out of [target]. */
    val found: Int = 0, val target: Int = 0,
    /** Found over the whole run. */
    val words: Int = 0, val wave: Int = 1, val streak: Int = 0, val charge: Int = 0, val falseSwipes: Int = 0,
    val wordsPerMinute: Double = 0.0, val accuracy: Double = 0.0, val avgFindMs: Double = 0.0
)

@Immutable
data class WordRunReport(
    val info: WordRunInfo, val score: Long, val best: Long, val newBest: Boolean, val reason: WordEndReason,
    val words: Int, val target: Int, val waves: Int, val wordsPerMinute: Double, val accuracy: Double, val avgFindMs: Double,
    val falseSwipes: Int, val hints: Int, val bestStreak: Int, val activeMs: Long
)

/** Remembers which word mode was open last, and which category was asked for last. */
class WordModeMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)
    var mode: WordMode
        get() = WordMode.entries.firstOrNull { it.name == prefs.getString("word_mode", null) } ?: WordMode.CLASSIC
        set(value) = prefs.edit().putString("word_mode", value.name).apply()
    var category: WordCategory
        get() = WordCategory.entries.firstOrNull { it.name == prefs.getString("word_category", null) } ?: WordCategory.MIXED
        set(value) = prefs.edit().putString("word_category", value.name).apply()
}

/**
 * The word twin of GameSession, with the same order for every mutation: bank foreground time,
 * mutate, record, then animate. Main thread only. Outlives the activity.
 */
@Stable
class WordSession(
    private val telemetry: WordTelemetryRepository,
    private val settings: StateFlow<AppSettings>,
    feedback: GameFeedback,
    private val memory: WordModeMemory,
    scope: CoroutineScope,
    clock: () -> Long = SystemClock::elapsedRealtime,
    private val today: () -> LocalDate = LocalDate::now
) : LiveSession(scope, feedback, clock) {
    val fx = WordFxController(feedback)
    var engine by mutableStateOf<WordEngine?>(null)
        private set
    /** Bumped after every engine mutation. Draw code reads it, then reads the engine. */
    var revision by mutableIntStateOf(0)
        private set
    var hud by mutableStateOf(WordHud())
        private set
    var best by mutableLongStateOf(0L)
        private set
    /** Terminal summary. [resultsHidden] lets the player study the final board. */
    var report by mutableStateOf<WordRunReport?>(null)
        private set
    var resultsHidden by mutableStateOf(false)
    /** The clue the next hint is for, or -1 to let the rules take the first that gains from it. */
    var aim by mutableIntStateOf(-1)
        private set

    var priorBest by mutableLongStateOf(0L)
        private set
    private var pace = WordPace(0, 0, 0)
    /** A run beats the old best once. Later words only raise a best that is already its own. */
    private var bestCelebrated = false
    /**
     * CIPHER never hints for free. Showing where a hidden word starts is what its PING sells for charge,
     * and a pointer that comes to whoever waits would make that worthless.
     */
    private val idle = IdleHint(scope, ready = {
        active && !busy && !pressing && report == null && engine?.let { !it.isOver && it.info.mode != WordMode.CIPHER } == true
    }, show = ::pointOut)
    private var pressing = false
    /** Bumped whenever the board leaves the screen, so that no return goes unnoticed, however quick. */
    private var departures by mutableIntStateOf(0)
    internal val hintPending get() = idle.waiting

    init {
        // The board came up, a run was dealt or the setting moved: the wait for a hint begins again.
        scope.launch {
            combine(snapshotFlow { departures to engine.takeIf { active && !busy } },
                settings.map { it.swapHint }.distinctUntilChanged()) { _, _ -> }.collect { awaitIdle() }
        }
    }

    /** How much spring the letters have under the finger. OFF is for people who want none of it. */
    internal val juice get() = settings.value.let { if (it.wordFx == WordFxDensity.OFF) JuiceLevel.CALM else it.juice }
    val mode get() = engine?.info?.mode ?: memory.mode
    /** What the next run is about, unless the calendar decides. */
    val category get() = engine?.info?.takeIf { it.mode != WordMode.DAILY }?.category ?: memory.category
    val staleDaily: LocalDate?
        get() = engine?.info?.dailyDate?.takeIf { it != today() }
    val canPlay get() = active && !busy && engine?.isOver == false

    // Lifecycle

    fun start() {
        if (engine == null && !busy) transition { open(memory.mode) }
    }

    override val countdownMs: Long get() = engine?.takeIf { !it.isOver }?.blitzRemainingMs ?: 0L
    override val clockFaceMs: Long get() = engine?.blitzRemainingMs ?: 0L

    override fun advance(elapsedMs: Long) {
        val game = engine?.takeIf { !it.isOver } ?: return
        game.advanceActiveTime(elapsedMs)
        // A Blitz clock runs out between swipes, so the ending is found here and not by a find.
        if (game.isOver) finish(game)
    }

    override fun stopFx() {
        idle.cancel()
        fx.cancel()
    }

    override fun onHidden() {
        stopFx()
        departures++
    }

    /** The clock or the player ended the run. A solved board ends itself, inside [swipe]. */
    private fun finish(game: WordEngine) {
        aim = -1
        stopFx()
        watch(telemetry.checkpoint(game))
        if (active) fx.bow(settings.value.wordFx, settings.value.juice)
        // Leaving a Zen run is a choice, not a defeat, so it does not sound like one.
        val chosen = game.info.mode == WordMode.ZEN
        feedback.play(if (chosen) Sfx.ZEN_RELIEF else Sfx.GAME_OVER)
        feedback.play(if (chosen) Haptic.CLEAR else Haptic.GAME_OVER)
        refresh()
    }

    override fun checkpoint() {
        bankTime()
        engine?.let { watch(telemetry.checkpoint(it)) }
    }

    // Runs

    fun switchMode(next: WordMode) {
        if (engine?.info?.mode == next || busy) return
        aim = -1
        stopFx()
        transition {
            checkpoint()
            open(next)
        }
    }

    /** A new run of the same mode about something else. The daily's subject is not up for choice. */
    fun switchCategory(next: WordCategory) {
        if (mode == WordMode.DAILY || engine?.info?.category == next) return
        startRun(fresh(mode, next))
    }

    fun fresh(mode: WordMode, category: WordCategory = this.category): WordRunInfo =
        if (mode == WordMode.DAILY) WordRunInfo.daily(today()) else WordRunInfo(mode, SeedCode.random(), category)

    fun playAgain() = startRun(fresh(mode))

    fun replay(info: WordRunInfo) = startRun(WordRunInfo(info.mode, info.seed, info.category, info.dailyDate))

    fun replay(run: WordRunSummary) =
        startRun(WordRunInfo(run.mode, SeedCode.decode(run.seedCode), run.category, run.dailyDate))

    /** Any unfinished run in the target mode ends here and is logged, so restarts stay honest. */
    fun startRun(info: WordRunInfo) {
        if (busy) return
        aim = -1
        stopFx()
        if (info.mode != WordMode.DAILY) memory.category = info.category
        transition {
            checkpoint()
            val previous = engine?.takeIf { it.info.mode == info.mode } ?: saved(info.mode)
            if (previous != null && !previous.isOver && previous.words > 0) {
                previous.forfeit()
                watch(telemetry.checkpoint(previous))
            }
            adopt(begin(info), WordPace(0, 0, 0))
        }
    }

    /** The old engine is dropped first: its row is about to vanish and must not be written again. */
    fun resetAll(done: (Boolean) -> Unit) {
        val next = mode
        aim = -1
        stopFx()
        transition {
            engine = null
            report = null
            val ok = attempt("Stats could not be reset.") { telemetry.resetAllStats() } != null
            open(next)
            done(ok)
        }
    }

    private suspend fun saved(mode: WordMode): WordEngine? =
        attempt("The saved board could not be read, so a new run was started.") {
            // A nullable result is a normal answer here, so wrap it to tell it from a failure.
            listOf(telemetry.resume(mode))
        }?.single()

    private suspend fun open(mode: WordMode) {
        val restored = saved(mode)
        val history = restored?.let { attempt("Run history is unavailable.") { telemetry.pace(it.info.runId) } }
        adopt(restored ?: begin(fresh(mode, memory.category)), history ?: WordPace(0, 0, 0))
    }

    private fun begin(info: WordRunInfo) = WordEngine(info).also { watch(telemetry.checkpoint(it)) }

    private suspend fun adopt(game: WordEngine, history: WordPace) {
        priorBest = attempt("Best score is unavailable.") { telemetry.bestScore(game.info.mode) } ?: 0L
        best = maxOf(priorBest, game.score)
        // A resumed run that had already won its fanfare does not get another.
        bestCelebrated = game.score > priorBest
        stopFx()
        engine = game
        pace = history
        report = null
        resultsHidden = false
        aim = -1
        memory.mode = game.info.mode
        restartClock()
        refresh()
        // Only a board that is on screen makes an entrance.
        if (active && !game.isOver) {
            fx.arrive(settings.value.wordFx, settings.value.juice)
            awaitIdle()
        }
    }

    // Swipes

    /** The finger took in another letter, or gave one back. */
    fun traced() {
        feedback.play(Sfx.WORD_TICK)
        feedback.play(Haptic.GRID_TICK)
    }

    /** Hands a straight line of letters to the rules. [dragMs] is how long the finger took over it. */
    fun swipe(path: WordPath, dragMs: Long): WordSwipe {
        val game = engine ?: return WordSwipe.IGNORED
        if (busy || game.isOver || path.length < WordFairnessSpec.minSwipe) return WordSwipe.IGNORED
        bankTime()
        if (game.isOver) return WordSwipe.IGNORED
        fx.capture(game)
        val result = game.swipe(path.start, path.end)
        when (result) {
            WordSwipe.FOUND -> {
                watch(telemetry.recordFind(game, dragMs.coerceAtLeast(0)))
                pace = WordPace(pace.words + 1, pace.findMs + game.lastFind.findMs, game.falseSwipes)
                if (aim >= 0 && (game.foundCount == 0 || game.isFound(aim))) aim = -1
            }
            WordSwipe.MISS -> watch(telemetry.checkpoint(game))
            WordSwipe.REPEAT -> {
                // Already in the bank. A nod, and no playback: there is nothing new to show.
                feedback.play(Haptic.GRID_TICK)
                awaitIdle()
                return result
            }
            WordSwipe.IGNORED -> return result
        }
        fx.play(settings.value.wordFx, game.events, game.info.mode == WordMode.ZEN, settings.value.juice, record(game.score))
        refresh()
        return result
    }

    /** [score] if it has just become the first ever to beat a best worth beating, or zero. */
    private fun record(score: Long): Long {
        if (bestCelebrated || priorBest <= 0 || score <= priorBest) return 0
        bestCelebrated = true
        return score
    }

    // The idle hint

    /** A finger is on the board: nothing is pending and nothing glows until it lifts. */
    fun pressed() {
        pressing = true
        idle.cancel()
        fx.endHint()
    }

    fun released() {
        pressing = false
        awaitIdle()
    }

    /** Everything the player does ends up here. One wait begins, from the moment the board is still. */
    private fun awaitIdle() {
        fx.endHint()
        idle.restart(settings.value.swapHint, if (fx.clockMs < 0f) 0L else (fx.durationMs - fx.clockMs).toLong())
    }

    /** Lights the first letter of the first word in the bank that is still open. It gives nothing else away. */
    private fun pointOut() {
        val game = engine ?: return
        if (!fx.settled) return
        val index = game.puzzle.words.indices.firstOrNull { !game.isFound(it) } ?: return
        fx.hint(settings.value.wordFx, game.puzzle.grid, game.puzzle.words[index].path.start, settings.value.juice)
    }

    // Cipher

    /** Picks the clue the next hint is for. A second tap lets go of it. */
    fun aimAt(index: Int) {
        val game = engine ?: return
        if (game.info.mode != WordMode.CIPHER || game.isOver || game.isFound(index)) return
        aim = if (aim == index) -1 else index
        feedback.play(Haptic.GRID_TICK)
    }

    /** Whether [ability] is paid for and would still show something about the chosen clue, or about any. */
    fun affords(ability: WordAbility): Boolean {
        val game = engine ?: return false
        if (busy || !game.affords(ability)) return false
        return if (aim >= 0) game.helps(ability, aim) else game.puzzle.words.indices.any { game.helps(ability, it) }
    }

    fun useAbility(ability: WordAbility, index: Int? = aim.takeIf { it >= 0 }): Boolean {
        val game = engine ?: return false
        if (busy || game.isOver) return false
        bankTime()
        fx.capture(game)
        if (!game.use(ability, index)) {
            feedback.play(Haptic.DENIED)
            return false
        }
        // The choice was for this hint. Kept, it would lock every key the same clue has no more use for.
        aim = -1
        watch(telemetry.checkpoint(game))
        fx.play(settings.value.wordFx, game.events, juiciness = settings.value.juice)
        refresh()
        return true
    }

    fun forfeit() {
        val game = engine ?: return
        if (busy || game.isOver) return
        bankTime()
        if (game.isOver) return
        game.forfeit()
        finish(game)
    }

    private fun refresh() {
        val game = engine ?: return
        val totals = game.snapshot().totals
        hud = WordHud(game.score, game.foundCount, game.puzzle.words.size, game.words, game.wave, game.streak, game.charge,
            game.falseSwipes, totals.wordsPerMinute, totals.accuracy, pace.avgFindMs)
        best = maxOf(best, game.score)
        val reason = game.endReason
        if (reason != null && report == null) {
            report = WordRunReport(game.info, game.score, priorBest, game.score > priorBest, reason, game.words,
                game.puzzle.words.size, totals.waves, totals.wordsPerMinute, totals.accuracy, pace.avgFindMs, game.falseSwipes,
                totals.hints, totals.maxStreak, game.activePlayMs)
        }
        revision++
        syncClock()
        awaitIdle()
    }
}
