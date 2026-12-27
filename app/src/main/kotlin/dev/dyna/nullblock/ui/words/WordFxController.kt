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
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.ui.crystal.HINT_MS
import dev.dyna.nullblock.ui.crystal.ShardPool
import dev.dyna.nullblock.ui.decimal
import dev.dyna.nullblock.ui.game.Callout
import dev.dyna.nullblock.ui.game.CalloutTone
import dev.dyna.nullblock.ui.grouped
import dev.dyna.nullblock.words.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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
 * What a [JuiceLevel] means in numbers: how much spring there is in letters and pills. How much light
 * comes with it stays the business of [WordFxTier]. Distances are in cells, times in milliseconds.
 */
internal class WordJuice(
    /** The letter just taken in: how much larger it gets, for how long, and how often it swings. */
    val pop: Float, val popMs: Float, val swings: Float,
    /** How long the letters behind it keep their glow, and how wide a halo leaves the new one. */
    val trailMs: Float, val halo: Float,
    /** A closed pill swells and springs back, and the letters in it hop one after another. */
    val snap: Float, val settle: Float, val hop: Float, val hopMs: Float,
    /** Twinkles and jolts against the tier's, paper scraps per letter, and the thump of a pill that shuts. */
    val sparks: Float, val confetti: Float, val punch: Float, val thump: Float,
    // From here on ARCADE alone. Zero leaves the letter where it stands.
    /** How high the letters of a found word leap off the page, and how far they tip on the way, in degrees. */
    val leap: Float = 0f, val tumble: Float = 0f,
    /** How far the pill that shuts pushes the letters around it. */
    val ripple: Float = 0f,
    /** How long one wave takes to make way for the next against the tier's. */
    val deal: Float = 1f,
    /** The letters drop in for a run, and take a bow after one. */
    val curtain: Boolean = false) {
    /** How far out a spring is at [t] of its time: once out for LIVELY, out, back in and out again for JUICY. */
    fun swing(t: Float): Float =
        if (t <= 0f || t >= 1f) 0f else sin(swings * PI.toFloat() * t) * exp(-1.1f * t) * (1 - t) * 1.9f
}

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
    /** The same while the newest pill still closes and its letters hop. */
    var pillMs by mutableFloatStateOf(-1f)
        private set
    /** The same while a solved wave makes way for the next. */
    var dealMs by mutableFloatStateOf(-1f)
        private set
    var callout by mutableStateOf<Callout?>(null)
        private set
    /** The once-in-a-run banner. Unlike [callout] it outlives the playback that raised it, so a quick next word cannot wipe it. */
    var cheer by mutableStateOf<Callout?>(null)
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
    internal var juice = juices[JuiceLevel.LIVELY.ordinal]
        private set
    /** When the newest pill has stopped springing. */
    internal val pillLasts get() = max(tier.lock + max(juice.settle, juice.hopMs), if (bowAt >= 0f) bowAt + bowMs else 0f)
    /** How long a solved wave takes to leave, and the next one to arrive. */
    internal val fadeMs get() = tier.fade * juice.deal
    internal val enterMs get() = tier.enter * juice.deal
    /** When every letter hops once, corner to corner, or -1, and how long that takes. */
    internal var bowAt = -1f
        private set
    internal val bowMs get() = max(BOW_MS, if (finale) tier.finale * .8f else 0f)
    /** The first letters of a run are on their way down. */
    internal var opening = false
        private set
    /** The letter an idle hint points at, or -1. */
    internal var hintCell = -1
        private set
    internal var hintGrid: WordGrid? = null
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
    internal val dealtAt get() = if (opening) 0f else clearedAt + fadeMs

    private val cueAt = FloatArray(MAX_CUES)
    private val cueSfx = arrayOfNulls<Sfx>(MAX_CUES)
    private val cueHaptic = arrayOfNulls<Haptic>(MAX_CUES)
    private var cues = 0
    private var called: Callout? = null
    /** The score to cheer, or zero, and when. */
    private var record = 0L
    private var recordAt = 0f
    private var boardSize = 10
    private var landed = true
    private var lastNanos = 0L

    /** Call before the engine takes a swipe. A cleared wave is gone from it afterwards. */
    fun capture(game: WordEngine) {
        solved = game.puzzle
        boardSize = game.puzzle.grid.size
        for (i in game.puzzle.words.indices) solvedSlots[i] = game.slot(i)
    }

    /**
     * Starts the playback of [events]. A [calm] board answers a miss without reproach. [record] is a
     * score that has just become the best there ever was, or zero.
     */
    fun play(level: WordFxDensity, events: List<WordFxEvent>, calm: Boolean = false, juiciness: JuiceLevel = JuiceLevel.LIVELY,
        record: Long = 0L) {
        val board = solved
        val carried = max(0f, clockMs)
        rest()
        shards.rebase(carried)
        cheer = cheer?.let { if (carried < it.atMs + it.lifeMs) it.copy(atMs = it.atMs - carried) else null }
        cheer?.let { lasts(it.atMs + it.lifeMs) }
        tune(level, juiciness)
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
        if (record > 0) this.record = record
        if (this.record > 0) {
            // The pill shuts first. A cleared or solved board says so itself before the best gets its word in.
            recordAt = if (level == WordFxDensity.OFF) 0f else if (finale) clearedAt + tier.finale * .35f
                else if (clearedAt >= 0f) clearedAt + 120f else tier.lock
            if (level != WordFxDensity.OFF) lasts(recordAt + max(CHEER_MS, ShardPool.SHOWER_MS))
        }
        // Position zero is drawn and heard at once, not a frame after the finger lets go.
        trigger++
        advance(0f)
        if (durationMs <= 0f) stop() else show(0f)
    }

    /** A run begins and its letters drop onto the page. A finger does not wait for them: [land] puts them all down. */
    fun arrive(level: WordFxDensity, juiciness: JuiceLevel) {
        tune(level, juiciness)
        if (!juice.curtain) return
        stop()
        opening = true
        landed = false
        durationMs = enterMs
        trigger++
        show(0f)
    }

    /** The clock or the player ended the run. */
    fun bow(level: WordFxDensity, juiciness: JuiceLevel) {
        tune(level, juiciness)
        if (!juice.curtain) return
        stop()
        bowAt = 0f
        durationMs = bowMs
        trigger++
        show(0f)
    }

    /** OFF is for people who want none of it, so there nothing springs whatever the juice. */
    private fun tune(level: WordFxDensity, juiciness: JuiceLevel) {
        density = level
        tier = tiers[level.ordinal]
        juice = juices[if (level == WordFxDensity.OFF) 0 else juiciness.ordinal]
    }

    /**
     * Points at the letter in [cell] of [grid]: one shimmer, and then the board is still again. The player asked
     * for it by its own setting, so every density shows it. The board stays playable throughout.
     */
    fun hint(level: WordFxDensity, grid: WordGrid, cell: Int, juiciness: JuiceLevel = JuiceLevel.LIVELY) {
        rest()
        shards.clear()
        cheer = null
        tune(level, juiciness)
        hintGrid = grid
        hintCell = cell
        durationMs = HINT_MS
        trigger++
        show(0f)
    }

    /** The player is back, so nothing needs pointing out any more. */
    fun endHint() {
        if (hintCell >= 0) cancel()
    }

    /** The run is over some other way, and its results will tell of the record. */
    fun dropRecord() {
        record = 0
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
        if (opening) return cancel()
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
        pillMs = if ((found.exists || bowAt >= 0f) && now < pillLasts) now else -1f
        dealMs = if (landed || now >= dealtAt + enterMs) -1f else now
    }

    private fun stop() {
        rest()
        shards.clear()
        cheer = null
        record = 0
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
        hintCell = -1
        hintGrid = null
        runes = 0
        calm = false
        clearedAt = -1f
        finale = false
        bowAt = -1f
        opening = false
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
        lasts(pillLasts)
        cue(0f, Sfx.wordFind(e.streak), if (e.streak >= 4) Haptic.COMBO else Haptic.CLEAR)
        for (i in 0 until e.path.length) {
            val at = tier.lock * i / e.path.length
            sparkle(e.path[i], e.slot, at, tier.perCell, 3.2f)
            // Whole scraps only: at .5 every other letter throws one.
            confetti(e.path[i], e.slot + i, at + 30f, ((i + 1) * juice.confetti).toInt() - (i * juice.confetti).toInt(), 6.4f)
        }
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
        confetti(e.cell, slot + runes, at, (juice.confetti * 3).roundToInt(), 8.5f)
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
        if (!landed) lasts(dealtAt + enterMs)
        val hyper = density == WordFxDensity.HYPER
        // A few sparks leave from the head of every pill as the board lets go of them.
        if (hyper) for (i in e.solved.words.indices) sparkle(e.solved.words[i].path.end, solvedSlots[i], clearedAt, 3, 6f)
        for (i in e.solved.words.indices) confetti(e.solved.words[i].path.start, solvedSlots[i], clearedAt, (juice.confetti * 3).roundToInt(), 8.5f)
        val unit = if (e.timeBonusMs == 1000L) "SECOND" else "SECONDS"
        call(Callout(if (hyper) "WAVE ${e.wave} CLEARED!" else "WAVE ${e.wave} CLEARED",
            if (e.timeBonusMs > 0) "+${decimal(e.timeBonusMs / 1000.0, if (e.timeBonusMs % 1000 == 0L) 0 else 1)} $unit" else "",
            e.solved.grid.size / 2f, hyper, if (calm) CalloutTone.ZEN else CalloutTone.GOLD, clearedAt * .7f, if (hyper) 900f else 680f))
    }

    private fun complete(e: WordFxEvent.AllFound) {
        clearedAt = tier.lock + tier.hold
        finale = true
        if (juice.curtain) bowAt = clearedAt
        lasts(clearedAt + tier.finale)
        cue(if (tier.finale == 0f) 0f else clearedAt * .7f, Sfx.WORD_ALL_FOUND, Haptic.BLAST)
        val hyper = density == WordFxDensity.HYPER
        if (hyper) for (i in e.puzzle.words.indices) {
            val path = e.puzzle.words[i].path
            sparkle(path[path.length / 2], solvedSlots[i], clearedAt + i * 60f, 6, 5f)
        }
        // Word by word, like a string of party crackers.
        for (i in e.puzzle.words.indices) confetti(e.puzzle.words[i].path.end, solvedSlots[i], clearedAt + i * 45f,
            (juice.confetti * 5).roundToInt(), 9f)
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
        shards.burst(tier.shards, max(1, (n * juice.sparks).roundToInt()), cell % size + .5f, cell / size + .5f, hue, atMs, speed, true)
        lasts(atMs + SPARK_MS)
    }

    /** Scraps of paper in the colours of the board. They belong to the loud densities. */
    private fun confetti(cell: Int, hue: Int, atMs: Float, n: Int, speed: Float) {
        val size = solved?.grid?.size ?: return
        if (n <= 0 || !tier.callouts) return
        shards.burst(tier.shards, n, cell % size + .5f, cell / size + .5f, max(0, hue) % WordEngine.PALETTE_SLOTS, atMs, speed, false, 1.15f)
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
        if (record > 0 && now >= recordAt) celebrate(now)
    }

    private fun celebrate(now: Float) {
        val score = record
        record = 0
        feedback.play(Sfx.NEW_BEST)
        feedback.play(Haptic.COMBO)
        if (density == WordFxDensity.OFF) return
        cheer = Callout("NEW BEST!", grouped(score), boardSize * .2f, true, CalloutTone.GOLD, now, CHEER_MS)
        shards.shower((SHOWER[density.ordinal] * juice.sparks).roundToInt(), boardSize, now)
    }

    /** Board displacement in dp. A miss shakes its head along the swipe. A big clear lands with a thump. */
    fun shake(now: Float, vertical: Boolean): Float {
        if (now < 0f || tier.punch == 0f) return 0f
        if (missed.exists && !calm) {
            val part = if (vertical) missed.direction.dr else missed.direction.dc
            return if (now > 240f) 0f else tier.punch * juice.punch * part * exp(-now / 80f) * sin(now * .062f)
        }
        if (!vertical || calm) return 0f
        val shut = now - tier.lock
        if (juice.thump > 0f && found.exists && shut in 0f..200f && (clearedAt < 0f || now < clearedAt))
            return tier.punch * juice.thump * exp(-shut / 50f) * cos(shut * .1f)
        val since = now - clearedAt
        if (clearedAt < 0f || density != WordFxDensity.HYPER || since !in 0f..260f) return 0f
        return tier.punch * .8f * juice.punch * exp(-since / 65f) * cos(since * .085f)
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
        internal const val RUNE = ShardPool.GOLD
        private const val CHEER_MS = 1250f
        private const val BOW_MS = 620f
        /** Twinkles in a new best's shower, by density. */
        private val SHOWER = intArrayOf(0, 14, 34, 54)

        /** Indexed by [JuiceLevel]. */
        internal val juices = arrayOf(
            WordJuice(pop = 0f, popMs = 0f, swings = 1f, trailMs = 0f, halo = 0f, snap = 0f, settle = 0f, hop = 0f, hopMs = 0f,
                sparks = .6f, confetti = 0f, punch = .55f, thump = 0f),
            WordJuice(pop = .12f, popMs = 170f, swings = 1f, trailMs = 180f, halo = 0f, snap = .06f, settle = 190f, hop = .16f, hopMs = 200f,
                sparks = 1f, confetti = .5f, punch = 1f, thump = 0f),
            WordJuice(pop = .2f, popMs = 300f, swings = 2.6f, trailMs = 300f, halo = .5f, snap = .11f, settle = 320f, hop = .3f, hopMs = 300f,
                sparks = 1.5f, confetti = 2f, punch = 1.4f, thump = .5f),
            WordJuice(pop = .28f, popMs = 330f, swings = 2.6f, trailMs = 360f, halo = .6f, snap = .15f, settle = 400f, hop = .5f, hopMs = 420f,
                sparks = 1.2f, confetti = 1.5f, punch = 1.6f, thump = .8f, leap = .58f, tumble = 17f, ripple = .2f, deal = 1.6f, curtain = true)
        )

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
