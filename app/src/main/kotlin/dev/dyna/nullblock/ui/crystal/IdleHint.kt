package dev.dyna.nullblock.ui.crystal

import dev.dyna.nullblock.data.SwapHint
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long one hint shows. After it the board is as still as before, until the player acts again. */
internal const val HINT_MS = 950f

internal val SwapHint.waitMs get() = when (this) {
    SwapHint.OFF -> 0L
    SwapHint.FAST_8S -> 8_000L
    SwapHint.CALM_15S -> 15_000L
}

/**
 * One pointer after a quiet while, for Crystal and Words. All it costs is a single suspended [delay]:
 * no ticks, no frames and no second round. Whatever the player does goes through [restart] or [cancel].
 * [ready] is asked when the wait begins and again when it ends. Main thread only.
 */
internal class IdleHint(private val scope: CoroutineScope, private val ready: () -> Boolean, private val show: () -> Unit) {
    private var wait: Job? = null
    val waiting get() = wait?.isActive == true

    /** Counts from the moment the board comes to rest, [settleMs] from now. */
    fun restart(hint: SwapHint, settleMs: Long) {
        cancel()
        if (hint == SwapHint.OFF || !ready()) return
        wait = scope.launch {
            delay(settleMs + hint.waitMs)
            wait = null
            if (ready()) show()
        }
    }

    fun cancel() {
        wait?.cancel()
        wait = null
    }
}

/** How strongly a hint shows at [t], from 0 to 1: in quickly, two soft breaths, and out. */
internal fun hintGlow(t: Float): Float {
    val rise = (t / .14f).coerceIn(0f, 1f)
    val fall = ((1 - t) / .26f).coerceIn(0f, 1f)
    return rise * (2 - rise) * fall * (2 - fall) * (.86f - .14f * cos(4 * PI.toFloat() * t))
}
