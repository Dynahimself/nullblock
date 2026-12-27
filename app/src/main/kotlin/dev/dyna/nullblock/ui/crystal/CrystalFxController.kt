package dev.dyna.nullblock.ui.crystal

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
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.ui.game.Callout
import dev.dyna.nullblock.ui.game.CalloutTone
import dev.dyna.nullblock.ui.game.scatter
import dev.dyna.nullblock.ui.grouped
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Fixed-capacity splinters and twinkles. Positions and speeds are in board cells. */
internal class ShardPool {
    val x = FloatArray(CAPACITY)
    val y = FloatArray(CAPACITY)
    private val vx = FloatArray(CAPACITY)
    private val vy = FloatArray(CAPACITY)
    val size = FloatArray(CAPACITY)
    val spin = FloatArray(CAPACITY)
    val bornMs = FloatArray(CAPACITY)
    val lifeMs = FloatArray(CAPACITY)
    val color = IntArray(CAPACITY)
    /** Twinkles hang and fade. Splinters fly and fall. */
    val twinkle = BooleanArray(CAPACITY)
    var count = 0
        private set
    private var seed = 0x2F6E2B1

    fun clear() {
        count = 0
    }

    private fun random(): Float {
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 17)
        seed = seed xor (seed shl 5)
        return (seed ushr 8) / 16777216f
    }

    /** A full pool drops the request, so the busiest chain costs no more than [limit] shapes. [hang] stretches their lives. */
    fun burst(limit: Int, n: Int, cx: Float, cy: Float, hue: Int, atMs: Float, speed: Float, twinkling: Boolean, hang: Float = 1f) {
        repeat(min(n, limit - count)) {
            val i = count++
            val angle = random() * 6.2832f
            val v = speed * (.35f + .65f * random())
            x[i] = cx + cos(angle) * .18f
            y[i] = cy + sin(angle) * .18f
            vx[i] = cos(angle) * v
            vy[i] = sin(angle) * v - if (twinkling) 0f else speed * .35f
            size[i] = if (twinkling) .2f + .22f * random() else .16f + .2f * random()
            spin[i] = random() * 2 - 1
            bornMs[i] = atMs + if (twinkling) 90f * random() else 0f
            lifeMs[i] = (if (twinkling) 220f + 200f * random() else 230f + 190f * random()) * hang
            color[i] = hue
            twinkle[i] = twinkling
        }
    }

    /** Twinkles sinking over the upper part of a board [width] cells wide, for a new best. Two in three are gold. */
    fun shower(n: Int, width: Int, atMs: Float) {
        repeat(min(n, CAPACITY - count)) {
            val i = count++
            x[i] = width * random()
            y[i] = width * (.62f * random() - .06f)
            // Sized and timed for eight cells. A finer board has to look the same from where the player sits.
            vx[i] = width * .15f * (random() - .5f)
            vy[i] = width * (.2f + .32f * random())
            size[i] = width * (.042f + .05f * random())
            spin[i] = random() * 2 - 1
            bornMs[i] = atMs + SHOWER_SPREAD * random()
            lifeMs[i] = SHOWER_LIFE * (.55f + .45f * random())
            color[i] = if (it % 3 == 2) EMBER else GOLD
            twinkle[i] = true
        }
    }

    fun step(nowMs: Float, deltaMs: Float) {
        val dt = min(deltaMs, 34f) / 1000f
        var i = 0
        while (i < count) {
            if (nowMs > bornMs[i] + lifeMs[i]) {
                replace(i, --count)
                continue
            }
            if (nowMs >= bornMs[i]) {
                x[i] += vx[i] * dt
                y[i] += vy[i] * dt
                if (!twinkle[i]) vy[i] += 24f * dt
                vx[i] *= 1 - 2.4f * dt
                if (twinkle[i]) vy[i] *= 1 - 2.4f * dt
            }
            i++
        }
    }

    /** Keeps what is still flying when a new playback starts its own clock at zero. */
    fun rebase(byMs: Float) {
        for (i in 0 until count) bornMs[i] -= byMs
    }

    private fun replace(i: Int, by: Int) {
        x[i] = x[by]
        y[i] = y[by]
        vx[i] = vx[by]
        vy[i] = vy[by]
        size[i] = size[by]
        spin[i] = spin[by]
        bornMs[i] = bornMs[by]
        lifeMs[i] = lifeMs[by]
        color[i] = color[by]
        twinkle[i] = twinkle[by]
    }

    companion object {
        const val CAPACITY = 160
        /** Hues of no gem. Zero and up are palette slots. */
        const val GOLD = -1
        const val EMBER = -2
        private const val SHOWER_SPREAD = 520f
        private const val SHOWER_LIFE = 860f
        const val SHOWER_MS = SHOWER_SPREAD + SHOWER_LIFE
    }
}

/** Beams, rings, arcs and showcases in flight. One slot per effect, reused as they end. */
internal class LightPool {
    val kind = IntArray(CAPACITY)
    val cell = IntArray(CAPACITY)
    val hue = IntArray(CAPACITY)
    val atMs = FloatArray(CAPACITY)
    val lifeMs = FloatArray(CAPACITY)
    /** Cells an arc reaches for. */
    val targets = LongArray(CAPACITY)
    var count = 0
        private set

    fun clear() {
        count = 0
    }

    fun add(limit: Int, kind: Int, cell: Int, hue: Int, atMs: Float, lifeMs: Float, targets: ULong = 0uL) {
        if (count >= limit) return
        val i = count++
        this.kind[i] = kind
        this.cell[i] = cell
        this.hue[i] = hue
        this.atMs[i] = atMs
        this.lifeMs[i] = lifeMs
        this.targets[i] = targets.toLong()
    }

    fun expire(nowMs: Float) {
        var i = 0
        while (i < count) {
            if (nowMs <= atMs[i] + lifeMs[i]) {
                i++
                continue
            }
            val by = --count
            kind[i] = kind[by]
            cell[i] = cell[by]
            hue[i] = hue[by]
            atMs[i] = atMs[by]
            lifeMs[i] = lifeMs[by]
            targets[i] = targets[by]
        }
    }

