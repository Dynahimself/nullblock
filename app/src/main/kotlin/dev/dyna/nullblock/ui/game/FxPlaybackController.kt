package dev.dyna.nullblock.ui.game

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.engine.BoardView
import dev.dyna.nullblock.engine.Lines
import dev.dyna.nullblock.engine.SpecialTileType
import dev.dyna.nullblock.engine.TrayPiece
import dev.dyna.nullblock.flux.FxEvent
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Fixed-capacity particle storage. Positions and speeds are in board cells. */
internal class ParticlePool {
    val x = FloatArray(CAPACITY)
    val y = FloatArray(CAPACITY)
    val vx = FloatArray(CAPACITY)
    val vy = FloatArray(CAPACITY)
    val size = FloatArray(CAPACITY)
    val spin = FloatArray(CAPACITY)
    val bornMs = FloatArray(CAPACITY)
    val lifeMs = FloatArray(CAPACITY)
    /** A block hue, or [MOTE] for a soft spark of relief. */
    val color = IntArray(CAPACITY)
    private val pull = FloatArray(CAPACITY)
    var count = 0
        private set
    private var seed = 0x1F123BB5

    fun clear() {
        count = 0
    }

    private fun random(): Float {
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 17)
        seed = seed xor (seed shl 5)
        return (seed ushr 8) / 16777216f
    }

    /** Full pools drop the request. A celebration never costs more than [CAPACITY] squares. */
    fun burst(limit: Int, n: Int, cx: Float, cy: Float, colorId: Int, atMs: Float, speed: Float) {
        repeat(min(n, limit - count)) {
            val i = count++
            val angle = random() * 6.2832f
            val v = speed * (.35f + .65f * random())
            x[i] = cx + (random() - .5f) * .5f
            y[i] = cy + (random() - .5f) * .5f
            vx[i] = cos(angle) * v
            vy[i] = sin(angle) * v - speed * .45f
            size[i] = .1f + .13f * random()
            spin[i] = (random() - .5f) * 1.4f
            bornMs[i] = atMs
            lifeMs[i] = 200f + 130f * random()
            color[i] = colorId
            pull[i] = 26f
        }
    }

    /** Sparks that drift up and fade, instead of being thrown. */
    fun rise(limit: Int, n: Int, cx: Float, cy: Float, atMs: Float) {
        repeat(min(n, limit - count)) {
            val i = count++
            x[i] = cx + (random() - .5f) * .8f
            y[i] = cy + (random() - .5f) * .6f
            vx[i] = (random() - .5f) * .7f
            vy[i] = -.5f - .7f * random()
            size[i] = .05f + .06f * random()
            spin[i] = 0f
            bornMs[i] = atMs + 90f * random()
            lifeMs[i] = 360f + 180f * random()
            color[i] = MOTE
            pull[i] = -1.6f
        }
    }

    fun step(nowMs: Float, deltaMs: Float) {
        val dt = min(deltaMs, 34f) / 1000f
        for (i in 0 until count) {
            if (nowMs < bornMs[i] || nowMs > bornMs[i] + lifeMs[i]) continue
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
            vy[i] += pull[i] * dt
            vx[i] *= 1 - 2.2f * dt
        }
    }

    companion object {
        const val CAPACITY = 96
        const val MOTE = 8
    }
}

/**
 * Turns one finished engine action into at most [MAX_MS] of choreography, or [RELIEF_MS] for the
 * slow breath of Zen Relief. The board already holds the result: this replays what left it. All storage is allocated up front, one
 * [run] loop drives every effect, and the loop returns as soon as the last one ends, after
 * which nothing requests a frame until the next action.
 */
@Stable
class FxPlaybackController(private val feedback: GameFeedback) {
    /** Bumped once per playback. Key the effect that calls [run] with it. */
    var trigger by mutableIntStateOf(0)
        private set
    /** Playback position, or -1 at rest. Read it in draw lambdas only. */
    var clockMs by mutableFloatStateOf(-1f)
        private set
    var callout by mutableStateOf<Callout?>(null)
        private set
    var durationMs = 0f
        private set
    var intensity = FxIntensity.FULL
        private set

