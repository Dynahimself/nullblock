package dev.dyna.nullblock.ui.crystal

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
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.CrystalTelemetryRepository
import dev.dyna.nullblock.engine.SeedCode
import dev.dyna.nullblock.telemetry.CrystalPace
import dev.dyna.nullblock.telemetry.CrystalRunSummary
import dev.dyna.nullblock.telemetry.MoveTiming
import dev.dyna.nullblock.ui.LiveSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

/** Header, badge and live-strip figures, rebuilt once per action. */
@Immutable
data class CrystalHud(
    val score: Long = 0, val moves: Int = 0, val movesLeft: Int? = null, val maxDepth: Int = 0, val charge: Int = 0,
    val validSwaps: Int = 0, val beams: Int = 0, val novas: Int = 0, val prisms: Int = 0, val megaCombos: Int = 0,
    val missedCrafts: Int = 0, val avgThinkMs: Double = 0.0
) {
    val crafted get() = beams + novas + prisms
}

@Immutable
data class CrystalRunReport(
    val info: CrystalRunInfo, val score: Long, val best: Long, val newBest: Boolean, val reason: CrystalEndReason,
    val moves: Int, val crystals: Int, val maxDepth: Int, val specials: Int, val megaCombos: Int, val avgThinkMs: Double,
    val missedCrafts: Int, val activeMs: Long,
    /** How long the last chain still has to play before the results may cover it. */
    val revealMs: Int
)

/** What the next tap on the board does. */
enum class CrystalAim { NONE, SHATTER, TRANSMUTE }

/** Remembers which crystal mode was open last. */
class CrystalModeMemory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("session", Context.MODE_PRIVATE)
    var mode: CrystalMode
        get() = CrystalMode.entries.firstOrNull { it.name == prefs.getString("crystal_mode", null) } ?: CrystalMode.CLASSIC
        set(value) = prefs.edit().putString("crystal_mode", value.name).apply()
}

/**
 * The crystal twin of GameSession, with the same order for every mutation: bank foreground time,
 * mutate, record, then animate. Main thread only. Outlives the activity.
 */