    fun rebase(byMs: Float) {
        for (i in 0 until count) atMs[i] -= byMs
    }

    companion object {
        const val CAPACITY = 48
        const val BEAM_H = 0
        const val BEAM_V = 1
        const val NOVA = 2
        const val ARCS = 3
        const val FORGE = 4
        const val CLEAVE = 5
        const val HYPER = 6
        const val SUPERNOVA = 7
        const val ANNIHILATE = 8
        const val STRIKE = 9
    }
}

/** What a [CrystalFxDensity] means in numbers. Durations in milliseconds at depth 1. */
internal class FxTier(val swap: Float, val wave: Float, val pop: Float, val lead: Float, val fall: Float, val show: Float,
    val shuffle: Float, val tail: Float, val shards: Int, val lights: Int, val perGem: Int, val punch: Float)

/**
 * What a [JuiceLevel] means in numbers: how much rubber there is in the gems, and how loudly the board
 * cheers. How much light it has to cheer with stays the business of [FxTier]. Distances are in cells.
 */
internal class CrystalJuice(
    /** A swap: its length against the tier's, how hard it springs past its cell, and how far the pair bows around each other. */
    val swap: Float, val spring: Float, val arc: Float,
    /** A landing: the deepest squash, the length of one wobble, and when it is over. In milliseconds. */
    val squash: Float, val wobble: Float, val rebound: Float,
    /** The breath before gems fall against the tier's, the beat after they land, and the held instant after a blast. */
    val breath: Float, val beat: Float, val stop: Float,
    /** Sparks and jolts against the tier's, how far a jolt zooms, and how much of one each cascade step adds. */
    val sparks: Float, val punch: Float, val zoom: Float, val chain: Float,
    /** Twinkles per gem of a deep cascade, how proudly a special is forged, and how far a hint leans. */
    val twinkles: Int, val forge: Float, val flare: Float, val lean: Float,
    // From here on ARCADE alone. Zero leaves the gem where it stands.
    /** How long the gems of a match take to stream into the special they forge. */
    val gather: Float = 0f,
    /** The wait between one gem of a match and the next, and how long each takes to pop against the tier's. */
    val run: Float = 0f, val pop: Float = 1f,
    /** How far a blast throws what it breaks, in cells. */
    val fling: Float = 0f,
    /** The wait between two gems falling down one column, so that they land one by one and not as a block. */
    val loose: Float = 0f,
    /** How far a shuffle swings gems out of the straight line, and its length against the tier's. */
    val swirl: Float = 0f, val shuffle: Float = 1f,
    /** How far an impact turns the board, in degrees. */
    val twist: Float = 0f,
    /** The gems rain in for a run and take a bow after one. */
    val curtain: Boolean = false)

/**
 * Plays an engine action back from its [CrystalFxEvent] list. The engine already holds the result:
 * this starts from the board before it and applies each event when its moment comes, so the picture
 * is always one the rules went through. Storage is allocated up front, one [run] loop drives it
 * all, and it returns when the last light is out. After that nothing requests a frame.
 */
@Stable
class CrystalFxController(private val feedback: GameFeedback) {
    /** Bumped once per playback. Key the effect that calls [run] with it. */
    var trigger by mutableIntStateOf(0)
        private set
    /** Playback position, or -1 at rest. Read it in draw lambdas only. */
    var clockMs by mutableFloatStateOf(-1f)
        private set
    /** The same while gems still move. It rests at -1 as soon as the board is the engine's own. */
    var boardMs by mutableFloatStateOf(-1f)
        private set
    var callout by mutableStateOf<Callout?>(null)
        private set
    /** The once-in-a-run banner. Unlike [callout] it outlives the playback that raised it, so a quick next swap cannot wipe it. */
    var cheer by mutableStateOf<Callout?>(null)
        private set
    var density = CrystalFxDensity.RICH
        private set
    /** When the last gem lands, and when the last light fades. */
    var settleMs = 0f
        private set
    var durationMs = 0f
        private set
    /** The board on screen is final, so a finger may act on what it sees. */
    val settled get() = clockMs < 0f || clockMs >= settleMs
    /** What is drawn is not the engine's board yet. Landed gems that still wobble do not count. Read it in draw lambdas only. */
    val moving get() = boardMs >= 0f && (boardMs < settleMs || refusedFrom >= 0)

    // The standing board. A hue of -1 is a gap.
    internal val hue = ByteArray(64)
    internal val kind = ByteArray(64)
    /** Where each gem started its current move, in cells from where it belongs. */
    internal val fromX = FloatArray(64)
    internal val fromY = FloatArray(64)
    internal val moveAt = FloatArray(64)
    internal val moveMs = FloatArray(64)
    internal val forgedAt = FloatArray(64)
    /** When each gem was last stopped short, how hard, and whether it came from the side. It wobbles from then on. */
    internal val joltAt = FloatArray(64)
    internal val joltBy = FloatArray(64)
    internal val joltAcross = BooleanArray(64)
    internal var falling = false
        private set
    /** The two gems of a swap while they trade places, or -1. [swapTo] was under the finger and passes in front. */
    internal var swapFrom = -1
        private set
    internal var swapTo = -1
        private set
    /** Nobody has pulled the pair yet, so it draws back a little before it goes. */
    internal var windUp = false
        private set
    // Gems on their way out. They stand until their moment, then burst.
    internal val goneHue = ByteArray(64)
    internal val goneKind = ByteArray(64)
    internal val goneAt = FloatArray(64)
    internal val goneMs = FloatArray(64)
    /** Where each is on its way to, in cells from where it stood, and how far it turns. [goneHome] ones are drawn in, others thrown. */
    internal val goneX = FloatArray(64)
    internal val goneY = FloatArray(64)
    internal val goneTurn = FloatArray(64)
    internal var goneHome = 0uL
        private set
    internal val shards = ShardPool()
    internal val lights = LightPool()
    internal var tier = tiers[density.ordinal]
        private set
    internal var juice = juices[JuiceLevel.LIVELY.ordinal]
        private set
    internal var flashAt = -1f
        private set
    /** Cells of a refused swap, or -1. */
    internal var refusedFrom = -1
        private set
    internal var refusedTo = -1
        private set
    /** The two gems an idle hint points at, or -1. */
    internal var hintFrom = -1
        private set
    internal var hintTo = -1
        private set

