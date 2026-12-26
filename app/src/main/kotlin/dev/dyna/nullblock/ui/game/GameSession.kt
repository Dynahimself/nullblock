package dev.dyna.nullblock.ui.game

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.telemetry.BoardMetrics
import dev.dyna.nullblock.telemetry.MoveAnalyzer
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.telemetry.RunPace
import dev.dyna.nullblock.telemetry.RunSummaryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Header and live-strip figures, rebuilt once per action. */
@Immutable
data class Hud(
    val score: Long = 0, val moves: Int = 0, val streak: Int = 0, val window: Int = 0, val charge: Int = 0,
    val rescue: Boolean = false, val occupancy: Int = 0, val holes: Int = 0, val roughness: Int = 0,
    val maxSquare: Int = 0, val avgThinkMs: Double = 0.0
)

@Immutable
data class RunReport(
    val info: RunInfo, val score: Long, val best: Long, val newBest: Boolean, val moves: Int, val lines: Int,
    val peakStreak: Int, val avgThinkMs: Double, val missedClears: Int, val activeMs: Long, val killer: TrayPiece
)

enum class Targeting { NONE, ROTATE, PURGE }

/** Remembers which mode was open last. */
class ModeMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)
    var mode: GameMode
        get() = GameMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: GameMode.PURE
        set(value) = prefs.edit().putString("mode", value.name).apply()
}

/**
 * Main-thread owner of the live engine. Every mutation goes through here so timing,
 * telemetry, effects and feedback always happen in the same order: bank foreground time,
 * mutate, record, then animate. Outlives the activity.
 */
