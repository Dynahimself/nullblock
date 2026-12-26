package dev.dyna.nullblock.ui.words

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.dyna.nullblock.words.WordDirection
import dev.dyna.nullblock.words.WordPath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The swipe under the finger. Everything here is read inside draw lambdas only, so a drag across
 * the whole board re-records two small layers and recomposes nothing.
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

    fun press(cell: Int, boardSize: Int) {
        size = boardSize
        ray = -1
        steps = 0
        reach = 0f
        anchor = cell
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
    }

    private companion object {
        const val STICK = .1f
        /** How much of the finger's way to the next letter the capsule shows. The rest is the magnet. */
        const val LEAN = .5f
    }
}