    private var events = emptyList<CrystalFxEvent>()
    private var at = FloatArray(64)
    private var next = 0
    private var over = false
    private var landed = true
    /** Until then the gems are drawn from here. A little longer than they move, for the wobble. */
    private var boardUntil = 0f
    /** The score to cheer once the board has landed, or zero. */
    private var record = 0L
    private var rate = 1f
    private var hurried = false
    private var punchAt = -1f
    private var punch = 0f
    private var way = 1f
    private var calloutRow = 4f
    private val heard = FloatArray(Sfx.entries.size)
    private var queued: (() -> Unit)? = null
    private var lastNanos = 0L

    /** Call before the engine mutates. Light still fading from the last action keeps fading. */
    fun capture(board: CrystalBoardView) {
        val carried = max(0f, clockMs)
        rest()
        shards.rebase(carried)
        lights.rebase(carried)
        for (i in 0..63) joltAt[i] -= carried
        cheer = cheer?.let { if (carried < it.atMs + it.lifeMs) it.copy(atMs = it.atMs - carried) else null }
        for (i in 0..63) {
            hue[i] = board.color(i).toByte()
            kind[i] = board.special(i).ordinal.toByte()
        }
    }

    /**
     * Starts the playback of [events]. [lead] is how much of the swap the finger has already done,
     * so a swiped gem continues from under it. [record] is a score that has just become the best there
     * ever was, or zero. It is cheered when the board lands, after the cascades have had their say.
     */
    fun play(level: CrystalFxDensity, events: List<CrystalFxEvent>, over: Boolean, lead: Float = 0f,
        juiciness: JuiceLevel = JuiceLevel.LIVELY, record: Long = 0L) {
        tune(level, juiciness)
        if (record > 0) this.record = record
        if (level == CrystalFxDensity.OFF) {
            shards.clear()
            lights.clear()
        }
        this.events = events
        this.over = over
        settleMs = schedule(events)
        boardUntil = settleMs + juice.rebound
        durationMs = max(settleMs + max(tier.tail, juice.rebound), cheer?.let { it.atMs + it.lifeMs } ?: 0f)
        rate = max(1f, settleMs / MAX_SETTLE_MS)
        landed = false
        begin(lead)
    }

    /** OFF is for people who want none of it, so there the gems stay stiff whatever the juice. */
    private fun tune(level: CrystalFxDensity, juiciness: JuiceLevel) {
        density = level
        tier = tiers[level.ordinal]
        juice = juices[if (level == CrystalFxDensity.OFF) 0 else juiciness.ordinal]
    }

    /**
     * A run begins and its gems rain onto the empty board, column after column. The board takes no swap before the last
     * has landed, so it is kept short, and a touch hurries it like any other fall.
     */
    fun arrive(board: CrystalBoardView, level: CrystalFxDensity, juiciness: JuiceLevel) {
        tune(level, juiciness)
        if (!juice.curtain) return
        capture(board)
        falling = true
        for (i in 0..63) {
            val start = (7 - i / 8) * RAIN_ROW + i % 8 * RAIN_COLUMN
            move(i, 0f, -8f, start, RAIN_MS)
            jolt(i, juice.squash * .8f, start + RAIN_MS, false)
            settleMs = max(settleMs, start + RAIN_MS)
        }
        boardUntil = settleMs + juice.rebound
        durationMs = boardUntil
        landed = false
        begin(0f)
    }

    /** The clock or the player ended the run. A chain that still falls is left to finish. */
    fun bow(board: CrystalBoardView, level: CrystalFxDensity, juiciness: JuiceLevel) {
        if (!settled) return
        tune(level, juiciness)
        if (!juice.curtain) return
        capture(board)
        ovation(0f)
        durationMs = boardUntil
        begin(0f)
    }

    /** One wobble through the whole board from the bottom row up. */
    private fun ovation(now: Float) {
        for (i in 0..63) jolt(i, juice.squash, now + (7 - i / 8) * 42f + abs(i % 8 - 3.5f) * 8f, false)
        boardUntil = now + 7 * 42f + 28f + juice.rebound
        durationMs = max(durationMs, boardUntil)
    }

    /** The two gems lunge at each other, find no match and spring back. */
    fun refuse(level: CrystalFxDensity, from: Int, to: Int, juiciness: JuiceLevel = JuiceLevel.LIVELY) {
        tune(level, juiciness)
        refusedFrom = from
        refusedTo = to
        settleMs = 0f
        boardUntil = REFUSE_MS
        durationMs = max(REFUSE_MS, cheer?.let { it.atMs + it.lifeMs } ?: 0f)
        feedback.play(Sfx.CRYSTAL_INVALID)
        feedback.play(Haptic.DENIED)
        begin(0f)
    }

    /**
     * Points at two gems that may trade places: one shimmer, and then the board is still again. The
     * player asked for it by its own setting, so every density shows it. The board stays playable throughout.
     */
    fun hint(level: CrystalFxDensity, from: Int, to: Int, juiciness: JuiceLevel = JuiceLevel.LIVELY) {
        tune(level, juiciness)
        hintFrom = from
        hintTo = to
        settleMs = 0f
        boardUntil = HINT_MS
        durationMs = HINT_MS
        begin(0f)
    }

    /** The player is back, so nothing needs pointing out any more. */
    fun endHint() {
        if (hintFrom >= 0) cancel()
    }