    // The board as it stood when the action landed, before anything was removed.
    internal val colors = ByteArray(64)
    internal val types = Array(64) { SpecialTileType.NONE }
    internal val armor = ByteArray(64)
    internal val vanishAt = FloatArray(64) { -1f }
    internal var removed = 0uL
        private set
    internal var landed = 0uL
        private set
    internal var dealt = 0
        private set
    internal var lines = Lines(0)
        private set
    internal var origin = 27
        private set
    internal var purged = 0uL
        private set
    internal var perfectAt = -1f
        private set
    /** Cells and lines that dissolve calmly instead of bursting. */
    internal var relief = 0uL
        private set
    internal var reliefLines = Lines(0)
        private set
    internal var reliefAt = -1f
        private set

    internal val markKind = IntArray(MARKS)
    internal val markCell = IntArray(MARKS)
    internal val markAt = FloatArray(MARKS)
    internal var marks = 0
        private set
    internal val particles = ParticlePool()

    private val cueAt = FloatArray(CUES)
    private val cueSfx = arrayOfNulls<Sfx>(CUES)
    private val cueHaptic = arrayOfNulls<Haptic>(CUES)
    private var cues = 0
    private var fired = 0
    private var startNanos = 0L
    private var lastNanos = 0L

    /** Call before the engine mutates. */
    fun capture(board: BoardView) {
        for (i in 0..63) {
            colors[i] = board.colorId(i)
            types[i] = board.special(i)
            armor[i] = board.armorHp(i)
        }
        reset()
    }

    fun stamp(piece: TrayPiece, row: Int, col: Int) {
        for (j in 0 until piece.def.cellCount) {
            val i = row * 8 + col + piece.def.offset(j)
            colors[i] = piece.def.colorId
            types[i] = if (j == piece.specialCell) piece.special else SpecialTileType.NONE
            armor[i] = if (types[i] == SpecialTileType.ARMOR) 2 else 0
        }
        landed = piece.def.placementMask(row, col)
        origin = (row + (piece.def.height - 1) / 2) * 8 + col + (piece.def.width - 1) / 2
    }

    /**
     * [removed] is every cell that was filled at [capture] or [stamp] and is empty now. The part of
     * it in [relief] left through Zen Relief along [reliefLines], after any lines the move cleared.
     */
    fun play(level: FxIntensity, removed: ULong, cleared: Lines, events: List<FxEvent>, perfect: Boolean,
        streak: Int, points: Long, newSlots: Int, over: Boolean, reliefLines: Lines = Lines(0), relief: ULong = 0uL) {
        this.removed = removed
        intensity = level
        lines = cleared
        dealt = newSlots
        var last = 0
        for (i in events.indices) last = max(last, events[i].wave)
        val step = if (last == 0) 0f else min(95f, 300f / last)

        for (i in 0..63) {
            if ((removed shr i) and 1uL != 0uL) vanishAt[i] = arrival(i, cleared, events, step)
        }
        if (relief != 0uL) {
            this.relief = relief
            this.reliefLines = reliefLines
            reliefAt = if (cleared.count > 0) 230f else 90f
            // From the middle outwards, like a breath.
            for (i in 0..63) if ((relief shr i) and 1uL != 0uL) {
                vanishAt[i] = reliefAt + 24f * (abs(i / 8 - 3.5f) + abs(i % 8 - 3.5f))
            }
            cue(reliefAt, Sfx.ZEN_RELIEF, Haptic.DROP)
        }
        for (index in events.indices) {
            val e = events[index]
            val at = e.wave * step
            when (e) {
                is FxEvent.NovaBlast -> {
                    mark(MARK_NOVA, e.center, at)
                    cue(at, Sfx.NOVA_BOOM, Haptic.BLAST)
                }
                is FxEvent.PrismBeam -> {
                    mark(MARK_PRISM, e.center, at)
                    cue(at, Sfx.PRISM_LASER, Haptic.COMBO)
                }
                is FxEvent.ArmorCrack -> {
                    mark(MARK_CRACK, e.cell, at)
                    cue(at + 20f, Sfx.ARMOR_CRACK, null)
                }
                is FxEvent.ArmorShatter -> {
                    mark(MARK_SHATTER, e.cell, at)
                    cue(at + 20f, Sfx.ARMOR_SHATTER, Haptic.CLEAR)
                }
                is FxEvent.AmpTrigger -> {
                    mark(MARK_AMP, e.cell, at)
                    cue(at + 60f, Sfx.AMP_CHIME, null)
                }
                is FxEvent.AbilityUsed -> {
                    purged = e.cells
                    cue(0f, Sfx.ABILITY_USE, Haptic.CLEAR)
                }
                is FxEvent.PerfectClear -> perfectAt = at + 40f
                is FxEvent.LineClearWave, is FxEvent.SurgeCharged -> Unit
            }
        }
        if (perfect && perfectAt < 0f) perfectAt = 60f

        if (landed != 0uL) cue(0f, Sfx.DROP, if (cleared.count == 0) Haptic.DROP else null)
        if (cleared.count > 0) {
            cue(24f, Sfx.clear(streak + cleared.count - 1), if (cleared.count > 1 || streak > 2) Haptic.COMBO else Haptic.CLEAR)
        }
        if (perfectAt >= 0f) cue(perfectAt, Sfx.PERFECT_CLEAR, Haptic.BLAST)
        if (over) cue(300f, Sfx.GAME_OVER, Haptic.GAME_OVER)

        if (level != FxIntensity.MINIMAL) {
            val limit = if (level == FxIntensity.FULL) ParticlePool.CAPACITY else ParticlePool.CAPACITY / 3
            scatter(limit, removed and relief.inv())
            for (n in 0..63) {
                val i = n * 27 % 64
                if ((relief shr i) and 1uL != 0uL) particles.rise(limit, 3, i % 8 + .5f, i / 8 + .5f, vanishAt[i] + 60f)
            }
            if (relief != 0uL) {
                callout = Callout("ZEN RELIEF", "BREATHING ROOM", 4f, false, CalloutTone.ZEN, reliefAt, RELIEF_MS - reliefAt)
            } else if (cleared.count > 0 || perfect) callout = describe(cleared.count, streak, points, perfect)
        }

        durationMs = when {
            relief != 0uL -> if (level == FxIntensity.MINIMAL) 260f else RELIEF_MS
            callout != null || over -> MAX_MS
            removed != 0uL || marks > 0 -> min(MAX_MS, last * step + 340f)
            newSlots != 0 -> 230f
            else -> 170f
        }
        // Position zero is drawn and heard at once, not a frame after the finger lifts.
        clockMs = 0f
        trigger++
        fire()
    }