@Stable
class GameSession(
    private val telemetry: TelemetryRepository,
    private val settings: StateFlow<AppSettings>,
    private val feedback: GameFeedback,
    private val memory: ModeMemory,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val today: () -> LocalDate = LocalDate::now
) {
    val fx = FxPlaybackController(feedback)
    var engine by mutableStateOf<GameEngine?>(null)
        private set
    /** Bumped after every engine mutation. Draw code reads it, then reads the engine. */
    var revision by mutableIntStateOf(0)
        private set
    var hud by mutableStateOf(Hud())
        private set
    var best by mutableLongStateOf(0L)
        private set
    /** Terminal summary. [resultsHidden] lets the player study the final board. */
    var report by mutableStateOf<RunReport?>(null)
        private set
    var resultsHidden by mutableStateOf(false)
    var targeting by mutableStateOf(Targeting.NONE)
        private set
    var purgeAxis by mutableStateOf(Axis.ROW)
        private set
    var purgeIndex by mutableIntStateOf(0)
        private set
    /** One-line problem for the snackbar. Set back to null once shown. */
    var notice by mutableStateOf<String?>(null)
    /** The board is on screen in a resumed activity. Clocks run only while this holds. */
    var active by mutableStateOf(false)
        private set
    private var transitions by mutableIntStateOf(0)
    val busy get() = transitions > 0

    private var tail: Job? = null
    private var resumed = false
    private var visible = true
    private var activeSince = 0L
    private var thinkAnchor = 0L
    private var dragStart = 0L
    private var pace = RunPace(0, 0, 0)
    private var bestBefore = 0L
    private val metrics = BoardMetrics()

    val mode get() = engine?.info?.mode ?: memory.mode
    val staleDaily: LocalDate?
        get() = engine?.info?.dailyDate?.takeIf { it != today() }

    // Lifecycle

    fun start() {
        if (engine == null && !busy) transition { open(memory.mode) }
    }

    fun setResumed(value: Boolean) {
        resumed = value
        refreshActive()
    }

    /** False while another tab or a full sheet covers the board. */
    fun setVisible(value: Boolean) {
        visible = value
        refreshActive()
    }

    private fun refreshActive() {
        val next = resumed && visible
        if (next == active) return
        if (next) {
            active = true
            activeSince = clock()
            thinkAnchor = activeSince
        } else {
            bankTime()
            active = false
            checkpoint()
        }
    }

    private fun bankTime() {
        if (!active) return
        val now = clock()
        val elapsed = (now - activeSince).coerceAtLeast(0)
        activeSince = now
        val game = engine?.takeIf { it.death == null } ?: return
        game.advanceActiveTime(elapsed)
        // A Blitz clock runs out between actions, so the ending is found here and not by a move.
        if (game.death != null) finish(game)
    }

    private fun finish(game: GameEngine) {
        targeting = Targeting.NONE
        watch(telemetry.checkpoint(game))
        feedback.play(Sfx.GAME_OVER)
        feedback.play(Haptic.GAME_OVER)
        refresh()
    }

    fun checkpoint() {
        bankTime()
        engine?.let { watch(telemetry.checkpoint(it)) }
    }

    private fun watch(receipt: Deferred<Unit>) {
        receipt.invokeOnCompletion { failure ->
            if (failure != null) scope.launch {
                Log.e("NullBlock", "Telemetry write failed", failure)
                notice = "This run could not be saved. Restart the app to keep recording."
            }
        }
    }

    // Runs

    fun switchMode(next: GameMode) {
        if (engine?.info?.mode == next || busy) return
        targeting = Targeting.NONE
        transition {
            checkpoint()
            open(next)
        }
    }

    fun fresh(mode: GameMode): RunInfo =
        if (mode == GameMode.PURE_DAILY) RunInfo.daily(today()) else RunInfo(mode, SeedCode.random())

    fun playAgain() = startRun(fresh(mode))

    fun replay(info: RunInfo) = startRun(RunInfo(info.mode, info.seed, info.dailyDate))

    fun replay(run: RunSummaryItem) =
        startRun(RunInfo(run.mode, SeedCode.decode(run.seedCode), run.dailyDate))

    /** Any unfinished run in the target mode ends here and is logged, so restarts stay honest. */
    fun startRun(info: RunInfo) {
        if (busy) return
        targeting = Targeting.NONE
        transition {
            checkpoint()
            val previous = engine?.takeIf { it.info.mode == info.mode } ?: saved(info.mode)
            if (previous != null && previous.death == null && previous.moves > 0) {
                previous.forfeit()
                watch(telemetry.checkpoint(previous))
            }
            adopt(begin(info), RunPace(0, 0, 0))
        }
    }

    /** The old engine is dropped first: its row is about to vanish and must not be written again. */
    fun resetAll(done: (Boolean) -> Unit) {
        val next = mode
        targeting = Targeting.NONE
        transition {
            engine = null
            report = null
            val ok = attempt("Stats could not be reset.") { telemetry.resetAllStats() } != null
            open(next)
            done(ok)
        }
    }

    private fun transition(block: suspend () -> Unit) {
        val previous = tail
        transitions++
        tail = scope.launch {
            try {
                previous?.join()
                block()
            } finally {
                transitions--
            }
        }
    }

    private suspend fun <T> attempt(message: String, block: suspend () -> T): T? = try {
        block()
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        Log.e("NullBlock", message, ex)
        notice = message
        null
    }

    private suspend fun saved(mode: GameMode): GameEngine? =
        attempt("The saved board could not be read, so a new run was started.") {
            // A nullable result is a normal answer here, so wrap it to tell it from a failure.
            listOf(telemetry.resume(mode))
        }?.single()

    private suspend fun open(mode: GameMode) {
        val restored = saved(mode)
        val history = restored?.let { attempt("Run history is unavailable.") { telemetry.pace(it.info.runId) } }
        adopt(restored ?: begin(fresh(mode)), history ?: RunPace(0, 0, 0))
    }

    private fun begin(info: RunInfo) = GameEngine(info).also { watch(telemetry.checkpoint(it)) }

    private suspend fun adopt(game: GameEngine, history: RunPace) {
        bestBefore = attempt("Best score is unavailable.") { telemetry.bestScore(game.info.mode) } ?: 0L
        best = maxOf(bestBefore, game.score)
        engine = game
        pace = history
        report = null
        resultsHidden = false
        targeting = Targeting.NONE
        memory.mode = game.info.mode
        activeSince = clock()
        thinkAnchor = activeSince
        refresh()
    }

    // Moves

    fun canGrab(slot: Int): Boolean {
        val game = engine ?: return false
        return active && !busy && game.death == null && targeting == Targeting.NONE && game.piece(slot) != null
    }

    fun grab(slot: Int): TrayPiece? {
        if (!canGrab(slot)) return null
        dragStart = clock()
        feedback.play(Sfx.PICKUP)
        feedback.play(Haptic.PICKUP)
        return engine?.piece(slot)
    }

    fun hover() {
        feedback.play(Sfx.GRID_TICK)
        feedback.play(Haptic.GRID_TICK)
    }

    fun drop(slot: Int, row: Int, col: Int, switches: Int): Boolean {
        val game = engine ?: return false
        val piece = game.piece(slot) ?: return false
        if (busy || game.death != null || !game.board.canPlace(piece.def, row, col)) return false
        val now = clock()
        bankTime()
        if (game.death != null) return false
        fx.capture(game.board)
        fx.stamp(piece, row, col)
        val before = game.board.mask.bits or piece.def.placementMask(row, col)
        check(game.place(slot, row, col))
        val think = (dragStart - thinkAnchor).coerceAtLeast(0)
        watch(telemetry.recordMove(game, MoveTiming(think, (now - dragStart).coerceAtLeast(0), switches)))
        val move = game.lastMove
        pace = RunPace(pace.moves + 1, pace.thinkMs + think, pace.missedClears + if (move.metrics.missedClear) 1 else 0)
        thinkAnchor = now
        val refilled = game.piece(slot) != null
        fx.play(settings.value.fxIntensity, before and game.board.mask.bits.inv(), move.lines, game.events,
            move.perfect, game.comboStreak, move.points, if (refilled) 7 else 0, game.death != null)
        refresh()
        return true
    }

    // Surge

    fun affords(ability: Ability): Boolean {
        val game = engine ?: return false
        return game.info.mode == GameMode.FLUX && game.death == null && !busy && game.charge >= ability.cost
    }

    fun rotatable(slot: Int): Boolean {
        val def = engine?.piece(slot)?.def ?: return false
        return def.rotate90Cw() !== def
    }

    val canRotate get() = affords(Ability.ROTATE) && (0..2).any(::rotatable)
    val canPurge get() = affords(Ability.PURGE) && engine?.board?.mask?.bits != 0uL
    val canReroll get() = affords(Ability.REROLL)

    fun aim(next: Targeting) {
        val allowed = when (next) {
            Targeting.NONE -> true
            Targeting.ROTATE -> canRotate
            Targeting.PURGE -> canPurge
        }
        if (!allowed || targeting == next) return
        if (next == Targeting.PURGE) aimPurge(purgeAxis)
        targeting = next
        if (next != Targeting.NONE) feedback.play(Haptic.PICKUP)
    }

    /** Starts on the fullest line of the axis, which is nearly always the one wanted. */
    fun aimPurge(axis: Axis) {
        purgeAxis = axis
        purgeIndex = (0..7).maxBy { fill(axis, it) }
    }

    /** Empty lines are not targets. */
    fun selectPurge(index: Int) {
        if (index !in 0..7 || index == purgeIndex) return
        if (fill(purgeAxis, index) == 0) return
        purgeIndex = index
        hover()
    }

    fun fill(axis: Axis, index: Int): Int = (lineOf(axis, index) and (engine?.board?.mask?.bits ?: 0uL)).countOneBits()

    fun firePurge() = ability(refreshed = 0) { purge(purgeAxis, purgeIndex) }

    fun rotate(slot: Int) {
        if (!rotatable(slot)) {
            feedback.play(Haptic.DENIED)
            return
        }
        ability(refreshed = 1 shl slot) { rotate(slot) }
    }

    fun reroll() {
        var slots = 0
        for (i in 0..2) if (engine?.piece(i) != null) slots = slots or (1 shl i)
        ability(slots) { reroll() }
    }

    fun forfeit() {
        val game = engine ?: return
        if (game.death != null) return
        bankTime()
        if (game.death != null) return
        game.forfeit()
        finish(game)
    }

    private inline fun ability(refreshed: Int, act: GameEngine.() -> Boolean) {
        val game = engine ?: return
        if (busy || game.death != null) return
        bankTime()
        val before = game.board.mask.bits
        val earned = game.score
        fx.capture(game.board)
        if (!game.act()) {
            feedback.play(Haptic.DENIED)
            return
        }
        watch(telemetry.checkpoint(game))
        targeting = Targeting.NONE
        // A new tray is a new problem. Turning a piece or clearing a line is still the same thought.
        if (refreshed.countOneBits() > 1) thinkAnchor = clock()
        val perfect = before != 0uL && game.board.mask.bits == 0uL
        fx.play(settings.value.fxIntensity, before and game.board.mask.bits.inv(), Lines(0), game.events, perfect,
            game.comboStreak, game.score - earned, refreshed, game.death != null)
        refresh()
    }

    private fun refresh() {
        val game = engine ?: return
        // The before-board is irrelevant to the four shape metrics the strip shows.
        MoveAnalyzer.analyze(game.board.mask, game.board.mask, PieceCatalog.dealt[0], 0, metrics)
        hud = Hud(game.score, game.moves, game.comboStreak, game.streakMovesRemaining, game.charge,
            game.isSurgeRescueRequired, metrics.occupancyCount, metrics.isolatedHoles, metrics.surfaceRoughness,
            metrics.maxEmptySquare, pace.avgThinkMs)
        best = maxOf(best, game.score)
        val death = game.death
        if (death != null && report == null) {
            val totals = game.snapshot().totals
            report = RunReport(game.info, game.score, bestBefore, game.score > bestBefore, game.moves, totals.lines,
                totals.maxStreak, pace.avgThinkMs, pace.missedClears, game.activePlayMs, death.blocked.first())
        }
        revision++
    }

    companion object {
        fun lineOf(axis: Axis, index: Int): ULong =
            if (axis == Axis.ROW) BoardBitmask.row(index) else BoardBitmask.col(index)
    }
}
