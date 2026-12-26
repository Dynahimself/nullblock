package dev.dyna.nullblock.ui.words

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
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.ui.crystal.ShardPool
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.game.Callout
import dev.dyna.nullblock.ui.game.CalloutTone
import dev.dyna.nullblock.words.*
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What a [WordFxDensity] means in numbers. All durations in milliseconds, [punch] in dp. */
internal class WordFxTier(
    /** A found word's pill closing over its letters, and the breath before anything follows it. */
    val lock: Float, val hold: Float,
    /** A solved wave leaving, and the next one arriving. */
    val fade: Float, val enter: Float,
    val miss: Float, val pulse: Float, val finale: Float, val flare: Float,
    val shards: Int, val perCell: Int, val punch: Float, val callouts: Boolean)

/**
 * Plays back what a swipe or an ability did. The engine already holds the result, so everything
 * here is light on top of it. The one exception is a cleared wave: its board stays on screen
 * until it has dissolved, and [settled] says when the engine's own is showing. Storage is
 * allocated up front, one [run] loop drives it all, and it returns when the last light is out.
 * After that nothing requests a frame.
 */
@Stable
class WordFxController(private val feedback: GameFeedback) {
    /** Bumped once per playback. Key the effect that calls [run] with it. */
    var trigger by mutableIntStateOf(0)
        private set
    /** Playback position, or -1 at rest. Read it in draw lambdas only. */
    var clockMs by mutableFloatStateOf(-1f)
        private set
    /** The same while the newest pill still closes. */
    var pillMs by mutableFloatStateOf(-1f)
        private set
    /** The same while a solved wave makes way for the next. */
    var dealMs by mutableFloatStateOf(-1f)
        private set
    var callout by mutableStateOf<Callout?>(null)
        private set
    var density = WordFxDensity.RICH
        private set
    /** Length of this playback. Zero at rest. */
    var durationMs = 0f
        private set
    /** The letters on screen are the engine's, so a finger may act on what it sees. */
    val settled get() = dealMs < 0f

    internal var tier = tiers[density.ordinal]
        private set
    internal val shards = ShardPool()
    // The word just found.
    internal var found = WordPath.NONE
        private set
    internal var slot = 0
        private set
    /** Its place in the puzzle it was found on, or -1. The only thing that tells it from every other word: colours repeat. */
    internal var foundIndex = -1
        private set
    internal val runeCells = IntArray(MAX_RUNES)
    internal val runeAt = FloatArray(MAX_RUNES)
    internal var runes = 0
        private set
    // A swipe that was no word, and what an ability has just lit.
    internal var missed = WordPath.NONE
        private set
    internal var calm = false
        private set
    internal var hinted = WordPath.NONE
        private set
    internal var ability = WordAbility.HINT_FIRST
        private set
    // The board before the action. It is drawn only while a cleared wave leaves.
    internal var solved: WordPuzzle? = null
        private set
    internal val solvedSlots = IntArray(MAX_WORDS)
    /** When the solved wave starts to leave, or the finale to glow. -1 without either. */
    internal var clearedAt = -1f
        private set
    internal var finale = false
        private set
    internal val dealtAt get() = clearedAt + tier.fade

    private val cueAt = FloatArray(MAX_CUES)
    private val cueSfx = arrayOfNulls<Sfx>(MAX_CUES)
    private val cueHaptic = arrayOfNulls<Haptic>(MAX_CUES)
    private var cues = 0
    private var called: Callout? = null
    private var landed = true
    private var lastNanos = 0L

    /** Call before the engine takes a swipe. A cleared wave is gone from it afterwards. */
    fun capture(game: WordEngine) {
        solved = game.puzzle
        for (i in game.puzzle.words.indices) solvedSlots[i] = game.slot(i)
    }

