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
import dev.dyna.nullblock.ui.game.Callout
import dev.dyna.nullblock.ui.game.CalloutTone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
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

    /** A full pool drops the request, so the busiest chain costs no more than [limit] shapes. */
    fun burst(limit: Int, n: Int, cx: Float, cy: Float, hue: Int, atMs: Float, speed: Float, twinkling: Boolean) {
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
            lifeMs[i] = if (twinkling) 220f + 200f * random() else 230f + 190f * random()
            color[i] = hue
            twinkle[i] = twinkling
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
    var density = CrystalFxDensity.RICH
        private set
    /** When the last gem lands, and when the last light fades. */
    var settleMs = 0f
        private set
    var durationMs = 0f
        private set
    /** The board on screen is final, so a finger may act on what it sees. */
    val settled get() = clockMs < 0f || clockMs >= settleMs

    // The standing board. A hue of -1 is a gap.
    internal val hue = ByteArray(64)
    internal val kind = ByteArray(64)
    /** Where each gem started its current move, in cells from where it belongs. */
    internal val fromX = FloatArray(64)
    internal val fromY = FloatArray(64)
    internal val moveAt = FloatArray(64)
    internal val moveMs = FloatArray(64)
    internal val forgedAt = FloatArray(64)
    internal var falling = false
        private set
    // Gems on their way out. They stand until their moment, then burst.
    internal val goneHue = ByteArray(64)
    internal val goneKind = ByteArray(64)
    internal val goneAt = FloatArray(64)
    internal val shards = ShardPool()
    internal val lights = LightPool()
    internal var tier = tiers[density.ordinal]
        private set
    internal var flashAt = -1f
        private set
    /** Cells of a refused swap, or -1. */
    internal var refusedFrom = -1
        private set
    internal var refusedTo = -1
        private set

    private var events = emptyList<CrystalFxEvent>()
    private var at = FloatArray(64)
    private var next = 0
    private var over = false
    private var landed = true
    private var rate = 1f
    private var hurried = false
    private var punchAt = -1f
    private var punch = 0f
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
        for (i in 0..63) {
            hue[i] = board.color(i).toByte()
            kind[i] = board.special(i).ordinal.toByte()
        }
    }

    /**
     * Starts the playback of [events]. [lead] is how much of the swap the finger has already done,
     * so a swiped gem continues from under it.
     */
    fun play(level: CrystalFxDensity, events: List<CrystalFxEvent>, over: Boolean, lead: Float = 0f) {
        density = level
        tier = tiers[level.ordinal]
        if (level == CrystalFxDensity.OFF) {
            shards.clear()
            lights.clear()
        }
        this.events = events
        this.over = over
        settleMs = schedule(events)
        durationMs = settleMs + tier.tail
        rate = max(1f, settleMs / MAX_SETTLE_MS)
        landed = false
        begin(lead)
    }

    /** The two gems lunge at each other, find no match and spring back. */
    fun refuse(level: CrystalFxDensity, from: Int, to: Int) {
        density = level
        tier = tiers[level.ordinal]
        refusedFrom = from
        refusedTo = to
        settleMs = 0f
        durationMs = REFUSE_MS
        feedback.play(Sfx.CRYSTAL_INVALID)
        feedback.play(Haptic.DENIED)
        begin(0f)
    }

    private fun begin(lead: Float) {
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
                boardMs = if (landed && refusedFrom < 0) -1f else elapsed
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

    private fun stop() {
        rest()
        shards.clear()
        lights.clear()
        clockMs = -1f
        boardMs = -1f
    }

    private fun rest() {
        events = emptyList()
        next = 0
        settleMs = 0f
        durationMs = 0f
        landed = true
        over = false
        falling = false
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
        for (i in events.indices) {
            val e = events[i]
            val quick = quicken(e.depth)
            when (e) {
                is CrystalFxEvent.Swap -> {
                    at[i] = 0f
                    step = tier.swap
                    last = step
                }
                is CrystalFxEvent.GravityDrop -> {
                    at[i] = last + tier.lead * quick
                    var longest = 0f
                    for (cell in 0..63) longest = max(longest, fallMs(cell / 8 - e.fromRow(cell), e.depth))
                    step = at[i] + longest
                    last = step
                }
                is CrystalFxEvent.BoardShuffle -> {
                    at[i] = step + tier.lead
                    step = at[i] + tier.shuffle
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
                    // What a combo sets off waits until the combo itself has been seen.
                    if (e is CrystalFxEvent.MegaCombo) step += tier.show
                }
            }
        }
        return max(step, last)
    }

    /** How long after its event a blast takes to reach [cell]. */
    private fun delay(e: CrystalFxEvent, cell: Int): Float {
        if (tier.wave == 0f) return 0f
        return when (e) {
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
        if (over) {
            feedback.play(Sfx.GAME_OVER)
            feedback.play(Haptic.GAME_OVER)
        }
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
                move(e.to, -dx, -dy, now, tier.swap)
                move(e.from, dx, dy, now, tier.swap)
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
                depart(e, now)
            }
            is CrystalFxEvent.SpecialSpawn -> {
                hue[e.cell] = e.color.ordinal.toByte()
                kind[e.cell] = e.special.ordinal.toByte()
                forgedAt[e.cell] = now
                light(LightPool.FORGE, e.cell, e.color.ordinal, now, 300f)
                burst(e.cell, e.color.ordinal, now + 60f, tier.perGem, 3.4f, true)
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
                for (i in 0..63) {
                    val rows = i / 8 - e.fromRow(i)
                    hue[i] = e.color(i).ordinal.toByte()
                    kind[i] = e.special(i).ordinal.toByte()
                    if (rows > 0) {
                        move(i, 0f, -rows.toFloat(), now, fallMs(rows, e.depth))
                        forgedAt[i] = NEVER
                    }
                }
            }
            is CrystalFxEvent.BoardShuffle -> {
                falling = false
                sound(Sfx.CRYSTAL_SHUFFLE, Haptic.COMBO, now)
                for (i in 0..63) {
                    val from = e.fromCell(i)
                    hue[i] = e.color(i).ordinal.toByte()
                    kind[i] = e.special(i).ordinal.toByte()
                    move(i, (from % 8 - i % 8).toFloat(), (from / 8 - i / 8).toFloat(), now, tier.shuffle)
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

    /** Lifts every gem [e] destroyed off the board and gives each its moment to burst. */
    private fun depart(e: CrystalFxEvent, now: Float) {
        val quick = quicken(e.depth)
        val crowd = e.cleared.countOneBits()
        val each = if (crowd > 12) max(1, tier.perGem / 2) else tier.perGem
        val speed = if (e is CrystalFxEvent.MatchPop) 5.4f else 8f
        // Stride through the board so an exhausted pool still covers the whole blast.
        for (n in 0..63) {
            val i = n * 27 % 64
            if ((e.cleared shr i) and 1uL == 0uL) continue
            val moment = now + delay(e, i) * quick
            goneHue[i] = hue[i]
            goneKind[i] = kind[i]
            goneAt[i] = moment
            hue[i] = -1
            burst(i, goneHue[i].toInt(), moment + 20f, each, speed, false)
            if (density == CrystalFxDensity.HYPER && n % 2 == 0) burst(i, goneHue[i].toInt(), moment + 40f, 1, 2.2f, true)
        }
    }

    private fun hueAt(cell: Int) = max(0, (if (hue[cell] >= 0) hue[cell] else goneHue[cell]).toInt())

    private fun move(cell: Int, dx: Float, dy: Float, now: Float, length: Float) {
        fromX[cell] = dx
        fromY[cell] = dy
        moveAt[cell] = now
        moveMs[cell] = length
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
    }

    /** Board displacement in dp: one damped shudder per impact. */
    fun shake(now: Float, vertical: Boolean): Float {
        val age = now - punchAt
        if (punchAt < 0f || now < 0f || age !in 0f..260f) return 0f
        val swing = tier.punch * punch * exp(-age / 65f)
        return if (vertical) swing * cos(age * .085f) else swing * .6f * sin(age * .11f)
    }

    private fun announceCascade(e: CrystalFxEvent.MatchPop, now: Float) {
        if (e.depth < 2 || heard[Sfx.cascade(e.depth).ordinal] != now) return
        val showing = callout
        if (showing != null && showing.tone == CalloutTone.PRISM && now - showing.atMs < 700f) return
        var points = 0L
        for (i in events.indices) if (events[i].depth == e.depth) points += events[i].points
        if (e.depth == 2) calloutRow = e.cells.countTrailingZeroBits() / 8 + .5f
        announce(Callout("${e.depth}× CASCADE", "+$points", calloutRow, density == CrystalFxDensity.HYPER && e.depth >= 4,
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
        private const val MEGA_CALLOUT_MS = 1000f
        private const val QUEUE_MS = 170f
        private const val HURRY = 2.2f
        private const val NEVER = -10_000f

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
