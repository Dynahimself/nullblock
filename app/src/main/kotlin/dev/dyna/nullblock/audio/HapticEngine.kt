package dev.dyna.nullblock.audio

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.HapticLevel
import kotlinx.coroutines.flow.StateFlow

/** Milliseconds and 1..255 amplitudes at each level. A second pulse makes a double beat. */
enum class Haptic(
    internal val subtle: Pulse, internal val strong: Pulse
) {
    PICKUP(Pulse(8, 60), Pulse(12, 130)),
    GRID_TICK(Pulse(4, 32), Pulse(6, 75)),
    DROP(Pulse(12, 95), Pulse(20, 190)),
    CLEAR(Pulse(20, 130), Pulse(32, 225)),
    COMBO(Pulse(18, 130, 45, 26, 165), Pulse(28, 200, 45, 42, 255)),
    BLAST(Pulse(38, 165), Pulse(62, 255)),
    DENIED(Pulse(10, 70, 50, 10, 70), Pulse(16, 140, 50, 16, 140)),
    GAME_OVER(Pulse(45, 110, 80, 70, 80), Pulse(70, 210, 80, 120, 150));

    internal class Pulse(val ms: Long, val amplitude: Int, val gap: Long = 0, val ms2: Long = 0,
        val amplitude2: Int = 0)
}

/** Effects are built once. Devices without a motor, and JVM tests, get a silent no-op. */
class HapticEngine(context: Context, private val settings: StateFlow<AppSettings>) {
    private val app = context.applicationContext
    private val motor = lazy(LazyThreadSafetyMode.NONE) {
        val vibrator = if (Build.VERSION.SDK_INT >= 31) {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") app.getSystemService(Vibrator::class.java)
        }
        vibrator?.takeIf { it.hasVibrator() }
    }
    private val shaped by lazy(LazyThreadSafetyMode.NONE) { motor.value?.hasAmplitudeControl() == true }
    private val subtle by lazy(LazyThreadSafetyMode.NONE) { Haptic.entries.map { build(it.subtle) } }
    private val strong by lazy(LazyThreadSafetyMode.NONE) { Haptic.entries.map { build(it.strong) } }
    private var paused = false
    private var lastTick = 0L

    fun play(haptic: Haptic) {
        val level = settings.value.haptics
        if (paused || level == HapticLevel.OFF) return
        val vibrator = motor.value ?: return
        val effects = when (level) {
            HapticLevel.OFF -> return
            HapticLevel.SUBTLE -> subtle
            HapticLevel.STRONG -> strong
        }
        if (haptic == Haptic.GRID_TICK) {
            // A fast sweep over the board should purr, not saturate the motor.
            val now = SystemClock.uptimeMillis()
            if (now - lastTick < 30) return
            lastTick = now
        }
        vibrator.vibrate(effects[haptic.ordinal])
    }

    fun start() { paused = false }

    fun pause() {
        paused = true
        cancel()
    }

    fun cancel() {
        if (motor.isInitialized()) motor.value?.cancel()
    }

    private fun build(p: Haptic.Pulse): VibrationEffect {
        fun level(a: Int) = if (shaped) a else VibrationEffect.DEFAULT_AMPLITUDE
        return if (p.ms2 == 0L) VibrationEffect.createOneShot(p.ms, level(p.amplitude))
        else if (shaped) VibrationEffect.createWaveform(longArrayOf(p.ms, p.gap, p.ms2),
            intArrayOf(p.amplitude, 0, p.amplitude2), -1)
        else VibrationEffect.createWaveform(longArrayOf(0, p.ms, p.gap, p.ms2), -1)
    }
}