    /** Starts the playback of [events]. A [calm] board answers a miss without reproach. */
    fun play(level: WordFxDensity, events: List<WordFxEvent>, calm: Boolean = false) {
        val board = solved
        val carried = max(0f, clockMs)
        rest()
        shards.rebase(carried)
        density = level
        tier = tiers[level.ordinal]
        this.calm = calm
        if (level == WordFxDensity.OFF) shards.clear()
        for (i in events.indices) when (val e = events[i]) {
            is WordFxEvent.WordFound -> found(e, events.last(), calm)
            is WordFxEvent.BonusCellHit -> rune(e, board)
            is WordFxEvent.WordInvalid -> miss(e, calm)
            is WordFxEvent.WaveCleared -> wave(e)
            is WordFxEvent.AbilityUsed -> ability(e, board)
            is WordFxEvent.AllFound -> complete(e)
        }
        // Position zero is drawn and heard at once, not a frame after the finger lets go.
        trigger++
        advance(0f)
        if (durationMs <= 0f) stop() else show(0f)
    }

    /** Suspends for exactly one playback. A later trigger may already own the storage on exit. */
    suspend fun run(mine: Int = trigger) {
        if (mine != trigger || durationMs <= 0f || clockMs < 0f) return
        lastNanos = Long.MIN_VALUE
        val tick: (Long) -> Unit = { now ->
            if (mine == trigger) {
                val delta = if (lastNanos == Long.MIN_VALUE) 0f else (now - lastNanos) / 1e6f
                lastNanos = now
                val elapsed = min(clockMs + delta, durationMs)
                advance(elapsed)
                shards.step(elapsed, delta)
                show(elapsed)
            }
        }
        try {
            while (mine == trigger) {
                withFrameNanos(tick)
                if (mine != trigger) return
                if (clockMs >= durationMs) break
            }
        } finally {
            if (mine == trigger) stop()
        }
    }

    /** A finger is already down for the next wave, so it is dealt at once. The light plays on. */
    fun land() {
        if (settled) return
        landed = true
        dealMs = -1f
    }

    /**
     * Drops the playback on the spot, with every sound it still owed. For a board that is about to
     * be replaced or hidden: nothing of it may reach whatever comes next.
     */
    fun cancel() {
        // The running loop finds that it no longer owns the storage, and leaves without touching it.
        trigger++
        stop()
    }

    private fun show(now: Float) {
        clockMs = now
        pillMs = if (found.exists && now < tier.lock) now else -1f
        dealMs = if (landed || now >= dealtAt + tier.enter) -1f else now
    }

    private fun stop() {
        rest()
        shards.clear()
        solved = null
        clockMs = -1f
        pillMs = -1f
        dealMs = -1f
    }

    private fun rest() {
        durationMs = 0f
        found = WordPath.NONE
        foundIndex = -1
        missed = WordPath.NONE
        hinted = WordPath.NONE
        runes = 0
        calm = false
        clearedAt = -1f
        finale = false
        landed = true
        cues = 0
        called = null
        callout = null
    }

    // Events

    private fun found(e: WordFxEvent.WordFound, last: WordFxEvent, calm: Boolean) {
        found = e.path
        slot = e.slot
        foundIndex = e.index
        solvedSlots[e.index] = e.slot
        lasts(tier.lock + tier.flare)
        cue(0f, Sfx.wordFind(e.streak), if (e.streak >= 4) Haptic.COMBO else Haptic.CLEAR)
        for (i in 0 until e.path.length) sparkle(e.path[i], e.slot, tier.lock * i / e.path.length, tier.perCell, 3.2f)
        // The last word of a board is announced with the board.
        if (last is WordFxEvent.WaveCleared || last is WordFxEvent.AllFound) return
        val times = "×" + quarters(e.multiplierQuarters)
        val cheer = if (density != WordFxDensity.HYPER) null else when {
            e.multiplierQuarters >= 10 -> "BLAZING $times!"
            e.multiplierQuarters >= 8 -> "SWIFT $times!"
            e.multiplierQuarters >= 6 -> "SHARP $times!"
            else -> null
        }
        call(when {
            calm -> Callout("+${e.points}", "", SLOT, false, CalloutTone.ZEN, 0f, 620f)
            cheer != null -> Callout(cheer, "+${e.points}", SLOT, true, CalloutTone.GOLD, 0f, 860f)
            else -> Callout("+${e.points}", if (e.multiplierQuarters > 4) times else "", SLOT, false, CalloutTone.PLAIN, 0f, 620f)
        })
    }