    /** Suspends for exactly one playback. A later trigger may already own the storage on exit. */
    suspend fun run(mine: Int = trigger) {
        if (mine != trigger || durationMs <= 0f) return
        startNanos = Long.MIN_VALUE
        // One callback per playback. A new drop can reuse the buffers before
        // Compose cancels this effect, even while a frame is being dispatched.
        val tick: (Long) -> Unit = { now ->
            if (mine == trigger) {
                if (startNanos == Long.MIN_VALUE) {
                    startNanos = now
                    lastNanos = now
                }
                val elapsed = min((now - startNanos) / 1e6f, durationMs)
                particles.step(elapsed, (now - lastNanos) / 1e6f)
                lastNanos = now
                clockMs = elapsed
            }
        }
        try {
            while (mine == trigger) {
                withFrameNanos(tick)
                if (mine != trigger) return
                fire()
                if (clockMs >= durationMs) break
            }
        } finally {
            if (mine == trigger) {
                reset()
                clockMs = -1f
            }
        }
    }

    /**
     * Drops the playback on the spot, with every cue it still owed. For a board that is about to be
     * replaced or hidden: its effects must not be seen or heard over whatever comes next.
     */
    fun cancel() {
        // The running loop finds that it no longer owns the storage, and leaves without touching it.
        trigger++
        reset()
        clockMs = -1f
    }

    private fun reset() {
        vanishAt.fill(-1f)
        removed = 0uL
        landed = 0uL
        purged = 0uL
        dealt = 0
        lines = Lines(0)
        marks = 0
        cues = 0
        fired = 0
        perfectAt = -1f
        relief = 0uL
        reliefLines = Lines(0)
        reliefAt = -1f
        durationMs = 0f
        callout = null
        particles.clear()
    }

