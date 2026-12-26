package dev.dyna.nullblock.ui.crystal

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * Finger and selection. Everything here is read inside draw lambdas only, so a swipe re-records
 * one layer and recomposes nothing.
 */
@Stable
class CrystalTouch {
    /** First half of a tap-tap swap, or -1. */
    var selected by mutableIntStateOf(-1)
    /** The gem under the finger, or -1, and how far it leans, in cells. */
    var held by mutableIntStateOf(-1)
        private set
    var leanX by mutableFloatStateOf(0f)
        private set
    var leanY by mutableFloatStateOf(0f)
        private set
    /** Cell under the finger while an ability is armed, or -1. */
    var aimed by mutableIntStateOf(-1)
    /** Changes of mind since the last swap. */
    var switches = 0

    fun press(cell: Int) {
        leanX = 0f
        leanY = 0f
        held = cell
    }

    /** The gem follows along the stronger axis only, because that is the way it can go. */
    fun lean(dx: Float, dy: Float) {
        val across = abs(dx) > abs(dy)
        leanX = if (across) dx.coerceIn(-LEAN, LEAN) else 0f
        leanY = if (across) 0f else dy.coerceIn(-LEAN, LEAN)
    }

    fun release() {
        held = -1
    }

    fun clear() {
        selected = -1
        held = -1
        aimed = -1
        switches = 0
    }

    private companion object {
        const val LEAN = .34f
    }
}
