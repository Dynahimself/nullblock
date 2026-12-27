package dev.dyna.nullblock.ui.game

import android.content.Context
import android.os.SystemClock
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
import dev.dyna.nullblock.ui.LiveSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/** Header and live-strip figures, rebuilt once per action. */
@Immutable
data class Hud(
    val score: Long = 0, val moves: Int = 0, val streak: Int = 0, val window: Int = 0, val charge: Int = 0,
    val rescue: Boolean = false, val occupancy: Int = 0, val holes: Int = 0, val roughness: Int = 0,
    val maxSquare: Int = 0, val avgThinkMs: Double = 0.0, val zenReliefs: Int = 0
)

/** [killer] is the first piece that did not fit. Only a run that ended for lack of space has one. */
@Immutable
data class RunReport(
    val info: RunInfo, val score: Long, val best: Long, val newBest: Boolean, val moves: Int, val lines: Int,
    val peakStreak: Int, val avgThinkMs: Double, val missedClears: Int, val activeMs: Long, val reason: DeathReason,
    val zenReliefs: Int, val killer: TrayPiece?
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
    feedback: GameFeedback,
    private val memory: ModeMemory,
    scope: CoroutineScope,
    clock: () -> Long = SystemClock::elapsedRealtime,
    private val today: () -> LocalDate = LocalDate::now
) : LiveSession(scope, feedback, clock) {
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
    /** The best score in this mode when the run began, and all it has to beat. Zero if there was none. */
    var priorBest by mutableLongStateOf(0L)
        private set
    /** A run passes the prior best once. One that was resumed beyond it has had its moment already. */
    internal var bestCelebrated = false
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
    private var dragStart = 0L
    private var pace = RunPace(0, 0, 0)
    private val metrics = BoardMetrics()

    val mode get() = engine?.info?.mode ?: memory.mode
    /** What the next run without a seed code gets. */
    val dealing get() = settings.value.dealing
    val staleDaily: LocalDate?
        get() = engine?.info?.dailyDate?.takeIf { it != today() }

    // Lifecycle

    fun start() {
        if (engine == null && !busy) transition { open(memory.mode) }
    }

    override val countdownMs: Long get() = engine?.takeIf { it.death == null }?.blitzRemainingMs ?: 0L
    override val clockFaceMs: Long get() = engine?.blitzRemainingMs ?: 0L

    override fun advance(elapsedMs: Long) {
        val game = engine?.takeIf { it.death == null } ?: return
        game.advanceActiveTime(elapsedMs)
        // A Blitz clock runs out between actions, so the ending is found here and not by a move.
        if (game.death != null) finish(game)
    }

    override fun stopFx() = fx.cancel()

    private fun finish(game: GameEngine) {
        targeting = Targeting.NONE
        watch(telemetry.checkpoint(game))
        if (active) fx.fall(game.board, settings.value.fxIntensity, settings.value.juice)
        // Leaving a Zen run is a choice, not a defeat, so it does not sound like one.
        val chosen = game.info.mode == GameMode.ZEN
        feedback.play(if (chosen) Sfx.ZEN_RELIEF else Sfx.GAME_OVER)
        feedback.play(if (chosen) Haptic.CLEAR else Haptic.GAME_OVER)
        refresh()
    }

    override fun checkpoint() {
        bankTime()
        engine?.let { watch(telemetry.checkpoint(it)) }
    }

    // Runs

    fun switchMode(next: GameMode) {
        if (engine?.info?.mode == next || busy) return
        targeting = Targeting.NONE
        fx.cancel()
        transition {
            checkpoint()
            open(next)
        }
    }

    fun fresh(mode: GameMode): RunInfo =
        if (mode == GameMode.PURE_DAILY) RunInfo.daily(today())
        else RunInfo(mode, SeedCode.random(), dealing = dealing)

    fun playAgain() = startRun(fresh(mode))

    fun replay(info: RunInfo) = startRun(RunInfo(info.mode, info.seed, info.dailyDate, dealing = info.dealing))

    fun replay(run: RunSummaryItem) =
        startRun(RunInfo(run.mode, SeedCode.decode(run.seedCode), run.dailyDate, dealing = SeedCode.dealing(run.seedCode)))

    /** Any unfinished run in the target mode ends here and is logged, so restarts stay honest. */
    fun startRun(info: RunInfo) {
        if (busy) return
        targeting = Targeting.NONE
        fx.cancel()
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
        fx.cancel()
        transition {
            engine = null
            report = null
            val ok = attempt("Stats could not be reset.") { telemetry.resetAllStats() } != null
            open(next)
            done(ok)
        }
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
        priorBest = attempt("Best score is unavailable.") { telemetry.bestScore(game.info.mode) } ?: 0L
        best = maxOf(priorBest, game.score)
        bestCelebrated = game.score > priorBest
        fx.cancel()
        engine = game
        pace = history
        report = null
        resultsHidden = false
        targeting = Targeting.NONE
        memory.mode = game.info.mode
        restartClock()
        refresh()
        // Only a board that is on screen makes an entrance, and only one that still has moves in it.
        if (active && game.death == null) fx.rise(game.board, settings.value.fxIntensity, settings.value.juice)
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
            move.perfect, game.comboStreak, move.points, if (refilled) 7 else 0, game.death != null,
            move.reliefLines, move.reliefCells, settings.value.juice, passesBest(game))
        refresh()
        return true
    }

    /** True for the one move of a run that takes it past a best worth beating. A first run has nothing to beat. */
    private fun passesBest(game: GameEngine): Boolean {
        if (bestCelebrated || priorBest <= 0L || game.score <= priorBest) return false
        bestCelebrated = true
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
            game.comboStreak, game.score - earned, refreshed, game.death != null, juiceLevel = settings.value.juice,
            newBest = passesBest(game))
        refresh()
    }

    private fun refresh() {
        val game = engine ?: return
        // The before-board is irrelevant to the four shape metrics the strip shows.
        MoveAnalyzer.analyze(game.board.mask, game.board.mask, PieceCatalog.dealt[0], 0, metrics)
        hud = Hud(game.score, game.moves, game.comboStreak, game.streakMovesRemaining, game.charge,
            game.isSurgeRescueRequired, metrics.occupancyCount, metrics.isolatedHoles, metrics.surfaceRoughness,
            metrics.maxEmptySquare, pace.avgThinkMs, game.zenReliefs)
        best = maxOf(best, game.score)
        val death = game.death
        if (death != null && report == null) {
            val totals = game.snapshot().totals
            report = RunReport(game.info, game.score, priorBest, game.score > priorBest, game.moves, totals.lines,
                totals.maxStreak, pace.avgThinkMs, pace.missedClears, game.activePlayMs, death.reason, game.zenReliefs,
                death.blocked.firstOrNull().takeIf { death.reason == DeathReason.NO_SPACE })
        }
        revision++
        syncClock()
    }

    companion object {
        fun lineOf(axis: Axis, index: Int): ULong =
            if (axis == Axis.ROW) BoardBitmask.row(index) else BoardBitmask.col(index)
    }
}