    private fun rune(e: WordFxEvent.BonusCellHit, board: WordPuzzle?) {
        if (runes == MAX_RUNES || board == null) return
        val at = tier.lock * e.letter / max(1, found.length) + runes * tier.flare * .12f
        cue(at, Sfx.WORD_BONUS, Haptic.COMBO)
        runeCells[runes] = e.cell
        runeAt[runes++] = at
        sparkle(e.cell, RUNE, at, tier.perCell * 2, 4.6f)
        lasts(at + tier.flare * 1.4f)
    }

    private fun miss(e: WordFxEvent.WordInvalid, calm: Boolean) {
        missed = e.path
        lasts(tier.miss)
        cue(0f, Sfx.WORD_INVALID, if (calm) Haptic.GRID_TICK else Haptic.DENIED)
    }

    private fun wave(e: WordFxEvent.WaveCleared) {
        solved = e.solved
        clearedAt = tier.lock + tier.hold
        landed = tier.fade + tier.enter == 0f
        cue(if (landed) 0f else clearedAt * .7f, Sfx.WORD_WAVE, Haptic.COMBO)
        if (!landed) lasts(dealtAt + tier.enter)
        val hyper = density == WordFxDensity.HYPER
        // A few sparks leave from the head of every pill as the board lets go of them.
        if (hyper) for (i in e.solved.words.indices) sparkle(e.solved.words[i].path.end, solvedSlots[i], clearedAt, 3, 6f)
        val unit = if (e.timeBonusMs == 1000L) "SECOND" else "SECONDS"
        call(Callout(if (hyper) "WAVE ${e.wave} CLEARED!" else "WAVE ${e.wave} CLEARED",
            if (e.timeBonusMs > 0) "+${decimal(e.timeBonusMs / 1000.0, if (e.timeBonusMs % 1000 == 0L) 0 else 1)} $unit" else "",
            e.solved.grid.size / 2f, hyper, if (calm) CalloutTone.ZEN else CalloutTone.GOLD, clearedAt * .7f, if (hyper) 900f else 680f))
    }

    private fun complete(e: WordFxEvent.AllFound) {
        clearedAt = tier.lock + tier.hold
        finale = true
        lasts(clearedAt + tier.finale)
        cue(if (tier.finale == 0f) 0f else clearedAt * .7f, Sfx.WORD_ALL_FOUND, Haptic.BLAST)
        val hyper = density == WordFxDensity.HYPER
        if (hyper) for (i in e.puzzle.words.indices) {
            val path = e.puzzle.words[i].path
            sparkle(path[path.length / 2], solvedSlots[i], clearedAt + i * 60f, 6, 5f)
        }
        call(Callout(if (hyper) "SOLVED!" else "SOLVED", "", e.puzzle.grid.size / 2f, hyper, CalloutTone.GOLD, clearedAt * .7f,
            if (hyper) 1100f else 800f))
    }

    private fun ability(e: WordFxEvent.AbilityUsed, board: WordPuzzle?) {
        val size = board?.grid?.size ?: return
        ability = e.ability
        hinted = WordPath.of(size, e.word.path.start, e.word.direction, e.cells.size)
        lasts(tier.pulse)
        cue(0f, Sfx.WORD_HINT, Haptic.CLEAR)
        val each = if (e.ability == WordAbility.SOLAR_SWEEP) tier.perCell else tier.perCell * 2
        for (i in e.cells.indices) sparkle(e.cells[i], RUNE, tier.pulse * .55f * i / e.cells.size, each, 2.6f)
    }

    // Pieces