@Stable
class CrystalSession(
    private val telemetry: CrystalTelemetryRepository,
    private val settings: StateFlow<AppSettings>,
    feedback: GameFeedback,
    private val memory: CrystalModeMemory,
    scope: CoroutineScope,
    clock: () -> Long = SystemClock::elapsedRealtime,
    private val today: () -> LocalDate = LocalDate::now
) : LiveSession(scope, feedback, clock) {
    val fx = CrystalFxController(feedback)
    var engine by mutableStateOf<CrystalEngine?>(null)
        private set
    /** Bumped after every engine mutation. Draw code reads it, then reads the engine. */
    var revision by mutableIntStateOf(0)
        private set
    var hud by mutableStateOf(CrystalHud())
        private set
    var best by mutableLongStateOf(0L)
        private set
    /** Terminal summary. [resultsHidden] lets the player study the final board. */
    var report by mutableStateOf<CrystalRunReport?>(null)
        private set
    var resultsHidden by mutableStateOf(false)
    var aim by mutableStateOf(CrystalAim.NONE)
        private set
    /** What Transmute makes, or null to let the rules pick the widest blast for the cell. */
    var transmuteTo by mutableStateOf<CrystalSpecial?>(null)

    private var touchedAt = -1L
    private var pace = CrystalPace(0, 0, 0)
    private var bestBefore = 0L
    private val swaps = CrystalSwaps()

    val mode get() = engine?.info?.mode ?: memory.mode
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
        if (game.isOver) finish(game)
    }

    override fun stopFx() = fx.cancel()

    override fun onHidden() {
        stopFx()
        touchedAt = -1
    }

    private fun finish(game: CrystalEngine) {
        aim = CrystalAim.NONE
        watch(telemetry.checkpoint(game))
        // Leaving a Zen run is a choice, not a defeat, so it does not sound like one.
        val chosen = game.info.mode == CrystalMode.ZEN
        feedback.play(if (chosen) Sfx.ZEN_RELIEF else Sfx.GAME_OVER)
        feedback.play(if (chosen) Haptic.CLEAR else Haptic.GAME_OVER)
        refresh()
    }

    override fun checkpoint() {
        bankTime()
        engine?.let { watch(telemetry.checkpoint(it)) }
    }

    // Runs

    fun switchMode(next: CrystalMode) {
        if (engine?.info?.mode == next || busy) return
        aim = CrystalAim.NONE
        fx.cancel()
        transition {
            checkpoint()
            open(next)
        }
    }

    fun fresh(mode: CrystalMode): CrystalRunInfo =
        if (mode == CrystalMode.DAILY) CrystalRunInfo.daily(today()) else CrystalRunInfo(mode, SeedCode.random())

    fun playAgain() = startRun(fresh(mode))

    fun replay(info: CrystalRunInfo) = startRun(CrystalRunInfo(info.mode, info.seed, info.dailyDate))

    fun replay(run: CrystalRunSummary) =
        startRun(CrystalRunInfo(run.mode, SeedCode.decode(run.seedCode), run.dailyDate))

    /** Any unfinished run in the target mode ends here and is logged, so restarts stay honest. */
    fun startRun(info: CrystalRunInfo) {
        if (busy) return
        aim = CrystalAim.NONE
        fx.cancel()
        transition {
            checkpoint()
            val previous = engine?.takeIf { it.info.mode == info.mode } ?: saved(info.mode)
            if (previous != null && !previous.isOver && previous.moves > 0) {
                previous.forfeit()
                watch(telemetry.checkpoint(previous))
            }
            adopt(begin(info), CrystalPace(0, 0, 0))
        }
    }

    /** The old engine is dropped first: its row is about to vanish and must not be written again. */
    fun resetAll(done: (Boolean) -> Unit) {
        val next = mode
        aim = CrystalAim.NONE
        fx.cancel()
        transition {
            engine = null
            report = null
            val ok = attempt("Stats could not be reset.") { telemetry.resetAllStats() } != null
            open(next)
            done(ok)
        }
    }

    private suspend fun saved(mode: CrystalMode): CrystalEngine? =
        attempt("The saved board could not be read, so a new run was started.") {
            // A nullable result is a normal answer here, so wrap it to tell it from a failure.
            listOf(telemetry.resume(mode))
        }?.single()

    private suspend fun open(mode: CrystalMode) {
        val restored = saved(mode)
        val history = restored?.let { attempt("Run history is unavailable.") { telemetry.pace(it.info.runId) } }
        adopt(restored ?: begin(fresh(mode)), history ?: CrystalPace(0, 0, 0))
    }

    private fun begin(info: CrystalRunInfo) = CrystalEngine(info).also { watch(telemetry.checkpoint(it)) }

    private suspend fun adopt(game: CrystalEngine, history: CrystalPace) {
        bestBefore = attempt("Best score is unavailable.") { telemetry.bestScore(game.info.mode) } ?: 0L
        best = maxOf(bestBefore, game.score)
        fx.cancel()
        engine = game
        pace = history
        report = null
        resultsHidden = false
        aim = CrystalAim.NONE
        touchedAt = -1
        memory.mode = game.info.mode
        restartClock()
        refresh()
    }

    // Moves

    /** The first touch of a turn. Later touches of the same turn do not move it. */
    fun touch() {
        if (touchedAt < 0) touchedAt = clock()
    }

    /** A gem was chosen, or the choice moved. */
    fun picked() {
        feedback.play(Sfx.GRID_TICK)
        feedback.play(Haptic.GRID_TICK)
    }

    fun timing(switches: Int): MoveTiming {
        val now = clock()
        val first = if (touchedAt < 0) now else touchedAt
        return MoveTiming((first - thinkAnchor).coerceAtLeast(0), (now - first).coerceAtLeast(0), switches)
    }

    /**
     * Trades two neighbours. A swap that matches nothing changes nothing, but it is always answered:
     * the pair springs back. [lead] is the share of the move the finger has already done.
     */
    fun swap(from: Int, to: Int, timing: MoveTiming, lead: Float = 0f): Boolean {
        val game = engine ?: return false
        if (busy || game.isOver || !Grid.adjacent(from, to)) return false
        val level = settings.value.crystalFx
        if (!game.board.isValidSwap(from, to)) {
            fx.capture(game.board)
            fx.refuse(level, from, to)
            return false
        }
        bankTime()
        if (game.isOver) return false
        fx.capture(game.board)
        check(game.swap(from, to))
        watch(telemetry.recordMove(game, timing))
        pace = CrystalPace(pace.moves + 1, pace.thinkMs + timing.thinkMs,
            pace.missedCrafts + if (game.lastMove.metrics.missedSpecialCraft) 1 else 0)
        fx.play(level, game.events, game.isOver, lead)
        settleClock()
        refresh()
        return true
    }

    /** Thinking starts when the board has stopped moving, not when the finger let go. */
    private fun settleClock() {
        touchedAt = -1
        thinkAnchor = clock() + minOf(fx.settleMs, CrystalFxController.MAX_SETTLE_MS).toLong()
    }

    // Arcane

    fun affords(ability: CrystalAbility) = !busy && engine?.affords(ability) == true

    /** Arms an ability, or stands down with [CrystalAim.NONE]. */
    fun aimAt(next: CrystalAim) {
        val allowed = when (next) {
            CrystalAim.NONE -> true
            CrystalAim.SHATTER -> affords(CrystalAbility.SHATTER)
            CrystalAim.TRANSMUTE -> affords(CrystalAbility.TRANSMUTE)
        }
        if (!allowed || aim == next) return
        aim = next
        if (next != CrystalAim.NONE) feedback.play(Haptic.PICKUP)
    }

    /** Fires whatever is armed at [cell]. */
    fun strike(cell: Int): Boolean = when (aim) {
        CrystalAim.NONE -> false
        CrystalAim.SHATTER -> shatter(cell)
        CrystalAim.TRANSMUTE -> transmute(cell, transmuteTo)
    }

    fun shatter(cell: Int): Boolean = ability { shatter(cell) }.also { if (it) settleClock() }

    fun transmute(cell: Int, special: CrystalSpecial? = null): Boolean = ability { transmute(cell, special) }

    fun forfeit() {
        val game = engine ?: return
        if (game.isOver) return
        bankTime()
        if (game.isOver) return
        game.forfeit()
        finish(game)
    }

    private inline fun ability(act: CrystalEngine.() -> Boolean): Boolean {
        val game = engine ?: return false
        if (busy || game.isOver) return false
        bankTime()
        fx.capture(game.board)
        if (!game.act()) {
            // Still armed: a special cannot be transmuted, but its neighbour can.
            feedback.play(Haptic.DENIED)
            return false
        }
        watch(telemetry.checkpoint(game))
        aim = CrystalAim.NONE
        fx.play(settings.value.crystalFx, game.events, game.isOver)
        refresh()
        return true
    }

    private fun refresh() {
        val game = engine ?: return
        val totals = game.snapshot().totals
        hud = CrystalHud(game.score, game.moves, game.movesRemaining, totals.maxDepth, game.charge,
            game.board.findAllValidSwaps(swaps).count, totals.beams, totals.novas, totals.prisms, totals.megaCombos,
            pace.missedCrafts, pace.avgThinkMs)
        best = maxOf(best, game.score)
        val reason = game.endReason
        if (reason != null && report == null) {
            report = CrystalRunReport(game.info, game.score, bestBefore, game.score > bestBefore, reason, game.moves,
                totals.crystals, totals.maxDepth, hud.crafted, totals.megaCombos, pace.avgThinkMs, pace.missedCrafts,
                game.activePlayMs, if (reason == CrystalEndReason.MOVES_SPENT)
                    minOf(fx.settleMs, CrystalFxController.MAX_SETTLE_MS).toInt() else 0)
        }
        revision++
        syncClock()
    }
}
