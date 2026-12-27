package dev.dyna.nullblock.ui.game

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.channels.Channel

/**
 * The weight of a carried piece, for ARCADE. It leans back from the way the hand goes and swings upright when the
 * hand stops, and the footprint under it jumps each time it finds a new place. [animate] draws those frames
 * and sleeps in between, so a piece that is only held costs nothing. Where it lands never depends on any of this.
 */
@Stable
internal class Sway {
    /** Degrees out of true. Read it in draw lambdas only, like [pulse]. */
    var tilt by mutableFloatStateOf(0f)
        private set
    /** One when the piece finds a new place, and zero 150 ms later. */
    var pulse by mutableFloatStateOf(0f)
        private set
    private var speed = 0f
    private var most = 0f
    private var moving = false
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var lastNanos = 0L
    private val tick: (Long) -> Unit = { now ->
        step(if (lastNanos == Long.MIN_VALUE) 0f else min((now - lastNanos) / 1e6f, 34f))
        lastNanos = now
    }

    /** The hand moved [cells] to the right. The piece may lean up to [most] degrees. */
    fun push(cells: Float, most: Float) {
        if (most <= 0f || cells == 0f) return
        this.most = most
        speed -= cells * STIFFNESS
        stir()
    }

    /** The piece found a new place to land. */
    fun snap(most: Float) {
        if (most <= 0f) return
        pulse = 1f
        stir()
    }

    fun clear() {
        moving = false
        speed = 0f
        if (tilt != 0f) tilt = 0f
        if (pulse != 0f) pulse = 0f
    }

    private fun stir() {
        moving = true
        wake.trySend(Unit)
    }

    /** Runs for as long as the board is up. Asks for no frame while nothing swings. */
    suspend fun animate() {
        while (true) {
            wake.receive()
            lastNanos = Long.MIN_VALUE
            while (moving) withFrameNanos(tick)
        }
    }

    private fun step(ms: Float) {
        if (!moving || ms <= 0f) return
        val dt = ms / 1000f
        speed += (-STIFFNESS * tilt - DAMPING * speed) * dt
        var next = tilt + speed * dt
        if (abs(next) > most) {
            next = next.coerceIn(-most, most)
            speed = 0f
        }
        val still = abs(next) < .2f && abs(speed) < 4f
        tilt = if (still) 0f else next
        if (still) speed = 0f
        pulse = (pulse - ms / PULSE_MS).coerceAtLeast(0f)
        if (still && pulse == 0f) moving = false
    }

    private companion object {
        /** At this stiffness a steady hand leans the piece one degree per cell a second. */
        const val STIFFNESS = 300f
        const val DAMPING = 24f
        const val PULSE_MS = 150f
    }
}