    private fun sparkle(cell: Int, hue: Int, atMs: Float, n: Int, speed: Float) {
        val size = solved?.grid?.size ?: return
        if (tier.shards == 0 || n == 0) return
        shards.burst(tier.shards, n, cell % size + .5f, cell / size + .5f, hue, atMs, speed, true)
        lasts(atMs + SPARK_MS)
    }

    private fun lasts(untilMs: Float) {
        durationMs = max(durationMs, untilMs)
    }

    private fun cue(atMs: Float, sfx: Sfx, haptic: Haptic) {
        if (cues == MAX_CUES) return
        cueAt[cues] = if (density == WordFxDensity.OFF) 0f else atMs
        cueSfx[cues] = sfx
        cueHaptic[cues++] = haptic
        if (density != WordFxDensity.OFF) lasts(atMs)
    }

    private fun call(next: Callout) {
        if (!tier.callouts) return
        called = next
        lasts(next.atMs + next.lifeMs)
    }

    private fun advance(now: Float) {
        // Cues are few and not in order: a rune may wait longer than the wave behind it.
        for (i in 0 until cues) {
            val sfx = cueSfx[i] ?: continue
            if (cueAt[i] > now) continue
            cueSfx[i] = null
            feedback.play(sfx)
            cueHaptic[i]?.let(feedback::play)
        }
        called?.takeIf { it.atMs <= now }?.let {
            called = null
            callout = it
        }
    }

    /** Board displacement in dp. A miss shakes its head along the swipe. A big clear lands with a thump. */
    fun shake(now: Float, vertical: Boolean): Float {
        if (now < 0f || tier.punch == 0f) return 0f
        if (missed.exists && !calm) {
            val part = if (vertical) missed.direction.dr else missed.direction.dc
            return if (now > 240f) 0f else tier.punch * part * exp(-now / 80f) * sin(now * .062f)
        }
        val since = now - clearedAt
        if (clearedAt < 0f || !vertical || calm || density != WordFxDensity.HYPER || since !in 0f..260f) return 0f
        return tier.punch * .8f * exp(-since / 65f) * cos(since * .085f)
    }

    companion object {
        internal const val MAX_RUNES = 10
        private const val MAX_WORDS = 10
        private const val MAX_CUES = MAX_RUNES + 3
        /** The longest a twinkle waits and lives. */
        private const val SPARK_MS = 510f
        /** Row of a callout that belongs in the slot over the board. The letters stay clear while the hunt goes on. */
        internal const val SLOT = -1f
        /** Spark hue of runes and hints. Zero and up are palette slots. */
        internal const val RUNE = -1

        /** Indexed by [WordFxDensity]. */
        internal val tiers = arrayOf(
            WordFxTier(lock = 0f, hold = 0f, fade = 0f, enter = 0f, miss = 140f, pulse = 0f, finale = 0f, flare = 0f,
                shards = 0, perCell = 0, punch = 0f, callouts = false),
            WordFxTier(lock = 170f, hold = 40f, fade = 160f, enter = 200f, miss = 220f, pulse = 380f, finale = 460f, flare = 200f,
                shards = ShardPool.CAPACITY / 4, perCell = 1, punch = 0f, callouts = false),
            WordFxTier(lock = 210f, hold = 90f, fade = 240f, enter = 260f, miss = 260f, pulse = 640f, finale = 900f, flare = 300f,
                shards = ShardPool.CAPACITY * 3 / 5, perCell = 2, punch = 2f, callouts = true),
            WordFxTier(lock = 260f, hold = 110f, fade = 300f, enter = 300f, miss = 320f, pulse = 900f, finale = 1300f, flare = 420f,
                shards = ShardPool.CAPACITY, perCell = 4, punch = 5f, callouts = true)
        )
    }
}

/** 6 quarters read "1.5", without trailing zeros. */
internal fun quarters(n: Int) = decimal(n / 4.0, if (n % 4 == 0) 0 else if (n % 2 == 0) 1 else 2)
