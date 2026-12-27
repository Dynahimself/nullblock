package dev.dyna.nullblock.ui.words

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.words.WordDirection
import dev.dyna.nullblock.words.WordPath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel

/**
 * The swipe under the finger. Everything here is read inside draw lambdas only, so a drag across
 * the whole board re-records two small layers and recomposes nothing. A letter that is taken in
 * springs for a moment. [animate] draws those frames, and sleeps for as long as nothing springs,
 * finger down or not.
 */
@Stable
class WordTouch {
    /** First cell of the swipe, or -1. */
    var anchor by mutableIntStateOf(-1)
        private set
    /** Ordinal of the ray the finger is locked to, or -1 inside the first cell. */
    private var ray by mutableIntStateOf(-1)
    private var steps by mutableIntStateOf(0)
    /** Where the capsule's leading end is, in steps. Never short of the last letter, and leaning towards the next one. */
    var reach by mutableFloatStateOf(0f)
        private set
    private var size = 0
    internal var juice = WordFxController.juices[JuiceLevel.CALM.ordinal]
        private set
    // Milliseconds since each letter of the path became the newest one, and since it stopped being that.
    private val taken = FloatArray(LETTERS)
    private val passed = FloatArray(LETTERS)
    /** Bumped once per frame while a letter springs. */
    private var beat by mutableIntStateOf(0)
    private var springing = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastNanos = 0L
    private val tick: (Long) -> Unit = { now ->
        age(if (lastNanos == Long.MIN_VALUE) 0f else (now - lastNanos) / 1e6f)
        lastNanos = now
    }

    /** The cells taken in so far, from the first touched to the last. */
    val path: WordPath
        get() = when {
            anchor < 0 -> WordPath.NONE
            ray < 0 || steps == 0 -> WordPath.of(size, anchor, WordDirection.E, 1)
            else -> WordPath.of(size, anchor, WordDirection.entries[ray], steps + 1)
        }
    val length get() = if (anchor < 0) 0 else steps + 1
    /** Null until a second letter is taken in. */
    val direction: WordDirection? get() = if (steps == 0 || ray < 0) null else WordDirection.entries[ray]

    fun press(cell: Int, boardSize: Int, juiciness: JuiceLevel = JuiceLevel.CALM) {
        juice = WordFxController.juices[juiciness.ordinal]
        taken.fill(LONG_AGO)
        passed.fill(LONG_AGO)
        size = boardSize
        ray = -1
        steps = 0
        reach = 0f
        anchor = cell
        spring(0)
    }

    /** Draws the springs of one screen's fingers, for as long as that screen is up. Asks for no frame while none springs. */
    suspend fun animate() {
        while (true) {
            wake.receive()
            lastNanos = Long.MIN_VALUE
            while (springing) withFrameNanos(tick)
        }
    }

    private fun spring(letter: Int) {
        if (juice.popMs <= 0f) return
        taken[letter] = 0f
        springing = true
        beat++
        wake.trySend(Unit)
    }

    private fun age(byMs: Float) {
        val step = min(byMs, 34f)
        val last = max(juice.popMs, juice.trailMs)
        var alive = false
        for (i in 0 until LETTERS) {
            taken[i] += step
            passed[i] += step
            if (taken[i] < juice.popMs || passed[i] < juice.trailMs) alive = true
            else if (taken[i] > last) taken[i] = LONG_AGO
        }
        springing = alive && anchor >= 0
        beat++
    }

    /** How far through its spring letter [i] of the path is, from 0 to 1. Read it in draw lambdas only. */
    internal fun springOf(i: Int): Float {
        beat
        return if (juice.popMs <= 0f || i !in 0 until LETTERS) 1f else min(1f, taken[i] / juice.popMs)
    }

    /** The same for the afterglow of a letter the finger has moved on from. */
    internal fun trailOf(i: Int): Float {
        beat
        return if (juice.trailMs <= 0f || i !in 0 until LETTERS) 1f else min(1f, passed[i] / juice.trailMs)
    }

    /** Follows the finger to [x], [y]. True when the letters taken in are not the same any more. */
    fun drag(g: WordGeometry, x: Float, y: Float): Boolean {
        if (anchor < 0) return false
        val dx = (x - g.centerX(anchor)) / g.cell
        val dy = (y - g.centerY(anchor)) / g.cell
        val before = if (ray < 0) null else WordDirection.entries[ray]
        val next = g.ray(anchor, dx, dy, before)
        if (next == null) {
            val changed = steps > 0
            if (changed) spring(0)
            ray = -1
            steps = 0
            reach = 0f
            return changed
        }
        val room = g.room(anchor, next).toFloat()
        val along = g.along(next, dx, dy).coerceIn(0f, room)
        // The border between two letters is a little sticky, so a finger resting on it does not buzz.
        val count = if (next == before && abs(along - steps) < .5f + STICK) steps else along.roundToInt()
        val changed = count != steps || count > 0 && next != before
        if (changed) {
            // On a new ray everything but the first letter is another cell. What a quick finger skipped glows as well.
            val since = if (next == before) min(steps, count) else 0
            for (i in since until LETTERS) passed[i] = if (i < count) 0f else LONG_AGO
            spring(count)
        }
        ray = next.ordinal
        steps = count
        reach = if (count == 0) 0f else (count + max(0f, along - count) * LEAN).coerceAtMost(room)
        return changed
    }

    fun clear() {
        anchor = -1
        ray = -1
        steps = 0
        reach = 0f
        springing = false
    }

    private companion object {
        /** Longer than the side of any board. */
        const val LETTERS = 16
        const val LONG_AGO = 10_000f
        const val STICK = .1f
        /** How much of the finger's way to the next letter the capsule shows. The rest is the magnet. */
        const val LEAN = .5f
    }
}
