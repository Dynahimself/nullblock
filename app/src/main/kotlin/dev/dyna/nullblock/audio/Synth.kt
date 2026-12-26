package dev.dyna.nullblock.audio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

enum class Sfx {
    PICKUP, GRID_TICK, DROP,
    CLEAR_1, CLEAR_2, CLEAR_3, CLEAR_4, CLEAR_5, CLEAR_6, CLEAR_7, CLEAR_8,
    NOVA_BOOM, PRISM_LASER, ARMOR_CRACK, ARMOR_SHATTER, AMP_CHIME, PERFECT_CLEAR, ABILITY_USE, GAME_OVER;

    companion object {
        /** Step 1 is the first clear of a streak. The scale holds at its top note. */
        fun clear(step: Int): Sfx = entries[CLEAR_1.ordinal + (step - 1).coerceIn(0, 7)]
    }
}

/**
 * Offline synthesis. Every clip starts and ends at zero under a short raised-cosine ramp,
 * so nothing clicks when SoundPool starts, steals or stops a voice.
 */
internal object Synth {
    const val RATE = 44_100
    private const val TAU = 2 * PI

    /** C major pentatonic from C5. Eight steps climb a tenth without a sour interval. */
    private val scale = doubleArrayOf(523.25, 587.33, 659.25, 783.99, 880.0, 1046.5, 1174.66, 1318.51)

    fun render(sfx: Sfx): ShortArray = when (sfx) {
        Sfx.PICKUP -> clip(34, .42) { t, n ->
            sin(TAU * 1750 * t) * decay(t, .0045) + .5 * sin(TAU * 620 * t) * decay(t, .009) + .25 * n * decay(t, .0016)
        }
        Sfx.GRID_TICK -> clip(22, .16) { t, _ ->
            sin(TAU * 940 * t) * decay(t, .0042) + .35 * sin(TAU * 2350 * t) * decay(t, .0018)
        }
        Sfx.DROP -> clip(150, .74) { t, n ->
            val body = sin(TAU * (96 * t + 96 * .021 * (1 - exp(-t / .021)))) * decay(t, .042)
            body + .32 * sin(TAU * 318 * t) * decay(t, .013) + .16 * n * decay(t, .0028)
        }
        in Sfx.CLEAR_1..Sfx.CLEAR_8 -> {
            val f = scale[sfx.ordinal - Sfx.CLEAR_1.ordinal]
            clip(430, .62) { t, n -> bar(f, t) + .34 * bar(f * 1.5, t - .038) + .05 * n * decay(t, .003) }
        }
        Sfx.NOVA_BOOM -> {
            var low = 0.0
            clip(460, .84) { t, n ->
                low += .075 * (n - low)
                val sweep = 44 * t + 105 * .055 * (1 - exp(-t / .055))
                tanh(1.5 * sin(TAU * sweep)) * decay(t, .12) + 2.1 * low * decay(t, .085)
            }
        }
        Sfx.PRISM_LASER -> clip(270, .4) { t, _ ->
            val phase = 460 * t + 1500 * .07 * (1 - exp(-t / .07))
            sin(TAU * phase + 1.3 * sin(TAU * phase * 2)) * decay(t, .085) + .3 * sin(TAU * phase * 1.5) * decay(t, .06)
        }
        Sfx.ARMOR_CRACK -> clip(130, .52) { t, n ->
            metal(1180.0, t, .026) + .55 * n * decay(t, .007) + .3 * n * decay(abs(t - .031), .004)
        }
        Sfx.ARMOR_SHATTER -> clip(380, .6) { t, n ->
            var sum = .65 * n * decay(t, .022)
            for (i in 0..6) sum += .42 * metal(1320.0 * 1.17.pow(i * 5 % 7), t - i * .027, .03)
            sum
        }
        Sfx.AMP_CHIME -> clip(300, .46) { t, _ -> bar(1174.66, t) + .8 * bar(1760.0, t - .055) }
        Sfx.PERFECT_CLEAR -> clip(1150, .72) { t, _ ->
            var sum = 0.0
            for ((i, f) in doubleArrayOf(261.63, 392.0, 523.25, 659.25, 987.77, 1174.66).withIndex()) {
                sum += bell(f, t - i * .052) * (1 - i * .09)
            }
            sum
        }
        Sfx.ABILITY_USE -> clip(210, .46) { t, _ ->
            val phase = 330 * t + 2100 * t * t
            (sin(TAU * phase) + .45 * sin(TAU * phase * 1.5)) * decay(t, .07) * min(1.0, t / .012)
        }
        Sfx.GAME_OVER -> clip(920, .56) { t, _ ->
            bell(329.63, t) + .9 * bell(261.63, t - .17) + .95 * bell(174.61, t - .34)
        }
        else -> error("Unhandled $sfx")
    }

    fun wav(sfx: Sfx): ByteArray {
        val pcm = render(sfx)
        val bytes = ByteArrayOutputStream(44 + pcm.size * 2)
        fun DataOutputStream.le32(v: Int) = writeInt(Integer.reverseBytes(v))
        fun DataOutputStream.le16(v: Int) = writeShort(java.lang.Short.reverseBytes(v.toShort()).toInt())
        DataOutputStream(bytes).apply {
            writeBytes("RIFF")
            le32(36 + pcm.size * 2)
            writeBytes("WAVEfmt ")
            le32(16)
            le16(1)
            le16(1)
            le32(RATE)
            le32(RATE * 2)
            le16(2)
            le16(16)
            writeBytes("data")
            le32(pcm.size * 2)
            for (s in pcm) le16(s.toInt())
        }
        return bytes.toByteArray()
    }

    private fun decay(t: Double, tau: Double) = if (t < 0) 0.0 else exp(-t / tau)

    /** A struck marimba bar: the fundamental plus its two tuned, faster-dying overtones. */
    private fun bar(f: Double, t: Double): Double = if (t < 0) 0.0 else {
        sin(TAU * f * t) * decay(t, .105) + .26 * sin(TAU * f * 3.93 * t) * decay(t, .026) +
            .09 * sin(TAU * f * 9.2 * t) * decay(t, .009)
    }

    private fun bell(f: Double, t: Double): Double = if (t < 0) 0.0 else {
        val attack = min(1.0, t / .006)
        attack * (sin(TAU * f * t) * decay(t, .3) + .32 * sin(TAU * f * 2.003 * t) * decay(t, .17) +
            .12 * sin(TAU * f * 3.01 * t) * decay(t, .09))
    }

    private fun metal(f: Double, t: Double, tau: Double): Double = if (t < 0) 0.0 else {
        (sin(TAU * f * t) + .7 * sin(TAU * f * 1.58 * t) + .45 * sin(TAU * f * 2.24 * t)) * decay(t, tau)
    }

    private inline fun clip(ms: Int, peak: Double, voice: (t: Double, noise: Double) -> Double): ShortArray {
        val size = RATE * ms / 1000
        val raw = DoubleArray(size)
        var seed = 0x2545F491
        var top = 1e-9
        for (i in raw.indices) {
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val v = voice(i.toDouble() / RATE, seed / 2147483648.0)
            raw[i] = v * ramp(i, RATE / 900) * ramp(size - 1 - i, min(size / 3, RATE / 100))
            top = maxOf(top, abs(raw[i]))
        }
        return ShortArray(size) { (raw[it] / top * peak * Short.MAX_VALUE).toInt().toShort() }
    }

    private fun ramp(i: Int, length: Int): Double =
        if (i >= length) 1.0 else .5 - .5 * kotlin.math.cos(PI * i / length)
}