    private fun begin(lead: Float) {
        windUp = lead <= 0f
        // Position zero is drawn and heard at once, not a frame after the finger lets go.
        clockMs = 0f
        boardMs = 0f
        trigger++
        advance(0f)
        if (lead > 0f) (events.firstOrNull() as? CrystalFxEvent.Swap)?.let {
            fromX[it.to] *= 1 - lead
            fromY[it.to] *= 1 - lead
        }
    }

    /** A touch during a chain asks for the end of it. The rest of the fall plays faster. */
    fun hurry() {
        if (!settled) hurried = true
    }

    /** Runs [action] now, or once the board has landed if that is only a moment away. */
    fun whenSettled(action: () -> Unit) {
        if (settled) action() else if (settleMs - clockMs < QUEUE_MS) queued = action
    }

    /** Suspends for exactly one playback. A later trigger may already own the storage on exit. */
    suspend fun run(mine: Int = trigger) {
        if (mine != trigger || durationMs <= 0f || clockMs < 0f) return
        lastNanos = Long.MIN_VALUE
        // One callback per playback. A new swap can reuse the storage before Compose cancels this
        // effect, even while a frame is being dispatched.
        val tick: (Long) -> Unit = { now ->
            if (mine == trigger) {
                val delta = if (lastNanos == Long.MIN_VALUE) 0f else (now - lastNanos) / 1e6f
                lastNanos = now
                val pace = if (landed) 1f else if (hurried) rate * HURRY else rate
                val elapsed = min(clockMs + delta * pace, durationMs)
                advance(elapsed)
                shards.step(elapsed, delta)
                lights.expire(elapsed)
                clockMs = elapsed
                boardMs = if (landed && elapsed >= boardUntil) -1f else elapsed
            }
        }
        try {
            while (mine == trigger) {
                withFrameNanos(tick)
                if (mine != trigger) return
                if (landed) queued?.let {
                    queued = null
                    it()
                    if (mine != trigger) return
                }
                if (clockMs >= durationMs) break
            }
        } finally {
            if (mine == trigger) stop()
        }
    }

    /**
     * Drops the playback on the spot, with every sound it still owed and any swap waiting for it. For
     * a board that is about to be replaced or hidden: nothing of it may reach whatever comes next.
     */
    fun cancel() {
        // The running loop finds that it no longer owns the storage, and leaves without touching it.
        trigger++
        stop()
    }

    /** How much longer than the fall a last board deserves to be seen, because a cheer comes after it. */
    val encoreMs get() = if (record > 0 && density != CrystalFxDensity.OFF) CHEER_MS * .6f else 0f

    /** The run is over some other way, and its results will tell of the record. */
    fun dropRecord() {
        record = 0
    }

    private fun stop() {
        rest()
        shards.clear()
        lights.clear()
        joltBy.fill(0f)
        cheer = null
        record = 0
        clockMs = -1f
        boardMs = -1f
    }

    private fun rest() {
        events = emptyList()
        next = 0
        settleMs = 0f
        durationMs = 0f
        boardUntil = 0f
        landed = true
        over = false
        falling = false
        swapFrom = -1
        swapTo = -1
        hintFrom = -1
        hintTo = -1
        rate = 1f
        hurried = false
        refusedFrom = -1
        refusedTo = -1
        flashAt = -1f
        punchAt = -1f
        punch = 0f
        calloutRow = 4f
        callout = null
        queued = null
        moveMs.fill(0f)
        fromX.fill(0f)
        fromY.fill(0f)
        forgedAt.fill(NEVER)
        goneHue.fill(-1)
        goneHome = 0uL
        heard.fill(NEVER)
    }

    // Time table

    /** Deep chains quicken as they go, so the tenth cascade is a flourish and not a wait. */
    private fun quicken(depth: Int) = max(.58f, 1f - .075f * (depth - 1))

    private fun fallMs(rows: Int, depth: Int) =
        if (density == CrystalFxDensity.OFF) tier.fall else tier.fall * sqrt(rows.toFloat()) * quicken(depth)

    /** Fills [at] and returns when the board has settled. */
    private fun schedule(events: List<CrystalFxEvent>): Float {
        if (at.size < events.size) at = FloatArray(events.size * 2)
        var step = 0f
        var last = 0f
        var held = 0f
        for (i in events.indices) {
            val e = events[i]
            val quick = quicken(e.depth)
            when (e) {
                is CrystalFxEvent.Swap -> {
                    at[i] = 0f
                    step = tier.swap * juice.swap
                    last = step
                }
                is CrystalFxEvent.GravityDrop -> {
                    at[i] = last + (tier.lead * juice.breath + held) * quick
                    held = 0f
                    var longest = 0f
                    for (cell in 0..63) longest = max(longest, lag(e, cell) + fallMs(cell / 8 - e.fromRow(cell), e.depth))
                    step = at[i] + longest
                    // Gems that burst on the frame they land were never seen to land.
                    if (i < events.lastIndex) step += juice.beat * quick
                    last = step
                }
                is CrystalFxEvent.BoardShuffle -> {
                    at[i] = step + tier.lead
                    step = at[i] + tier.shuffle * juice.shuffle
                    last = step
                }
                else -> {
                    val t = step + e.wave * tier.wave * quick
                    at[i] = t
                    var rest = e.cleared
                    while (rest != 0uL) {
                        last = max(last, t + delay(e, rest.countTrailingZeroBits()) * quick)
                        rest = rest and (rest - 1uL)
                    }
                    if (e is CrystalFxEvent.SpecialSpawn) last = max(last, t + if (events[0] is CrystalFxEvent.AbilityUsed) FORGE_MS else 0f)
                    // Its gems are on their way to it, and it needs a moment to be seen before it falls itself.
                    if (e is CrystalFxEvent.SpecialSpawn && juice.gather > 0f) last = max(last, t + juice.gather * quick + FORGE_MS * .5f)
                    if (e is CrystalFxEvent.NovaDetonate || e is CrystalFxEvent.PrismZap || e is CrystalFxEvent.MegaCombo) held = juice.stop
                    // What a combo sets off waits until the combo itself has been seen.
                    if (e is CrystalFxEvent.MegaCombo) step += tier.show
                }
            }
        }
        return max(step, last)
    }

