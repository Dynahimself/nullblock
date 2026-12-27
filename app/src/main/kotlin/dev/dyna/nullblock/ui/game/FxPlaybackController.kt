package dev.dyna.nullblock.ui.game

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Haptic
import dev.dyna.nullblock.audio.Sfx
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.engine.BoardView
import dev.dyna.nullblock.engine.Lines
import dev.dyna.nullblock.engine.SpecialTileType
import dev.dyna.nullblock.engine.TrayPiece
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.flux.FxEvent
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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
    /** A block hue, [FLAKE] plus one for paper, [MOTE] for a soft spark of relief or [GOLD] for a star. */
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

    /** Paper thrown towards ([aimX], [aimY]) in a loose fan, fluttering down in every hue. */
    fun toss(limit: Int, n: Int, cx: Float, cy: Float, aimX: Float, aimY: Float, atMs: Float) {
        repeat(min(n, limit - count)) {
            val i = count++
            val v = .55f + .75f * random()
            x[i] = cx
            y[i] = cy
            vx[i] = aimX * v + (random() - .5f) * 3.6f
            vy[i] = aimY * v + (random() - .5f) * 3.6f
            size[i] = .16f + .1f * random()
            spin[i] = (random() - .5f) * 2.4f
            bornMs[i] = atMs + 70f * random()
            lifeMs[i] = 400f + 170f * random()
            color[i] = FLAKE + (random() * 8).toInt().coerceAtMost(7)
            pull[i] = 15f
        }
    }

    /** Stars of gold thrown out from behind a headline [halfWidth] cells wide either way, most of them at once. */
    fun gild(limit: Int, n: Int, cx: Float, cy: Float, halfWidth: Float, atMs: Float, withinMs: Float) {
        repeat(min(n, limit - count)) {
            val i = count++
            val side = random() * 2 - 1
            val up = if (random() < .58f) -1f else 1f
            val late = it / n.toFloat()
            x[i] = cx + side * halfWidth
            y[i] = cy + up * (.25f + .35f * random())
            vx[i] = side * 4.6f + (random() - .5f) * 3f
            vy[i] = up * (2.6f + 6.2f * random())
            size[i] = .13f + .17f * random()
            spin[i] = (random() - .5f) * .8f
            bornMs[i] = atMs + withinMs * late * late
            lifeMs[i] = 380f + 260f * random()
            color[i] = GOLD
            pull[i] = 6f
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
        const val CAPACITY = 160
        const val MOTE = 8
        const val GOLD = 9
        const val FLAKE = 16
    }
}

