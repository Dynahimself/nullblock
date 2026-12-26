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
    NOVA_BOOM, PRISM_LASER, ARMOR_CRACK, ARMOR_SHATTER, AMP_CHIME, PERFECT_CLEAR, ABILITY_USE, GAME_OVER,
    ZEN_RELIEF, BLITZ_TICK_LOW,
    CRYSTAL_SWAP, CRYSTAL_INVALID,
    CRYSTAL_CASCADE_1, CRYSTAL_CASCADE_2, CRYSTAL_CASCADE_3, CRYSTAL_CASCADE_4,
    CRYSTAL_CASCADE_5, CRYSTAL_CASCADE_6, CRYSTAL_CASCADE_7, CRYSTAL_CASCADE_8,
    CRYSTAL_BEAM, CRYSTAL_NOVA, CRYSTAL_PRISM, CRYSTAL_MEGA, CRYSTAL_SHUFFLE,
    WORD_TICK,
    WORD_FIND_1, WORD_FIND_2, WORD_FIND_3, WORD_FIND_4, WORD_FIND_5, WORD_FIND_6, WORD_FIND_7, WORD_FIND_8,
    WORD_INVALID, WORD_BONUS, WORD_HINT, WORD_WAVE, WORD_ALL_FOUND;

    companion object {
        /** Step 1 is the first clear of a streak. The scale holds at its top note. */
        fun clear(step: Int): Sfx = entries[CLEAR_1.ordinal + (step - 1).coerceIn(0, 7)]

        /** Depth 1 is the player's own match. The chain holds at its top note. */
        fun cascade(depth: Int): Sfx = entries[CRYSTAL_CASCADE_1.ordinal + (depth - 1).coerceIn(0, 7)]

        /** Streak 1 is the first word found without a miss. The harp holds at its top string. */
        fun wordFind(streak: Int): Sfx = entries[WORD_FIND_1.ordinal + (streak - 1).coerceIn(0, 7)]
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
    /** D lydian without its fourth and seventh neighbours. Brighter than the block scale and never in its key. */
    private val glassScale = doubleArrayOf(587.33, 659.25, 739.99, 880.0, 987.77, 1108.73, 1318.51, 1479.98)
    /** F major pentatonic from F4, a warm register below the other two games. */
    private val harpScale = doubleArrayOf(349.23, 392.0, 440.0, 523.25, 587.33, 698.46, 783.99, 880.0)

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
        // Swells instead of striking: the board exhales.
        Sfx.ZEN_RELIEF -> clip(1250, .4) { t, _ ->
            var sum = 0.0
            for ((i, f) in doubleArrayOf(174.61, 261.63, 329.63, 392.0, 523.25).withIndex()) {
                val at = t - i * .07
                if (at > 0) sum += sin(TAU * f * at) * (1 + .12 * sin(TAU * 4.5 * at)) * min(1.0, at / .19) *
                    decay(at, .42) * (1 - i * .12)
            }
            sum
        }
        Sfx.BLITZ_TICK_LOW -> clip(70, .3) { t, _ ->
            sin(TAU * 1240 * t) * decay(t, .008) + .6 * sin(TAU * 410 * t) * decay(t, .014)
        }
        Sfx.CRYSTAL_SWAP -> clip(120, .34) { t, n ->
            val slide = 1180 * t + 5200 * t * t
            sin(TAU * slide) * sin(PI * min(1.0, t / .085)) * .55 + .08 * n * decay(abs(t - .03), .02) +
                .8 * glass(2093.0, t - .062) * decay(t - .062, .02)
        }
        Sfx.CRYSTAL_INVALID -> clip(210, .56) { t, n -> thud(t, n) + .8 * thud(t - .095, n) }
        in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 -> {
            val f = glassScale[sfx.ordinal - Sfx.CRYSTAL_CASCADE_1.ordinal]
            clip(560, .56) { t, n -> glass(f, t) + .3 * glass(f * 1.5, t - .045) + .04 * n * decay(t, .0025) }
        }
        Sfx.CRYSTAL_BEAM -> clip(340, .42) { t, _ ->
            val phase = 1050 * t + 2400 * (t - .09 * (1 - exp(-t / .09)))
            (sin(TAU * phase) + .5 * sin(TAU * phase * 1.5) + .28 * sin(TAU * phase * 2.51)) *
                min(1.0, t / .02) * decay(t, .1)
        }
        Sfx.CRYSTAL_NOVA -> clip(640, .82) { t, n ->
            val sweep = 40 * t + 120 * .05 * (1 - exp(-t / .05))
            var sum = 1.5 * tanh(1.6 * sin(TAU * sweep)) * decay(t, .14) + .3 * n * decay(t, .012)
            for (i in 0..5) sum += .26 * glass(1760.0 * 1.26.pow(i * 5 % 6), t - .03 - i * .034)
            sum
        }
        Sfx.CRYSTAL_PRISM -> clip(760, .5) { t, _ ->
            var sum = 0.0
            for (i in 0..7) sum += glass(glassScale[i] * 2, t - i * .036) * (1 - i * .055)
            sum + .35 * sin(TAU * 293.66 * t) * min(1.0, t / .05) * decay(t, .26)
        }
        Sfx.CRYSTAL_MEGA -> clip(1420, .8) { t, _ ->
            var sum = 1.1 * sin(TAU * (73.42 * t + 60 * .06 * (1 - exp(-t / .06)))) * min(1.0, t / .01) * decay(t, .42)
            for ((i, f) in doubleArrayOf(293.66, 440.0, 587.33, 739.99, 1108.73, 1318.51).withIndex()) {
                sum += .62 * bell(f, t - i * .03) * (1 - i * .08)
            }
            for (i in 0..3) sum += .2 * glass(1479.98 * 1.335.pow(i), t - .2 - i * .05)
            sum
        }
        Sfx.CRYSTAL_SHUFFLE -> clip(520, .46) { t, n ->
            var sum = .05 * n * decay(abs(t - .16), .12)
            for (i in 0..12) sum += glass(1320.0 * 1.122.pow(i * 7 % 13), t - i * .029) * decay(t - i * .029, .045)
            sum
        }
        // A quill's nib touching paper, once for every letter the swipe takes in.
        Sfx.WORD_TICK -> clip(26, .17) { t, n ->
            sin(TAU * 1318.51 * t) * decay(t, .0055) + .4 * sin(TAU * 1975.53 * t) * decay(t, .003) + .18 * n * decay(t, .0022)
        }
        // A short strum: the streak's own string, then its fifth and its octave.
        in Sfx.WORD_FIND_1..Sfx.WORD_FIND_8 -> {
            val f = harpScale[sfx.ordinal - Sfx.WORD_FIND_1.ordinal]
            clip(620, .62) { t, _ -> harp(f, t) + .42 * harp(f * 1.5, t - .046) + .3 * harp(f * 2, t - .092) }
        }
        // Two strings stopped by a palm. A nudge and not a buzzer.
        Sfx.WORD_INVALID -> clip(190, .4) { t, n ->
            mute(233.08, t, n) + .85 * mute(174.61, t - .062, n)
        }
        Sfx.WORD_BONUS -> clip(560, .46) { t, _ ->
            tine(1046.5, t) + .85 * tine(1396.91, t - .055) + .75 * tine(1760.0, t - .11)
        }
        // Drawn upwards with a soft bow, so a hint never sounds like a find.
        Sfx.WORD_HINT -> clip(640, .42) { t, _ ->
            var sum = 0.0
            for (i in 0..3) {
                val at = t - i * .075
                if (at > 0) sum += min(1.0, at / .035) * sin(TAU * harpScale[i * 2] * at) * decay(at, .15) * (1 - i * .1)
            }
            sum + .3 * tine(1396.91, t - .3)
        }
        Sfx.WORD_WAVE -> clip(980, .56) { t, _ ->
            var sum = 0.0
            for (i in 0..7) sum += harp(harpScale[i], t - i * .048) * (.6 + i * .05)
            sum + .4 * tine(1396.91, t - .4)
        }
        Sfx.WORD_ALL_FOUND -> clip(1460, .7) { t, _ ->
            var sum = .8 * harp(174.61, t) + .5 * harp(261.63, t - .03)
            for (i in 0..7) sum += harp(harpScale[i], t - .06 - i * .055) * (.45 + i * .04)
            for ((i, f) in doubleArrayOf(698.46, 880.0, 1046.5).withIndex()) sum += .4 * tine(f, t - .56 - i * .03)
            sum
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

    /** A struck glass rim: a slow beating pair with sparse, stretched overtones and no wooden knock. */
    private fun glass(f: Double, t: Double): Double = if (t < 0) 0.0 else {
        min(1.0, t / .0025) * (sin(TAU * f * t) * decay(t, .19) + .42 * sin(TAU * f * 1.0045 * t) * decay(t, .26) +
            .3 * sin(TAU * f * 2.756 * t) * decay(t, .085) + .14 * sin(TAU * f * 5.404 * t) * decay(t, .03))
    }

    /** A plucked harp string: whole-number harmonics, each dying faster than the one below. */
    private fun harp(f: Double, t: Double): Double = if (t < 0) 0.0 else {
        min(1.0, t / .002) * (sin(TAU * f * t) * decay(t, .23) + .44 * sin(TAU * f * 2 * t) * decay(t, .12) +
            .24 * sin(TAU * f * 3 * t) * decay(t, .07) + .11 * sin(TAU * f * 4 * t) * decay(t, .042))
    }

    /** A kalimba tine: a pure note with one far, brief overtone from the thumb leaving the metal. */
    private fun tine(f: Double, t: Double): Double = if (t < 0) 0.0 else {
        min(1.0, t / .0018) * (sin(TAU * f * t) * decay(t, .16) + .2 * sin(TAU * f * 5.43 * t) * decay(t, .016) +
            .1 * sin(TAU * f * .5 * t) * decay(t, .05))
    }

    private fun mute(f: Double, t: Double, n: Double): Double = if (t < 0) 0.0 else {
        min(1.0, t / .002) * (sin(TAU * f * t) + .4 * sin(TAU * f * 2 * t) + .16 * sin(TAU * f * 3 * t)) * decay(t, .028) +
            .08 * n * decay(t, .003)
    }

    private fun thud(t: Double, n: Double): Double = if (t < 0) 0.0 else {
        sin(TAU * (88 * t + 70 * .018 * (1 - exp(-t / .018)))) * decay(t, .034) + .1 * n * decay(t, .003)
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