    /** How long the gem now in [cell] waits before it follows the ones below it down. */
    private fun lag(e: CrystalFxEvent.GravityDrop, cell: Int): Float {
        if (juice.loose == 0f || cell / 8 == e.fromRow(cell)) return 0f
        var before = 0
        var below = cell + 8
        while (below < 64) {
            if (below / 8 != e.fromRow(below)) before++
            below += 8
        }
        return juice.loose * before * quicken(e.depth)
    }

    /** The cell a match goes off from: the gem the finger sent, or else its first. */
    private fun spark(e: CrystalFxEvent.MatchPop): Int {
        val swap = events[0] as? CrystalFxEvent.Swap
        if (e.depth == 1 && swap != null) {
            if ((e.cells shr swap.to) and 1uL != 0uL) return swap.to
            if ((e.cells shr swap.from) and 1uL != 0uL) return swap.from
        }
        return e.cells.countTrailingZeroBits()
    }

    /** The cell in which the gems of [e] forge a special, or -1. */
    private fun forgedBy(e: CrystalFxEvent): Int {
        if (juice.gather == 0f || e !is CrystalFxEvent.MatchPop) return -1
        for (i in events.indices) {
            val next = events[i]
            if (next is CrystalFxEvent.SpecialSpawn && next.depth == e.depth && (e.cells shr next.cell) and 1uL != 0uL) return next.cell
        }
        return -1
    }

    /** How long after its event a blast takes to reach [cell]. */
    private fun delay(e: CrystalFxEvent, cell: Int): Float {
        if (tier.wave == 0f) return 0f
        return when (e) {
            is CrystalFxEvent.MatchPop -> if (juice.run == 0f || forgedBy(e) >= 0) 0f else juice.run * distance(cell, spark(e))
            is CrystalFxEvent.BeamFire -> 13f * distance(cell, e.origin)
            is CrystalFxEvent.NovaDetonate -> 30f * distance(cell, e.origin)
            is CrystalFxEvent.PrismZap -> if (cell == e.origin) 0f else 60f + 13f * distance(cell, e.origin)
            is CrystalFxEvent.AbilityUsed -> 50f
            is CrystalFxEvent.MegaCombo -> tier.show * .4f + distance(cell, e.to) * when (e.kind) {
                MegaComboKind.SUPERNOVA -> 38f
                MegaComboKind.TOTAL_ANNIHILATION -> 30f
                else -> 15f
            }
            else -> 0f
        }
    }

    private fun distance(a: Int, b: Int) = max(abs(a / 8 - b / 8), abs(a % 8 - b % 8)).toFloat()

    // Playback

    private fun advance(now: Float) {
        while (next < events.size && at[next] <= now) {
            val t = at[next]
            apply(events[next], t)
            next++
        }
        if (landed || now < settleMs) return
        landed = true
        moveMs.fill(0f)
        falling = false
        // A run that ends on a new best ends in triumph. One fanfare, and no dirge on top of it.
        if (record > 0) celebrate(now)
        else if (over) {
            feedback.play(Sfx.GAME_OVER)
            feedback.play(Haptic.GAME_OVER)
            if (juice.curtain) ovation(now)
        }
    }

    private fun celebrate(now: Float) {
        val score = record
        record = 0
        feedback.play(Sfx.NEW_BEST)
        feedback.play(Haptic.COMBO)
        if (density == CrystalFxDensity.OFF) return
        callout = null
        cheer = Callout("NEW BEST!", grouped(score), CHEER_ROW, true, CalloutTone.GOLD, now, CHEER_MS)
        shards.shower((SHOWER[density.ordinal] * juice.sparks).roundToInt(), 8, now)
        durationMs = max(durationMs, now + max(CHEER_MS, ShardPool.SHOWER_MS))
    }