/**
 * Turns one finished engine action into at most [MAX_MS] of choreography. Only a few things last longer: the
 * slow breath of Zen Relief, a JUICY or ARCADE clear, the curtains of ARCADE and the one new best a run can have. The
 * board already holds the result: this replays what left it. All storage is allocated up front, one [run] loop
 * drives every effect, and the loop returns as soon as the last one ends, after which nothing
 * requests a frame until the next action.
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
    internal var juice = BlockJuice.of(JuiceLevel.LIVELY, FxIntensity.FULL)
        private set
    private var settling by mutableLongStateOf(0L)
    /**
     * Tiles still settling after a drop. The board leaves their cells open and the effects draw them, so
     * the board itself is recorded once when a piece lands and once when it has come to rest.
     */
    internal val seating get() = settling.toULong()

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
    /** When this move's new best is called out, or -1. */
    internal var bestAt = -1f
        private set
    /** How hard the board is knocked, as a share of its size. */
    internal var punch = 0f
        private set
    /** The way a clear rocks the board: towards the side it happened on. */
    private var lean = 0f
    /** Tiles thrown off the board, from this move and from the one before it. */
    internal val toss = TileToss()
    /** How far each tile beside a landing is shoved, in cells, and when the shove reaches it. */
    internal val shoveX = FloatArray(64)
    internal val shoveY = FloatArray(64)
    internal val shoveAt = FloatArray(64)
    private var standing = 0uL
    /** Where the piece was let go, in cells from where it lands. */
    private var thrownX = 0f
    private var thrownY = 0f
    private var carriedX = 0f
    private var carriedY = 0f
    /** The tray slot whose piece has just been turned on its plate, or -1. */
    internal var turned = -1
        private set
    /** When the board starts to take its bow, or -1. The rise at the start of a run is its twin. */
    internal var bowAt = -1f
        private set
    internal var rising = false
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

    /** Call before the engine mutates. Tiles already in the air stay there. */
    fun capture(board: BoardView) {
        toss.rebase(max(0f, clockMs))
        standing = board.mask.bits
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
        standing = standing or landed
        origin = (row + (piece.def.height - 1) / 2) * 8 + col + (piece.def.width - 1) / 2
    }

    /** The hand lets go [dx], [dy] cells from where the piece is about to land. Call before the drop. */
    fun letGo(dx: Float, dy: Float) {
        carriedX = dx.coerceIn(-1.5f, 1.5f)
        carriedY = dy.coerceIn(-1.5f, 1.5f)
    }

    /** What is left of the way from the hand to the board at [now], in cells. */
    internal fun glideX(now: Float) = thrownX * away(now)
    internal fun glideY(now: Float) = thrownY * away(now)
    private fun away(now: Float): Float {
        if (now >= juice.glideMs) return 0f
        val left = 1 - now / juice.glideMs
        return left * left
    }

    /**
     * [removed] is every cell that was filled at [capture] or [stamp] and is empty now. The part of
     * it in [relief] left through Zen Relief along [reliefLines], after any lines the move cleared.
     * [newBest] marks the one move of a run that takes it past the best score there was.
     */
    fun play(level: FxIntensity, removed: ULong, cleared: Lines, events: List<FxEvent>, perfect: Boolean,
        streak: Int, points: Long, newSlots: Int, over: Boolean, reliefLines: Lines = Lines(0), relief: ULong = 0uL,
        juiceLevel: JuiceLevel = JuiceLevel.LIVELY, newBest: Boolean = false) {
        this.removed = removed
        intensity = level
        juice = BlockJuice.of(juiceLevel, level)
        val rich = level != FxIntensity.MINIMAL
        lines = cleared
        dealt = newSlots
        thrownX = if (juice.glideMs > 0f) carriedX else 0f
        thrownY = if (juice.glideMs > 0f) carriedY else 0f
        carriedX = 0f
        carriedY = 0f
        if (juice.toss == 0f) toss.clear()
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
        // After the clear has had its say, and before anything that could crowd it out of the cues.
        if (newBest) cue(if (cleared.count > 0) 150f else 50f, Sfx.NEW_BEST, Haptic.CLEAR)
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
                    // Whoever draws this tile while it is jolted draws what is left of it.
                    armor[e.cell] = 1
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
                    if (e.ability == Ability.ROTATE && juice.dealMs > 0f) turned = e.slot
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
        // A fanfare is not cut short by the end of the run. The results are on their way in by then.
        if (over) cue(if (newBest && rich) 640f else 300f, Sfx.GAME_OVER, Haptic.GAME_OVER)

        val blasts = (0 until marks).count { markKind[it] == MARK_NOVA || markKind[it] == MARK_PRISM }
        val force = cleared.count + blasts + if (perfect) 2 else 0
        // Where tiles fly, a streak is felt as well: every step of it hits a little harder.
        val heat = if (juice.toss > 0f && force > 0) .12f * min(5, max(0, streak - 1)) else 0f
        punch = if (force == 0) 0f else juice.punch * min(2f, .7f + .3f * force + heat)
        lean = if (origin % 8 < 4) -1f else 1f
        settling = if (juice.landMs > 0f) (landed and removed.inv()).toLong() else 0L
        if (juice.shove > 0f && landed != 0uL) settling = settling or shove(standing and removed.inv() and landed.inv()).toLong()
        if (juice.toss > 0f) launch(removed and relief.inv())

        if (rich) {
            val limit = if (level == FxIntensity.FULL) juice.particles else juice.particles / 3
            if (newBest) {
                bestAt = 50f
                particles.gild(limit, juice.gold, 4f, headline(origin / 8 + .5f), 3f, bestAt + 40f, juice.bestMs * .3f)
            }
            if (cleared.count > 1 || perfect) confetti(limit)
            scatter(limit, removed and relief.inv())
            for (n in 0..63) {
                val i = n * 27 % 64
                if ((relief shr i) and 1uL != 0uL) particles.rise(limit, 3, i % 8 + .5f, i / 8 + .5f, vanishAt[i] + 60f)
            }
            callout = when {
                newBest -> Callout("NEW BEST!", when {
                    relief != 0uL -> "ZEN RELIEF"
                    cleared.count > 0 || perfect -> describe(cleared.count, streak, points, perfect).let {
                        if (it.title.startsWith("+")) it.title else "${it.title}  +$points"
                    }
                    else -> ""
                }, origin / 8 + .5f, true, CalloutTone.GOLD, bestAt, juice.bestMs - bestAt)
                relief != 0uL -> Callout("ZEN RELIEF", "BREATHING ROOM", 4f, false, CalloutTone.ZEN, reliefAt, RELIEF_MS - reliefAt)
                cleared.count > 0 || perfect -> describe(cleared.count, streak, points, perfect)
                else -> null
            }
        }

        durationMs = when {
            newBest && rich -> max(juice.bestMs, if (relief != 0uL) RELIEF_MS else 0f)
            relief != 0uL -> if (rich) RELIEF_MS else 260f
            callout != null -> juice.clearMs
            over -> MAX_MS
            removed != 0uL || marks > 0 -> min(MAX_MS, last * step + 340f)
            newSlots != 0 -> 230f
            else -> max(170f, juice.landMs + 5f)
        }
        if (newSlots != 0 && juice.dealMs > 0f) durationMs = max(durationMs, 2 * juice.dealMs + DEAL_MS)
        durationMs = max(durationMs, toss.untilMs)
        if (over && juice.curtain) bow(if (newBest) durationMs - 200f else BOW_MS_AFTER)
        // Position zero is drawn and heard at once, not a frame after the finger lifts.
        clockMs = 0f
        trigger++
        fire()
    }

    /**
     * The curtain rises on a run: the tiles it already has stand up one after another, a light crosses the floor
     * and the tray is dealt. The board takes a drop from the first frame on. Only where the player asked for all of it.
     */
    fun rise(board: BoardView, level: FxIntensity, juiceLevel: JuiceLevel) {
        if (!BlockJuice.of(juiceLevel, level).curtain) return
        capture(board)
        toss.clear()
        intensity = level
        juice = BlockJuice.of(juiceLevel, level)
        rising = true
        settling = standing.toLong()
        dealt = 7
        durationMs = RISE_MS
        clockMs = 0f
        trigger++
    }

    /** The run ended without a move: by the clock, or because the player had enough. */
    fun fall(board: BoardView, level: FxIntensity, juiceLevel: JuiceLevel) {
        if (!BlockJuice.of(juiceLevel, level).curtain) return
        capture(board)
        intensity = level
        juice = BlockJuice.of(juiceLevel, level)
        durationMs = toss.untilMs
        bow(0f)
        clockMs = 0f
        trigger++
    }

    /** From [at] on every tile that is left hops once, row after row from the bottom up. */
    private fun bow(at: Float) {
        bowAt = at
        durationMs = max(durationMs, at + BOW_MS)
    }

    /** How long the results wait for this playback, beyond the moment they always leave the board. */
    val encoreMs get() = if (clockMs < 0f) 0 else if (bowAt >= 0f) (durationMs - 420f).toInt().coerceAtLeast(0) else if (bestAt >= 0f) durationMs.toInt() else 0

    /** Sends every tile in [cells] flying as its wave reaches it: away from the nearest blast, or from the piece. */
    private fun launch(cells: ULong) {
        for (i in 0..63) {
            if ((cells shr i) and 1uL == 0uL) continue
            var from = origin
            var near = Float.MAX_VALUE
            for (m in 0 until marks) if (markKind[m] == MARK_NOVA || markKind[m] == MARK_PRISM) {
                val far = distance(i, markCell[m])
                if (far < near) {
                    near = far
                    from = markCell[m]
                }
            }
            toss.add(i, colors[i], types[i], armor[i], from % 8, from / 8, vanishAt[i], juice.toss)
        }
    }

    /** The jolt of a landing, out to two cells from the piece. Returns which of [cells] feel it. */
    private fun shove(cells: ULong): ULong {
        var felt = 0uL
        for (i in 0..63) {
            if ((cells shr i) and 1uL == 0uL) continue
            var near = 9f
            var hit = i
            for (j in 0..63) if ((landed shr j) and 1uL != 0uL) {
                val dx = (i % 8 - j % 8).toFloat()
                val dy = (i / 8 - j / 8).toFloat()
                val far = sqrt(dx * dx + dy * dy)
                if (far < near) {
                    near = far
                    hit = j
                }
            }
            if (near > 2.3f) continue
            val strength = juice.shove / (near * near)
            shoveX[i] = (i % 8 - hit % 8) / near * strength
            shoveY[i] = (i / 8 - hit / 8) / near * strength
            shoveAt[i] = 26f * (near - 1)
            felt = felt or (1uL shl i)
        }
        return felt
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
                if (bowAt >= 0f && elapsed >= bowAt) settling = (standing and removed.inv()).toLong()
                else if (settling != 0L && !rising && elapsed >= juice.landMs) settling = 0L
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
                toss.clear()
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
        toss.clear()
        carriedX = 0f
        carriedY = 0f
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
        bestAt = -1f
        punch = 0f
        thrownX = 0f
        thrownY = 0f
        turned = -1
        bowAt = -1f
        rising = false
        settling = 0L
        relief = 0uL
        reliefLines = Lines(0)
        reliefAt = -1f
        durationMs = 0f
        callout = null
        particles.clear()
    }

    /** How much larger the board is than itself at [now], as a share. Zero at rest. */
    internal fun knock(now: Float) = if (punch == 0f) 0f else punch * BlockJuice.knock(now - PUNCH_AT)

    /** How far the board is rocked at [now], in degrees. Zero at rest, and always below ARCADE. */
    internal fun rock(now: Float) =
        if (punch == 0f || juice.rock == 0f) 0f else lean * juice.rock * punch / juice.punch * BlockJuice.knock(now - PUNCH_AT)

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

    /** From every corner towards the middle. The upper two throw flatter, since paper falls anyway. */
    private fun confetti(limit: Int) {
        for (corner in 0..3) {
            val right = corner % 2 == 1
            val low = corner > 1
            particles.toss(limit, juice.confetti, if (right) 7.9f else .1f, if (low) 7.9f else .1f, if (right) -9f else 9f,
                if (low) -12f else 2f, 40f)
        }
    }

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
            particles.burst(limit, min(each, juice.perTile), i % 8 + .5f, i / 8 + .5f, colors[i].toInt(), vanishAt[i] + 30f,
                if (blast) max(7f, juice.throwSpeed) else juice.throwSpeed)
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
            if (perfect) CalloutTone.GOLD else CalloutTone.PLAIN, lifeMs = juice.clearMs)
    }

    /** Where a headline really lands: the board's edge holds it back. */
    private fun headline(row: Float) = row.coerceIn(1.1f, 6.9f)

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
        /** The rise at the start of a run, and the bow at its end, which waits until the last piece has been seen to land. */
        internal const val RISE_MS = 560f
        internal const val BOW_MS = 620f
        private const val BOW_MS_AFTER = 300f
        /** One piece on its way to the tray. */
        internal const val DEAL_MS = 320f
        internal const val DISSOLVE_MS = 430f
        internal const val SWEEP_MS = 17f
        /** The board is hit as the first tiles go. */
        internal const val PUNCH_AT = 24f
        private const val MARKS = 40
        private const val CUES = 12
        internal const val MARK_NOVA = 0
        internal const val MARK_PRISM = 1
        internal const val MARK_CRACK = 2
        internal const val MARK_SHATTER = 3
        internal const val MARK_AMP = 4
    }
}