    /** The first wave that reaches a removed cell, plus travel time from that wave's source. */
    private fun arrival(cell: Int, cleared: Lines, events: List<FxEvent>, step: Float): Float {
        val row = cell / 8
        val col = cell % 8
        var best = Float.MAX_VALUE
        for (index in events.indices) {
            val e = events[index]
            if ((e.cells shr cell) and 1uL == 0uL) continue
            val at = e.wave * step
            when (e) {
                is FxEvent.ArmorShatter -> return at + 20f
                is FxEvent.NovaBlast -> best = min(best, at + 26f * distance(cell, e.center))
                is FxEvent.PrismBeam -> best = min(best, at + 11f * distance(cell, e.center))
                is FxEvent.AbilityUsed -> {
                    val isRow = (e.cells shr (row * 8)) and 0xffuL == 0xffuL
                    best = min(best, 15f * if (isRow) col else row)
                }
                is FxEvent.LineClearWave -> best = min(best, sweep(row, col))
                else -> Unit
            }
        }
        if (cleared.count > 0 && (cleared.cells shr cell) and 1uL != 0uL && events.isEmpty()) best = sweep(row, col)
        return if (best == Float.MAX_VALUE) 0f else best
    }

    private fun sweep(row: Int, col: Int) = 40f + SWEEP_MS * (abs(row - origin / 8) + abs(col - origin % 8))

    private fun distance(a: Int, b: Int) = max(abs(a / 8 - b / 8), abs(a % 8 - b % 8)).toFloat()

    private fun scatter(limit: Int, removed: ULong) {
        val blast = marks > 0
        for (m in 0 until marks) {
            val i = markCell[m]
            val n = when (markKind[m]) {
                MARK_NOVA -> limit / 8
                MARK_SHATTER -> limit / 12
                MARK_CRACK -> limit / 24
                else -> 0
            }
            particles.burst(limit, n, i % 8 + .5f, i / 8 + .5f, colors[i].toInt(), markAt[m] + 20f,
                if (markKind[m] == MARK_NOVA) 11f else 7f)
        }
        val cells = removed.countOneBits()
        if (cells == 0) return
        val each = max(1, (limit - particles.count) / cells)
        // Stride through the board so an exhausted pool still covers every cleared line.
        for (n in 0..63) {
            val i = n * 27 % 64
            if ((removed shr i) and 1uL == 0uL) continue
            particles.burst(limit, min(each, 6), i % 8 + .5f, i / 8 + .5f, colors[i].toInt(), vanishAt[i] + 30f,
                if (blast) 7f else 5.5f)
        }
    }

    private fun describe(count: Int, streak: Int, points: Long, perfect: Boolean): Callout {
        val name = when (count) {
            0, 1 -> null
            2 -> "DOUBLE"
            3 -> "TRIPLE"
            4 -> "QUADRA"
            5 -> "PENTA"
            else -> "HEXA"
        }
        val title = when {
            perfect -> "PERFECT CLEAR"
            name != null -> name
            streak >= 2 -> "STREAK ×$streak"
            else -> "+$points"
        }
        val detail = when {
            title.startsWith("+") -> ""
            streak >= 2 && !title.startsWith("STREAK") -> "STREAK ×$streak  +$points"
            else -> "+$points"
        }
        return Callout(title, detail, origin / 8 + .5f, perfect || count >= 2,
            if (perfect) CalloutTone.GOLD else CalloutTone.PLAIN)
    }

    private fun mark(kind: Int, cell: Int, at: Float) {
        if (marks == MARKS) return
        markKind[marks] = kind
        markCell[marks] = cell
        markAt[marks++] = at
    }

    /** Cues stay sorted by time. Repeats of one sound within a wave collapse into one. */
    private fun cue(at: Float, sfx: Sfx, haptic: Haptic?) {
        for (i in 0 until cues) if (cueSfx[i] == sfx && abs(cueAt[i] - at) < 40f) return
        if (cues == CUES) return
        var i = cues++
        while (i > 0 && cueAt[i - 1] > at) {
            cueAt[i] = cueAt[i - 1]
            cueSfx[i] = cueSfx[i - 1]
            cueHaptic[i] = cueHaptic[i - 1]
            i--
        }
        cueAt[i] = at
        cueSfx[i] = sfx
        cueHaptic[i] = haptic
    }

    private fun fire() {
        while (fired < cues && cueAt[fired] <= clockMs) {
            cueSfx[fired]?.let(feedback::play)
            cueHaptic[fired]?.let(feedback::play)
            fired++
        }
    }

    companion object {
        const val MAX_MS = 550f
        const val RELIEF_MS = 980f
        internal const val DISSOLVE_MS = 430f
        internal const val SWEEP_MS = 17f
        private const val MARKS = 40
        private const val CUES = 10
        internal const val MARK_NOVA = 0
        internal const val MARK_PRISM = 1
        internal const val MARK_CRACK = 2
        internal const val MARK_SHATTER = 3
        internal const val MARK_AMP = 4
    }
}