    private fun apply(e: CrystalFxEvent, now: Float) {
        when (e) {
            is CrystalFxEvent.Swap -> {
                val h = hue[e.from]
                val k = kind[e.from]
                hue[e.from] = hue[e.to]
                kind[e.from] = kind[e.to]
                hue[e.to] = h
                kind[e.to] = k
                val dx = (e.to % 8 - e.from % 8).toFloat()
                val dy = (e.to / 8 - e.from / 8).toFloat()
                val length = tier.swap * juice.swap
                move(e.to, -dx, -dy, now, length)
                move(e.from, dx, dy, now, length)
                jolt(e.to, juice.squash * .7f, now + length, dy == 0f)
                jolt(e.from, juice.squash * .7f, now + length, dy == 0f)
                swapTo = e.to
                swapFrom = e.from
                sound(Sfx.CRYSTAL_SWAP, Haptic.GRID_TICK, now)
            }
            is CrystalFxEvent.AbilityUsed -> {
                sound(Sfx.ABILITY_USE, Haptic.CLEAR, now)
                if (e.ability == CrystalAbility.SHATTER) light(LightPool.STRIKE, e.cell, hue[e.cell].toInt(), now, 260f)
                depart(e, now)
            }
            is CrystalFxEvent.MatchPop -> {
                sound(Sfx.cascade(e.depth), if (e.depth >= 3) Haptic.COMBO else Haptic.CLEAR, now)
                announceCascade(e, now)
                if (e.depth > 1) escalate(e, now)
                depart(e, now)
            }
            is CrystalFxEvent.SpecialSpawn -> {
                hue[e.cell] = e.color.ordinal.toByte()
                kind[e.cell] = e.special.ordinal.toByte()
                // One that its own gems feed strikes in when they arrive. Until then the plain gem waits there for them.
                val fed = goneHome != 0uL && goneHue[e.cell] >= 0 && (goneHome shr e.cell) and 1uL != 0uL
                val struck = if (fed) now + juice.gather * quicken(e.depth) * .9f else now
                if (fed) {
                    goneHue[e.cell] = -1
                    moveMs[e.cell] = 0f
                }
                forgedAt[e.cell] = struck
                jolt(e.cell, juice.squash * .8f, struck + FORGE_MS * .6f, false)
                light(LightPool.FORGE, e.cell, e.color.ordinal, struck, 300f + 260f * juice.flare)
                burst(e.cell, e.color.ordinal, struck + 60f, sparks(tier.perGem), 3.4f, true)
            }
            is CrystalFxEvent.BeamFire -> {
                sound(Sfx.CRYSTAL_BEAM, Haptic.CLEAR, now)
                light(if (e.horizontal) LightPool.BEAM_H else LightPool.BEAM_V, e.origin, hueAt(e.origin), now, 330f)
                depart(e, now)
            }
            is CrystalFxEvent.NovaDetonate -> {
                sound(Sfx.CRYSTAL_NOVA, Haptic.BLAST, now)
                light(LightPool.NOVA, e.origin, hueAt(e.origin), now, 380f)
                kick(now, .55f)
                depart(e, now)
            }
            is CrystalFxEvent.PrismZap -> {
                sound(Sfx.CRYSTAL_PRISM, Haptic.COMBO, now)
                light(LightPool.ARCS, e.origin, e.color.ordinal, now, 360f, e.cleared and (1uL shl e.origin).inv())
                depart(e, now)
            }
            is CrystalFxEvent.MegaCombo -> combo(e, now)
            is CrystalFxEvent.GravityDrop -> {
                falling = true
                swapTo = -1
                swapFrom = -1
                for (i in 0..63) {
                    val rows = i / 8 - e.fromRow(i)
                    hue[i] = e.color(i).ordinal.toByte()
                    kind[i] = e.special(i).ordinal.toByte()
                    if (rows > 0) {
                        val length = fallMs(rows, e.depth)
                        val start = now + lag(e, i)
                        move(i, 0f, -rows.toFloat(), start, length)
                        // One row is a nudge. From five up it is a drop, and lands like one.
                        jolt(i, juice.squash * (.6f + .1f * min(4, rows - 1)), start + length, false)
                        forgedAt[i] = NEVER
                    }
                }
            }
            is CrystalFxEvent.BoardShuffle -> {
                falling = false
                swapTo = -1
                swapFrom = -1
                sound(Sfx.CRYSTAL_SHUFFLE, Haptic.COMBO, now)
                for (i in 0..63) {
                    val from = e.fromCell(i)
                    hue[i] = e.color(i).ordinal.toByte()
                    kind[i] = e.special(i).ordinal.toByte()
                    move(i, (from % 8 - i % 8).toFloat(), (from / 8 - i / 8).toFloat(), now, tier.shuffle * juice.shuffle)
                    jolt(i, juice.squash * .6f, now + tier.shuffle * juice.shuffle, false)
                }
                announce(Callout("NO SWAPS LEFT", "SHUFFLING", 4f, false, CalloutTone.PLAIN, now, 760f))
            }
        }
    }

    private fun combo(e: CrystalFxEvent.MegaCombo, now: Float) {
        sound(Sfx.CRYSTAL_MEGA, Haptic.BLAST, now)
        kick(now + tier.show * .4f, 1f)
        val hue = e.color?.ordinal ?: hueAt(e.to)
        var rest = e.transformed
        while (rest != 0uL) {
            val i = rest.countTrailingZeroBits()
            rest = rest and (rest - 1uL)
            kind[i] = (if (e.kind == MegaComboKind.PRISM_NOVA) CrystalSpecial.NOVA
                else if ((e.vertical shr i) and 1uL != 0uL) CrystalSpecial.BEAM_V else CrystalSpecial.BEAM_H).ordinal.toByte()
            forgedAt[i] = now + tier.show * .3f
        }
        val start = now + tier.show * .4f
        when (e.kind) {
            MegaComboKind.CROSS_CLEAVE -> light(LightPool.CLEAVE, e.to, hue, start, 420f)
            MegaComboKind.HYPER_CROSS -> light(LightPool.HYPER, e.to, hue, start, 460f)
            MegaComboKind.SUPERNOVA -> light(LightPool.SUPERNOVA, e.to, hue, start, 540f)
            MegaComboKind.TOTAL_ANNIHILATION -> light(LightPool.ANNIHILATE, e.to, hue, start, 620f)
            else -> light(LightPool.ARCS, e.to, hue, now, tier.show + 260f, e.transformed)
        }
        if (e.color != null || e.kind == MegaComboKind.TOTAL_ANNIHILATION) flashAt = start
        // The banner takes the half of the board that was not struck, so it never hides its own blast.
        announce(Callout(e.kind.title, "+${e.points}", if (e.to / 8 < 4) 6.4f else 1.4f, true, CalloutTone.PRISM, now, MEGA_CALLOUT_MS))
        depart(e, now)
    }

    /** Every step of a chain lands a little harder than the one before, and throws a little more light. */
    private fun escalate(e: CrystalFxEvent.MatchPop, now: Float) {
        if (juice.chain > 0f) kick(now, min(1f, juice.chain * (e.depth - 1)))
        val each = min(3, juice.twinkles + (e.depth - 3) / 2)
        if (each <= 0 || e.depth == 2 && juice.twinkles < 2 || density < CrystalFxDensity.RICH) return
        var rest = e.cells
        while (rest != 0uL) {
            val i = rest.countTrailingZeroBits()
            rest = rest and (rest - 1uL)
            burst(i, hueAt(i), now + 40f, each, 2.6f, true)
        }
    }

    private fun sparks(n: Int) = if (n == 0) 0 else max(1, (n * juice.sparks).roundToInt())

