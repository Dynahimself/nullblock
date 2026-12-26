package dev.dyna.nullblock.ui

import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.dyna.nullblock.audio.GameFeedback
import dev.dyna.nullblock.audio.Sfx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What all three games share: one foreground clock, one queue of run changes and one countdown.
 * Main thread only. Nothing here runs unless the board is on screen, and only an unfinished
 * BLITZ run ever wakes the process by itself.
 */
@Stable
abstract class LiveSession(protected val scope: CoroutineScope, protected val feedback: GameFeedback,
    protected val clock: () -> Long) {
    /** One-line problem for the snackbar. Set back to null once shown. */
    var notice by mutableStateOf<String?>(null)
    /** The board is on screen in a resumed activity. Clocks run only while this holds. */
    var active by mutableStateOf(false)
        private set
    private var transitions by mutableIntStateOf(0)
    val busy get() = transitions > 0
    /** BLITZ time left, updated ten times a second. Read it in the clock and the bar only. */
    var timeLeftMs by mutableLongStateOf(0L)
        private set

    private var tail: Job? = null
    private var resumed = false
    private var visible = true
    private var activeSince = 0L
    protected var thinkAnchor = 0L
    private var ticker: Job? = null
    private var lastSecond = 0L
    /** True while the countdown coroutine exists. Everything else is 0 Hz. */
    internal val ticking get() = ticker?.isActive == true

    /** Feeds foreground time to an unfinished run, and closes the run if that ends it. */
    protected abstract fun advance(elapsedMs: Long)
    /** Time left on an unfinished BLITZ run. Zero whenever nothing is counting down. */
    protected abstract val countdownMs: Long
    /** What the clock face says. Unlike [countdownMs] it stays put on a finished board. */
    protected abstract val clockFaceMs: Long
    abstract fun checkpoint()

    // Foreground time

    fun setResumed(value: Boolean) {
        resumed = value
        refreshActive()
    }

    /** False while another game, another tab or a full sheet covers the board. */
    fun setVisible(value: Boolean) {
        visible = value
        refreshActive()
    }

    private fun refreshActive() {
        val next = resumed && visible
        if (next == active) return
        if (next) {
            active = true
            restartClock()
            syncTicker()
        } else {
            bankTime()
            active = false
            syncTicker()
            onHidden()
            checkpoint()
        }
    }

    /** Ends whatever the board is still playing, unseen and unheard. */
    abstract fun stopFx()

    /** The board just left the screen. */
    protected open fun onHidden() = stopFx()

    protected fun restartClock() {
        activeSince = clock()
        thinkAnchor = activeSince
    }

    protected fun bankTime() {
        if (!active) return
        val now = clock()
        val elapsed = (now - activeSince).coerceAtLeast(0)
        activeSince = now
        advance(elapsed)
        showClock()
    }

    /** Call after anything that can change the remaining time or whether it runs. */
    protected fun syncClock() {
        lastSecond = secondsLeft()
        showClock()
        syncTicker()
    }

    private fun secondsLeft() = (countdownMs + 999) / 1000

    private fun showClock() {
        timeLeftMs = clockFaceMs
        val second = secondsLeft()
        // Five quiet ticks. A time bonus lifts the second back up, so the warning can sound again.
        if (second in 1L..5L && second < lastSecond) feedback.play(Sfx.BLITZ_TICK_LOW)
        lastSecond = second
    }

    /**
     * Sleeps from one tenth to the next, and wakes exactly at zero, so an expired clock ends the
     * run by itself. A delay costs ten wake-ups a second where a frame loop would cost 120.
     */
    private fun syncTicker() {
        if (!active || busy || countdownMs == 0L) {
            ticker?.cancel()
            ticker = null
            return
        }
        if (ticking) return
        ticker = scope.launch {
            while (true) {
                val part = countdownMs % TENTH
                delay(if (part == 0L) TENTH else part.coerceAtLeast(8))
                bankTime()
                if (countdownMs == 0L) break
            }
        }
    }

    // Run changes, strictly one after another

    protected fun transition(block: suspend () -> Unit) {
        val previous = tail
        transitions++
        syncTicker()
        tail = scope.launch {
            try {
                previous?.join()
                block()
            } finally {
                transitions--
                syncTicker()
            }
        }
    }

    protected suspend fun <T> attempt(message: String, block: suspend () -> T): T? = try {
        block()
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        Log.e("NullBlock", message, ex)
        notice = message
        null
    }

    protected fun watch(receipt: Deferred<Unit>) {
        receipt.invokeOnCompletion { failure ->
            if (failure != null) scope.launch {
                Log.e("NullBlock", "Telemetry write failed", failure)
                notice = "This run could not be saved. Restart the app to keep recording."
            }
        }
    }

    private companion object {
        const val TENTH = 100L
    }
}