    /** Lifts every gem [e] destroyed off the board and gives each its moment to burst. */
    private fun depart(e: CrystalFxEvent, now: Float) {
        val quick = quicken(e.depth)
        val crowd = e.cleared.countOneBits()
        val each = sparks(if (crowd > 12) max(1, tier.perGem / 2) else tier.perGem)
        val speed = if (e is CrystalFxEvent.MatchPop) 5.4f else 8f
        val home = forgedBy(e)
        // Stride through the board so an exhausted pool still covers the whole blast.
        for (n in 0..63) {
            val i = n * 27 % 64
            if ((e.cleared shr i) and 1uL == 0uL) continue
            val moment = now + delay(e, i) * quick
            goneHue[i] = hue[i]
            goneKind[i] = kind[i]
            goneAt[i] = moment
            hue[i] = -1
            leave(e, i, home)
            // What streams into a special is not broken, so it throws no splinters.
            if (home < 0) burst(i, goneHue[i].toInt(), moment + 20f, each, speed, false)
            if (density == CrystalFxDensity.HYPER && n % 2 == 0) burst(i, goneHue[i].toInt(), moment + 40f, 1, 2.2f, true)
        }
    }

    /** Decides how the gem in [cell] goes: into the special at [home], out of the way of a blast, or up in one pop where it stood. */
    private fun leave(e: CrystalFxEvent, cell: Int, home: Int) {
        val bit = 1uL shl cell
        goneHome = goneHome and bit.inv()
        goneX[cell] = 0f
        goneY[cell] = 0f
        goneTurn[cell] = 0f
        goneMs[cell] = tier.pop * juice.pop
        if (home >= 0) {
            goneHome = goneHome or bit
            goneX[cell] = (home % 8 - cell % 8).toFloat()
            goneY[cell] = (home / 8 - cell / 8).toFloat()
            goneMs[cell] = juice.gather * quicken(e.depth)
            return
        }
        if (juice.fling == 0f) return
        goneTurn[cell] = (scatter(cell, e.depth) - .5f) * 50f
        val from = when (e) {
            is CrystalFxEvent.BeamFire -> e.origin
            is CrystalFxEvent.NovaDetonate -> e.origin
            is CrystalFxEvent.MegaCombo -> e.to
            is CrystalFxEvent.PrismZap -> {
                // A prism drinks what it reaches.
                goneHome = goneHome or bit
                goneX[cell] = (e.origin % 8 - cell % 8) * .55f
                goneY[cell] = (e.origin / 8 - cell / 8) * .55f
                goneMs[cell] = tier.pop * juice.pop * 1.25f
                return
            }
            else -> return
        }
        var dx = (cell % 8 - from % 8).toFloat()
        var dy = (cell / 8 - from / 8).toFloat()
        // A beam parts the board to both sides. Anything else throws straight away from its heart.
        if (e is CrystalFxEvent.BeamFire) {
            val side = if (scatter(cell, 5) < .5f) -1f else 1f
            if (e.horizontal) dy = side * 1.2f else dx = side * 1.2f
        }
        val far = sqrt(dx * dx + dy * dy)
        if (far == 0f) return
        val throwing = juice.fling * (.75f + .5f * scatter(cell, 6))
        goneX[cell] = dx / far * throwing
        goneY[cell] = dy / far * throwing
        goneTurn[cell] = (if (scatter(cell, 7) < .5f) -1f else 1f) * (120f + 160f * scatter(cell, 8))
        goneMs[cell] = tier.pop * juice.pop * 1.3f
    }

    private fun hueAt(cell: Int) = max(0, (if (hue[cell] >= 0) hue[cell] else goneHue[cell]).toInt())

    private fun move(cell: Int, dx: Float, dy: Float, now: Float, length: Float) {
        fromX[cell] = dx
        fromY[cell] = dy
        moveAt[cell] = now
        moveMs[cell] = length
    }

    /**
     * How far the gem in [cell] is squashed, as a share of its size: below zero while it stretches into
     * its fall, up to its full jolt as it hits, and a few swings later nothing. Zero for ever in CALM.
     */
    internal fun squash(cell: Int, now: Float): Float {
        val strength = joltBy[cell]
        if (strength == 0f) return 0f
        val age = now - joltAt[cell]
        if (age >= juice.rebound) return 0f
        if (age < 0f) {
            // Only a fall stretches. The rest of what jolts a gem arrives without a warning.
            if (!falling || moveMs[cell] <= 0f || fromY[cell] == 0f) return 0f
            return -STRETCH * strength * ((now - moveAt[cell]) / moveMs[cell]).coerceIn(0f, 1f)
        }
        val t = age / juice.rebound
        return strength * exp(-1.2f * t) * (1 - t) * sin(2 * PI.toFloat() * age / juice.wobble - .36f)
    }

    private fun jolt(cell: Int, strength: Float, now: Float, across: Boolean) {
        joltBy[cell] = strength
        joltAt[cell] = now
        joltAcross[cell] = across
    }

    private fun burst(cell: Int, hue: Int, now: Float, n: Int, speed: Float, twinkling: Boolean) {
        if (n > 0) shards.burst(tier.shards, n, cell % 8 + .5f, cell / 8 + .5f, max(0, hue), now, speed, twinkling)
    }

    private fun light(kind: Int, cell: Int, hue: Int, now: Float, life: Float, targets: ULong = 0uL) =
        lights.add(tier.lights, kind, cell, max(0, hue), now, life, targets)

    /** One sound per wave, however many beams fire in it. */
    private fun sound(sfx: Sfx, haptic: Haptic, now: Float) {
        if (now - heard[sfx.ordinal] < 45f) return
        heard[sfx.ordinal] = now
        feedback.play(sfx)
        feedback.play(haptic)
    }

    private fun kick(now: Float, strength: Float) {
        if (tier.punch == 0f || punchAt >= 0f && now - punchAt < 60f && strength <= punch) return
        punchAt = now
        punch = strength
        way = -way
    }

    /** Board displacement in dp: one damped shudder per impact. */
    fun shake(now: Float, vertical: Boolean): Float {
        val age = now - punchAt
        if (punchAt < 0f || now < 0f || age !in 0f..260f) return 0f
        val swing = tier.punch * punch * juice.punch * exp(-age / 65f)
        return if (vertical) swing * cos(age * .085f) else swing * .6f * sin(age * .11f)
    }

    /** The same impact towards the player: the gems jump at the glass and fall back. 1 at rest. */
    fun zoom(now: Float): Float {
        val age = now - punchAt
        if (punchAt < 0f || now < 0f || tier.punch == 0f || age !in 0f..260f) return 1f
        return 1 + juice.zoom * punch * exp(-age / 80f) * (1 - age / 260f)
    }

    /** And the same impact as a turn, in degrees, one way and then the other as a chain goes on. Zero below ARCADE. */
    fun twist(now: Float): Float {
        val age = now - punchAt
        if (juice.twist == 0f || punchAt < 0f || now < 0f || tier.punch == 0f || age !in 0f..320f) return 0f
        return way * juice.twist * punch * exp(-age / 90f) * sin(age * .036f) * (1 - age / 320f)
    }

    private fun announceCascade(e: CrystalFxEvent.MatchPop, now: Float) {
        if (e.depth < 2 || heard[Sfx.cascade(e.depth).ordinal] != now) return
        val showing = callout
        if (showing != null && showing.tone == CalloutTone.PRISM && now - showing.atMs < 700f) return
        var points = 0L
        for (i in events.indices) if (events[i].depth == e.depth) points += events[i].points
        if (e.depth == 2) calloutRow = e.cells.countTrailingZeroBits() / 8 + .5f
        // A cheer from the swap before may still hang over the upper rows.
        if (cheer != null) calloutRow = max(calloutRow, CHEER_ROW + 2.4f)
        val big = e.depth >= 4 && (density == CrystalFxDensity.HYPER || density == CrystalFxDensity.RICH && juice.twinkles > 1)
        announce(Callout("${e.depth}× CASCADE", "+$points", calloutRow, big,
            if (e.depth >= 4) CalloutTone.GOLD else CalloutTone.PLAIN, now, 640f))
    }

    private fun announce(next: Callout) {
        if (density == CrystalFxDensity.OFF) return
        callout = next
        durationMs = max(durationMs, next.atMs + next.lifeMs)
    }

    companion object {
        /** No chain keeps the board busy longer than this. Longer ones play faster instead. */
        const val MAX_SETTLE_MS = 2600f
        const val REFUSE_MS = 180f
        internal const val FORGE_MS = 170f
        // The rain at the start of a run: one gem, and the wait from row to row and from column to column.
        private const val RAIN_MS = 250f
        private const val RAIN_ROW = 20f
        private const val RAIN_COLUMN = 15f
        private const val MEGA_CALLOUT_MS = 1000f
        private const val QUEUE_MS = 170f
        private const val HURRY = 2.2f
        private const val NEVER = -10_000f
        /** The sine of the .36 the wobble starts from, so that a stretched gem flows into its squash. */
        private const val STRETCH = .352f
        /** High on the board: clear of the thumb, and of the gems it is about to go for. */
        private const val CHEER_ROW = 1.7f
        private const val CHEER_MS = 1250f
        /** Twinkles in a new best's shower, by density. */
        private val SHOWER = intArrayOf(0, 14, 34, 54)

        /** Indexed by [JuiceLevel]. */
        internal val juices = arrayOf(
            CrystalJuice(swap = 1f, spring = 0f, arc = 0f, squash = 0f, wobble = 1f, rebound = 0f, breath = .8f, beat = 0f, stop = 0f,
                sparks = .6f, punch = .55f, zoom = 0f, chain = 0f, twinkles = 0, forge = .28f, flare = 0f, lean = .07f),
            CrystalJuice(swap = 1.15f, spring = 1.6f, arc = .04f, squash = .2f, wobble = 150f, rebound = 170f, breath = 1f, beat = 26f, stop = 16f,
                sparks = 1f, punch = 1f, zoom = .01f, chain = .12f, twinkles = 1, forge = .42f, flare = .45f, lean = .11f),
            CrystalJuice(swap = 1.5f, spring = 2.6f, arc = .14f, squash = .34f, wobble = 185f, rebound = 280f, breath = 1.1f, beat = 48f, stop = 34f,
                sparks = 1.6f, punch = 1.5f, zoom = .024f, chain = .2f, twinkles = 2, forge = .62f, flare = 1f, lean = .15f),
            CrystalJuice(swap = 1.6f, spring = 2.9f, arc = .24f, squash = .42f, wobble = 200f, rebound = 340f, breath = 1.1f, beat = 48f, stop = 44f,
                sparks = 1.2f, punch = 1.8f, zoom = .034f, chain = .26f, twinkles = 2, forge = .85f, flare = 1f, lean = .18f,
                gather = 210f, run = 26f, pop = 1.5f, fling = 1.5f, loose = 11f, swirl = .5f, shuffle = 1.6f, twist = 2.2f, curtain = true)
        )

        /** Indexed by [CrystalFxDensity]. */
        internal val tiers = arrayOf(
            FxTier(swap = 80f, wave = 0f, pop = 60f, lead = 0f, fall = 90f, show = 0f, shuffle = 160f, tail = 0f,
                shards = 0, lights = 0, perGem = 0, punch = 0f),
            FxTier(swap = 100f, wave = 90f, pop = 120f, lead = 60f, fall = 105f, show = 80f, shuffle = 300f, tail = 160f,
                shards = 40, lights = 10, perGem = 1, punch = 0f),
            FxTier(swap = 110f, wave = 110f, pop = 150f, lead = 70f, fall = 108f, show = 170f, shuffle = 380f, tail = 260f,
                shards = 96, lights = 28, perGem = 4, punch = 1.6f),
            FxTier(swap = 110f, wave = 125f, pop = 170f, lead = 80f, fall = 108f, show = 260f, shuffle = 420f, tail = 400f,
                shards = ShardPool.CAPACITY, lights = LightPool.CAPACITY, perGem = 7, punch = 3.4f)
        )
    }
}

internal val MegaComboKind.title get() = name.replace('_', ' ')
