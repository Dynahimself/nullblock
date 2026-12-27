package dev.dyna.nullblock.audio

import dev.dyna.nullblock.data.SoundPack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tan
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
    WORD_INVALID, WORD_BONUS, WORD_HINT, WORD_WAVE, WORD_ALL_FOUND,
    NEW_BEST, UI_POP;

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
 * Offline synthesis of every clip in every pack. A pack is its own set of instruments and its own
 * arrangement of each event. The scales are shared, so a streak climbs in tune whichever pack plays it.
 *
 * Every clip starts and ends at zero under a raised-cosine ramp, so nothing clicks when SoundPool
 * starts, steals or stops a voice. Loudness belongs to the event and not to the pack: see [Mix.finish].
 */
internal object Synth {
    const val RATE = 44_100

    fun render(sfx: Sfx, pack: SoundPack = SoundPack.STUDIO): ShortArray = when (pack) {
        SoundPack.STUDIO -> studio(sfx)
        SoundPack.ARCADE -> arcade(sfx)
        SoundPack.COZY -> cozy(sfx)
        SoundPack.RETRO -> retro(sfx)
    }.finish(level(sfx))

    fun wav(sfx: Sfx, pack: SoundPack = SoundPack.STUDIO): ByteArray {
        val pcm = render(sfx, pack)
        val bytes = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(pcm.size * 2)
        bytes.asShortBuffer().put(pcm)
        return bytes.array()
    }

    /** Target loudness in dB, as measured by [loudness]. Ticks under the finger sit far below rewards. */
    private fun level(sfx: Sfx): Double = when (sfx) {
        Sfx.GRID_TICK -> -34.5
        Sfx.WORD_TICK -> -33.5
        Sfx.PICKUP -> -26.5
        Sfx.UI_POP, Sfx.BLITZ_TICK_LOW, Sfx.CRYSTAL_INVALID, Sfx.WORD_INVALID -> -25.5
        Sfx.DROP -> -24.5
        Sfx.CRYSTAL_SWAP, Sfx.ZEN_RELIEF -> -21.5
        Sfx.NOVA_BOOM, Sfx.ARMOR_CRACK -> -20.5
        Sfx.ABILITY_USE, Sfx.GAME_OVER, Sfx.WORD_HINT -> -19.0
        Sfx.PRISM_LASER, Sfx.ARMOR_SHATTER, Sfx.AMP_CHIME, Sfx.CRYSTAL_BEAM, Sfx.CRYSTAL_NOVA,
        Sfx.CRYSTAL_SHUFFLE -> -18.0
        Sfx.CRYSTAL_PRISM, Sfx.WORD_BONUS, Sfx.WORD_WAVE -> -17.0
        // The streak ladders, and the rewards at the end of a board.
        else -> -16.0
    }

    /** C major pentatonic from C5. Eight steps climb a tenth without a sour interval. */
    private val blocks = doubleArrayOf(523.25, 587.33, 659.25, 783.99, 880.0, 1046.5, 1174.66, 1318.51)
    /** D major without its fourth. Brighter than the block scale and never in its key. */
    private val crystals = doubleArrayOf(587.33, 659.25, 739.99, 880.0, 987.77, 1108.73, 1318.51, 1479.98)
    /** F major pentatonic from F4, a warm register below the other two games. */
    private val words = doubleArrayOf(349.23, 392.0, 440.0, 523.25, 587.33, 698.46, 783.99, 880.0)

    /** Any degree of a scale of [size] notes, carried into the octaves around the eight that are written out. */
    private fun DoubleArray.at(i: Int, size: Int = 5): Double =
        if (i < 0) at(i + size, size) / 2 else if (i > 7) at(i - size, size) * 2 else this[i]

    /** Equal-tempered MIDI note. 60 is middle C. */
    private fun hz(note: Int): Double = 440 * 2.0.pow((note - 69) / 12.0)

    // ---------------------------------------------------------------- STUDIO
    // Rosewood, glass rims, strings and small bells, recorded close in a warm room.

    /** A struck bar over its tube: the tube answers a hair sharp, so the note breathes as it fades. */
    private fun Mix.marimba(f: Double, at: Double = 0.0, amp: Double = 1.0) {
        sine(f, amp, .125, at)
        sine(f * 1.003, .28 * amp, .21, at, .012)
        sine(f * 3.93, .24 * amp, .03, at)
        sine(f * 9.2, .06 * amp, .009, at)
        noise(1100.0, .8, .5 * amp, .004, at)
    }

    /** A struck glass rim: slow beating pairs with sparse, stretched overtones and no wooden knock. */
    private fun Mix.glass(f: Double, at: Double = 0.0, amp: Double = 1.0, ring: Double = 1.0) {
        sine(f, amp, .19 * ring, at, .0025)
        sine(f * 1.0045, .42 * amp, .27 * ring, at, .004)
        sine(f * 2.756, .26 * amp, .09 * ring, at, .002)
        sine(f * 2.768, .12 * amp, .12 * ring, at, .004)
        sine(f * 5.404, .1 * amp, .032 * ring, at)
    }

    /** A plucked string: whole-number harmonics, each dying faster than the one below. */
    private fun Mix.harp(f: Double, at: Double = 0.0, amp: Double = 1.0) {
        sine(f, amp, .26, at, .002)
        sine(f * 2, .45 * amp, .15, at)
        sine(f * 3, .25 * amp, .095, at)
        sine(f * 4, .12 * amp, .06, at)
        sine(f * 5, .06 * amp, .04, at)
        noise(f * 4, 1.2, .22 * amp, .004, at)
    }

    private fun Mix.bell(f: Double, at: Double = 0.0, amp: Double = 1.0) {
        sine(f, amp, .32, at, .006)
        sine(f * 1.002, .3 * amp, .42, at, .02)
        sine(f * 2.003, .3 * amp, .18, at, .004)
        sine(f * 3.01, .11 * amp, .09, at, .003)
    }

    /** A hollow wooden box: a falling body, two box modes and the knuckle that struck it. */
    private fun Mix.wood(f: Double, at: Double = 0.0, amp: Double = 1.0) {
        glide(f * 1.9, f, .018, amp, .045, at)
        sine(f * 2.9, .42 * amp, .02, at)
        sine(f * 5.1, .16 * amp, .009, at)
        noise(1500.0, .7, .5 * amp, .0045, at)
    }

    private fun Mix.metal(f: Double, tau: Double, at: Double = 0.0, amp: Double = 1.0) {
        sine(f, amp, tau, at)
        sine(f * 1.58, .6 * amp, tau * .8, at)
        sine(f * 2.24, .35 * amp, tau * .6, at)
    }

    private fun studio(sfx: Sfx): Mix = when (sfx) {
        Sfx.PICKUP -> Mix(46).apply { sine(1240.0, 1.0, .006); sine(620.0, .7, .01); noise(2200.0, .8, .5, .002) }
        Sfx.GRID_TICK -> Mix(24).apply { sine(940.0, 1.0, .0045); sine(2350.0, .25, .002) }
        Sfx.DROP -> Mix(190).apply { wood(150.0); sine(612.0, .5, .022); sine(1130.0, .2, .012) }
        in Sfx.CLEAR_1..Sfx.CLEAR_8 -> Mix(480).apply {
            val f = blocks[sfx.ordinal - Sfx.CLEAR_1.ordinal]
            marimba(f)
            marimba(f * 1.5, .038, .36)
            glass(f * 2, .07, .12)
        }
        Sfx.NOVA_BOOM -> Mix(500).apply {
            glide(170.0, 46.0, .055, 1.0, .13, drive = 1.6)
            noise(260.0, .6, 2.6, .09, attack = .003)
            noise(1100.0, .6, .9, .035)
            sine(196.0, .3, .11)
        }
        Sfx.PRISM_LASER -> Mix(290).apply {
            for (i in 0..4) glass(hz(91 - i * 3), i * .022, .5 - i * .05, .45)
            glide(2100.0, 520.0, .07, .8, .085, attack = .004)
        }
        Sfx.ARMOR_CRACK -> Mix(140).apply {
            metal(1180.0, .024)
            noise(2600.0, .7, 1.3, .007)
            noise(1900.0, .8, .8, .006, .03)
            sine(290.0, .5, .02)
        }
        Sfx.ARMOR_SHATTER -> Mix(400).apply {
            noise(2800.0, .6, 1.4, .02)
            for (i in 0..6) metal(1100 * 1.14.pow(i * 5 % 7), .03, i * .027, .42)
            for (i in 0..3) glass(1760 * 1.19.pow(i * 3 % 4), .05 + i * .04, .25, .5)
        }
        Sfx.AMP_CHIME -> Mix(560).apply { bell(hz(86), 0.0, .7); marimba(hz(86), 0.0, .5); bell(hz(93), .055, .6) }
        Sfx.PERFECT_CLEAR -> Mix(1200).apply {
            for ((i, n) in intArrayOf(60, 67, 72, 76, 83, 86).withIndex()) {
                bell(hz(n), i * .052, 1 - i * .09)
                marimba(hz(n), i * .052, .4)
            }
            for (i in 0..3) glass(hz(96 + i * 2 + i / 2), .36 + i * .05, .12)
        }
        Sfx.ABILITY_USE -> Mix(320).apply {
            glide(330.0, 1150.0, .1, .8, .075, attack = .012)
            glide(495.0, 1725.0, .1, .32, .06, attack = .012)
            glass(hz(86), .085, .4, .4)
        }
        Sfx.GAME_OVER -> Mix(1000).apply {
            bell(hz(64)); bell(hz(60), .17, .9); bell(hz(53), .34)
            marimba(hz(64), 0.0, .4); marimba(hz(60), .17, .4); marimba(hz(53), .34, .5)
        }
        // Swells instead of striking: the board exhales.
        Sfx.ZEN_RELIEF -> Mix(1250).apply {
            for ((i, n) in intArrayOf(53, 60, 64, 67, 72).withIndex()) {
                sine(hz(n), 1 - i * .12, .4, i * .07, .19)
                sine(hz(n) * 1.004, .4 - i * .05, .4, i * .07, .22)
            }
        }
        Sfx.BLITZ_TICK_LOW -> Mix(80).apply { sine(1240.0, 1.0, .008); sine(410.0, .8, .015); noise(1800.0, 1.0, .3, .002) }
        Sfx.CRYSTAL_SWAP -> Mix(150).apply {
            glide(1000.0, 1750.0, .04, .8, .03, attack = .004)
            noise(3200.0, 1.0, .35, .025, attack = .006)
            glass(2093.0, .034, .45, .18)
        }
        Sfx.CRYSTAL_INVALID -> Mix(270).apply { wood(104.0, 0.0); wood(92.0, .095, .8) }
        in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 -> Mix(600).apply {
            val f = crystals[sfx.ordinal - Sfx.CRYSTAL_CASCADE_1.ordinal]
            glass(f)
            glass(f * 1.5, .045, .3)
            glass(f * 2, .09, .13)
        }
        Sfx.CRYSTAL_BEAM -> Mix(380).apply {
            glide(880.0, 2350.0, .13, .7, .1, attack = .02)
            glide(1320.0, 3525.0, .13, .3, .08, attack = .02)
            for (i in 0..3) glass(crystals[i * 2], i * .03, .3, .5)
        }
        Sfx.CRYSTAL_NOVA -> Mix(660).apply {
            glide(170.0, 42.0, .05, 1.2, .14, drive = 1.6)
            noise(420.0, .6, 1.8, .05)
            noise(2600.0, .7, .5, .012)
            for (i in 0..5) glass(crystals[intArrayOf(7, 3, 6, 4, 5, 2)[i]] * 2, .03 + i * .034, .28)
        }
        Sfx.CRYSTAL_PRISM -> Mix(780).apply {
            for (i in 0..7) glass(crystals[i] * 2, i * .036, 1 - i * .055)
            sine(293.66, .5, .26, 0.0, .05)
        }
        Sfx.CRYSTAL_MEGA -> Mix(1420).apply {
            glide(133.0, 73.42, .06, 1.0, .42, attack = .008)
            for ((i, n) in intArrayOf(62, 69, 74, 78, 85, 88).withIndex()) bell(hz(n), i * .03, .62 - i * .05)
            for (i in 0..5) glass(crystals.at(i + 5, 6), .2 + i * .05, .2)
        }
        Sfx.CRYSTAL_SHUFFLE -> Mix(540).apply {
            noise(2400.0, .8, .3, .1, 0.0, .12)
            for (i in 0..12) glass(crystals.at(3 + i * 5 % 11, 6), i * .029, .8, .25)
        }
        // A quill's nib touching paper, once for every letter the swipe takes in.
        Sfx.WORD_TICK -> Mix(28).apply { sine(1318.51, 1.0, .0055); sine(1975.53, .35, .003); noise(3000.0, 1.0, .5, .002) }
        // A short strum: the streak's own string, then its fifth and its octave.
        in Sfx.WORD_FIND_1..Sfx.WORD_FIND_8 -> Mix(640).apply {
            val f = words[sfx.ordinal - Sfx.WORD_FIND_1.ordinal]
            harp(f)
            harp(f * 1.5, .046, .42)
            harp(f * 2, .092, .3)
        }
        // Two strings stopped by a palm. A nudge and not a buzzer.
        Sfx.WORD_INVALID -> Mix(200).apply {
            for ((i, n) in intArrayOf(58, 53).withIndex()) {
                for (k in 1..4) sine(hz(n) * k, .9 / k.toDouble().pow(1.3), .032, i * .062, .002)
                noise(700.0, .7, .5, .006, i * .062)
            }
        }
        Sfx.WORD_BONUS -> Mix(680).apply { bell(hz(84), 0.0, .8); harp(hz(89), .055, .8); bell(hz(93), .11, .7) }
        // Drawn upwards with a soft bow, so a hint never sounds like a find.
        Sfx.WORD_HINT -> Mix(760).apply {
            for (i in 0..3) {
                sine(words[i * 2], 1 - i * .1, .16, i * .075, .035)
                sine(words[i * 2] * 2, .22, .1, i * .075, .035)
            }
            bell(hz(89), .3, .3)
        }
        Sfx.WORD_WAVE -> Mix(1000).apply {
            for (i in 0..7) harp(words[i], i * .048, .6 + i * .05)
            bell(hz(89), .4, .4)
        }
        Sfx.WORD_ALL_FOUND -> Mix(1460).apply {
            harp(hz(53), 0.0, .8)
            harp(hz(60), .03, .5)
            for (i in 0..7) harp(words[i], .06 + i * .055, .45 + i * .04)
            for ((i, n) in intArrayOf(77, 81, 84).withIndex()) bell(hz(n), .56 + i * .03, .4)
        }
        // A quick marimba run lands on an open chord, and the bells stay up there.
        Sfx.NEW_BEST -> Mix(1400).apply {
            for ((i, n) in intArrayOf(67, 72, 76, 79).withIndex()) marimba(hz(n), i * .085, .75 + i * .06)
            harp(hz(48), .34, .8)
            for ((i, n) in intArrayOf(60, 67, 72, 76, 84).withIndex()) {
                harp(hz(n), .34 + i * .014, .6)
                bell(hz(n), .34 + i * .014, .4)
            }
            for (i in 0..4) glass(blocks.at(i + 5), .46 + i * .06, .17)
        }
        Sfx.UI_POP -> Mix(90).apply { sine(1046.5, 1.0, .017); sine(4113.0, .3, .006); wood(330.0, 0.0, .4) }
        else -> error("Unhandled $sfx")
    }

    // ---------------------------------------------------------------- ARCADE
    // Bright FM bells, bubbles, a tight little drum kit and brassy stabs.

    /** Struck electric glockenspiel. The modulator dies first, so the ping is bright and the tail is sweet. */
    private fun Mix.ping(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .15) {
        fm(f, 4.0, 1.5, .045, .8 * amp, tau, at)
        fm(f * 2, 1.5, 1.0, .03, .26 * amp, tau * .5, at)
        sine(f, .3 * amp, tau * 1.7, at, .004)
    }

    /** A soap bubble: the pitch leaps up as it bursts. */
    private fun Mix.bubble(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .03) {
        glide(f * .5, f * 1.35, tau * .9, amp, tau, at, .003)
        glide(f, f * 2.7, tau * .9, .22 * amp, tau * .6, at, .003)
    }

    private fun Mix.snare(at: Double = 0.0, amp: Double = 1.0) {
        noise(2300.0, .6, 1.3 * amp, .028, at)
        noise(4800.0, .8, .6 * amp, .018, at)
        glide(330.0, 190.0, .012, .6 * amp, .03, at)
    }

    private fun Mix.kick(at: Double = 0.0, amp: Double = 1.0) {
        glide(320.0, 68.0, .022, amp, .075, at, drive = 1.4)
        noise(1900.0, .7, .4 * amp, .004, at)
    }

    /** One note of a synth-brass chord, two detuned players wide. */
    private fun Mix.brass(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .16) {
        fm(f, 1.0, 1.5, .09, .6 * amp, tau, at, .006)
        fm(f * 1.005, 2.0, .7, .07, .4 * amp, tau * 1.2, at, .009)
    }

    private fun arcade(sfx: Sfx): Mix = when (sfx) {
        Sfx.PICKUP -> Mix(52).apply { bubble(880.0, 0.0, 1.0, .011) }
        Sfx.GRID_TICK -> Mix(24).apply { fm(1174.66, 2.0, 1.0, .003, 1.0, .0045) }
        Sfx.DROP -> Mix(190).apply { kick(); bubble(430.0, .006, .55, .02) }
        // Pop, ping and a two-note grace on top: the match-game reward in half a second.
        in Sfx.CLEAR_1..Sfx.CLEAR_8 -> Mix(460).apply {
            val i = sfx.ordinal - Sfx.CLEAR_1.ordinal
            bubble(blocks[i] * .5, 0.0, .6, .022)
            brass(blocks[i], .012, .5, .1)
            ping(blocks[i], .012)
            ping(blocks.at(i + 2), .055, .42)
            ping(blocks.at(i + 5), .1, .4)
            snare(.008, .22)
        }
        Sfx.NOVA_BOOM -> Mix(480).apply {
            kick(0.0, 1.2)
            glide(260.0, 52.0, .09, .8, .14, drive = 2.2)
            noise(900.0, .5, 1.8, .08, attack = .003)
            snare(.012, .6)
            for (i in 0..3) bubble(330.0 + 110 * i, .1 + i * .035, .3, .02)
        }
        Sfx.PRISM_LASER -> Mix(280).apply {
            glide(2900.0, 420.0, .055, .8, .08)
            glide(2915.0, 630.0, .05, .4, .07)
            noise(3200.0, .9, .35, .03)
            ping(hz(91), .06, .3, .07)
        }
        Sfx.ARMOR_CRACK -> Mix(150).apply { snare(0.0, 1.0); fm(620.0, 1.41, 2.0, .02, .7, .03); snare(.034, .5) }
        Sfx.ARMOR_SHATTER -> Mix(400).apply {
            snare(0.0, 1.2)
            kick(0.0, .7)
            for (i in 0..7) ping(hz(84 + intArrayOf(12, 7, 9, 4, 7, 2, 4, 0)[i]), .02 + i * .026, .42, .045)
        }
        Sfx.AMP_CHIME -> Mix(440).apply { for (i in 0..2) ping(hz(intArrayOf(79, 86, 91)[i]), i * .042, .8 + i * .1, .11) }
        Sfx.PERFECT_CLEAR -> Mix(1150).apply {
            kick(); snare(.0, .4)
            for ((i, n) in intArrayOf(72, 76, 79, 84, 88, 91).withIndex()) ping(hz(n), i * .05, .7)
            for (n in intArrayOf(60, 67, 72, 76, 79)) brass(hz(n), .3, .5, .24)
            kick(.3, .8); snare(.3, .6)
            for (i in 0..5) ping(hz(intArrayOf(96, 91, 98, 93, 100, 96)[i]), .4 + i * .06, .24, .09)
        }
        Sfx.ABILITY_USE -> Mix(340).apply {
            glide(240.0, 1500.0, .09, .7, .07, attack = .008)
            fm(392.0, 2.0, 2.0, .08, .4, .07, attack = .01)
            ping(hz(88), .09, .6, .07)
            ping(hz(93), .125, .5, .06)
        }
        Sfx.GAME_OVER -> Mix(950).apply {
            for ((i, n) in intArrayOf(67, 64, 60).withIndex()) { brass(hz(n), i * .15, .8, .13); ping(hz(n), i * .15, .5) }
            for (n in intArrayOf(48, 53, 57)) brass(hz(n), .45, .7, .2)
            kick(.45, .7)
        }
        Sfx.ZEN_RELIEF -> Mix(1150).apply {
            for ((i, n) in intArrayOf(57, 60, 65, 67, 72).withIndex()) fm(hz(n), 1.0, .8, .3, .8 - i * .08, .34, i * .055, .14)
            for (i in 0..4) bubble(hz(72 + intArrayOf(0, 5, 3, 7, 12)[i]), .18 + i * .09, .16, .028)
        }
        Sfx.BLITZ_TICK_LOW -> Mix(80).apply { fm(880.0, 2.0, 1.4, .008, 1.0, .013); noise(2600.0, 1.0, .4, .003) }
        Sfx.CRYSTAL_SWAP -> Mix(140).apply { bubble(620.0, 0.0, .8, .022); bubble(930.0, .045, .9, .022) }
        Sfx.CRYSTAL_INVALID -> Mix(230).apply {
            for (i in 0..1) { glide(300.0 - 50 * i, 150.0, .04, 1.0, .036, i * .09, .003, 1.2); noise(700.0, .8, .4, .008, i * .09) }
        }
        in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 -> Mix(540).apply {
            val i = sfx.ordinal - Sfx.CRYSTAL_CASCADE_1.ordinal
            val f = crystals[i]
            bubble(f * .75, 0.0, .5, .022)
            snare(.0, .3)
            ping(f, .01)
            for (k in 0..3) ping(crystals.at(i + intArrayOf(3, 6, 5, 8)[k], 6), .06 + k * .042, .3 - k * .04, .07)
        }
        Sfx.CRYSTAL_BEAM -> Mix(360).apply {
            glide(480.0, 2700.0, .09, .7, .09, attack = .01)
            fm(587.33, 3.0, 2.0, .1, .4, .1, attack = .01)
            noise(3000.0, .8, .4, .06, attack = .02)
            for (i in 0..4) ping(crystals.at(i + 5, 6), .05 + i * .03, .3, .05)
        }
        Sfx.CRYSTAL_NOVA -> Mix(620).apply {
            kick(0.0, 1.2); snare(.0, .8)
            glide(220.0, 50.0, .08, .7, .13, drive = 2.0)
            for (n in intArrayOf(62, 69, 74)) brass(hz(n), .02, .4, .14)
            for (i in 0..6) ping(crystals[7 - i] * 2, .06 + i * .034, .3, .06)
        }
        Sfx.CRYSTAL_PRISM -> Mix(760).apply {
            for (i in 0..11) ping(crystals.at(i % 6 + i / 6 * 3, 6), i * .032, .7 - i * .02, .08)
            for (n in intArrayOf(74, 78, 81)) brass(hz(n), .39, .32, .12)
        }
        Sfx.CRYSTAL_MEGA -> Mix(1400).apply {
            kick(0.0, 1.2); snare(.0, .7)
            for (n in intArrayOf(50, 62, 66, 69)) brass(hz(n), .0, .5, .13)
            kick(.2, .9); snare(.2, .6)
            for (n in intArrayOf(55, 67, 71, 74)) brass(hz(n), .2, .5, .13)
            kick(.4, 1.2); snare(.4, .8)
            for (n in intArrayOf(50, 62, 69, 74, 78)) brass(hz(n), .4, .55, .3)
            for (i in 0..7) ping(crystals[i] * 2, .44 + i * .045, .26, .1)
        }
        Sfx.CRYSTAL_SHUFFLE -> Mix(580).apply {
            for (i in 0..9) bubble(440 * 1.122.pow(i * 7 % 13), i * .036, .8, .018)
            snare(.38, .5)
            ping(hz(86), .38, .6, .05)
        }
        Sfx.WORD_TICK -> Mix(30).apply { bubble(1046.5, 0.0, 1.0, .006) }
        // A plucked synth string with a bubble under the thumb.
        in Sfx.WORD_FIND_1..Sfx.WORD_FIND_8 -> Mix(560).apply {
            val i = sfx.ordinal - Sfx.WORD_FIND_1.ordinal
            for (k in 0..2) {
                val f = words.at(i + intArrayOf(0, 2, 5)[k])
                fm(f, 3.0, 2.0, .08, if (k == 0) 1.0 else .45, .17, k * .045)
                sine(f, if (k == 0) .5 else .15, .26, k * .045, .004)
            }
            bubble(words[i] * 2, 0.0, .4, .02)
            ping(words[i] * 4, .14, .12, .08)
        }
        Sfx.WORD_INVALID -> Mix(250).apply { fm(207.65, 1.0, 1.4, .03, 1.0, .036, attack = .003); fm(155.56, 1.0, 1.4, .03, 1.0, .045, .07, .003) }
        Sfx.WORD_BONUS -> Mix(520).apply { for (i in 0..4) ping(hz(intArrayOf(77, 81, 84, 89, 93)[i]), i * .04, .6 + i * .08, .1) }
        Sfx.WORD_HINT -> Mix(700).apply {
            for (i in 0..2) bubble(words[i * 2 + 1] * 1.5, i * .085, .6, .034)
            fm(hz(84), 2.0, .8, .1, .5, .13, .26, .012)
            fm(hz(89), 2.0, .8, .1, .5, .13, .31, .012)
        }
        Sfx.WORD_WAVE -> Mix(960).apply {
            for (i in 0..8) { ping(words.at(i), i * .042, .6, .1); bubble(words.at(i), i * .042, .25, .018) }
            for (n in intArrayOf(65, 69, 72, 77)) brass(hz(n), .39, .45, .2)
            snare(.39, .5)
        }
        Sfx.WORD_ALL_FOUND -> Mix(1440).apply {
            for ((i, n) in intArrayOf(65, 69, 72, 77).withIndex()) { brass(hz(n), i * .09, .7, .08); ping(hz(n + 12), i * .09, .35, .08) }
            kick(.0, .8); snare(.18, .5)
            kick(.4, 1.1); snare(.4, .8)
            for (n in intArrayOf(53, 65, 69, 72, 77, 81)) brass(hz(n), .4, .5, .3)
            for (i in 0..7) ping(words[i] * 4, .48 + i * .06, .2, .1)
        }
        // Ta-ta-ta-TAA, with confetti.
        Sfx.NEW_BEST -> Mix(1420).apply {
            // Two flats below the key and home again: the oldest victory cadence in games.
            for ((i, root) in intArrayOf(56, 56, 58).withIndex()) {
                val at = i * .1
                for (n in intArrayOf(0, 4, 7)) brass(hz(root + n), at, .5, .06)
                snare(at, .45)
                ping(hz(root + 24), at, .5, .07)
            }
            kick(.3, 1.2); snare(.3, .8)
            for (n in intArrayOf(48, 60, 67, 72, 76, 79)) brass(hz(n), .3, .5, .32)
            for (i in 0..9) ping(blocks.at(3 + intArrayOf(2, 4, 3, 5, 4, 6, 5, 7, 6, 7)[i]), .34 + i * .058, .32, .1)
        }
        Sfx.UI_POP -> Mix(76).apply { bubble(620.0, 0.0, 1.0, .015); noise(2400.0, 1.0, .2, .002) }
        else -> error("Unhandled $sfx")
    }

    // ---------------------------------------------------------------- COZY
    // Felt piano, thumb piano and a music box in a small carpeted room at night.

    /** An upright with the practice felt down: the hammer is a breath and the top harmonics never arrive. */
    private fun Mix.felt(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .3) {
        sine(f, amp, tau, at, .008)
        sine(f * 1.0016, .4 * amp, tau * 1.3, at, .014)
        sine(f * 2, .3 * amp, tau * .55, at, .007)
        sine(f * 3, .1 * amp, tau * .3, at, .006)
        noise(340.0, .7, .5 * amp, .012, at, .004)
    }

    /** A wooden thumb piano: a pure tine, the box under it, and one brief far overtone. */
    private fun Mix.kalimba(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .19) {
        sine(f, amp, tau, at, .003)
        sine(f * .5, .1 * amp, .05, at, .004)
        sine(f * 5.43, .07 * amp, .013, at, .002)
        noise(480.0, .9, .5 * amp, .009, at, .002)
    }

    private fun Mix.musicBox(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .24) {
        sine(f, amp, tau, at, .003)
        sine(f * 1.0035, .4 * amp, tau * 1.2, at, .006)
        sine(f * 2, .09 * amp, tau * .5, at, .003)
        sine(f * 3.98, .07 * amp, .03, at, .002)
    }

    private fun Mix.lullaby(f: Double, at: Double = 0.0, amp: Double = 1.0, tau: Double = .34) {
        sine(f, amp, tau, at, .01)
        sine(f * 2, .24 * amp, tau * .5, at, .009)
        sine(f * 3, .07 * amp, tau * .3, at, .008)
    }

    /** A fingertip on a wooden table. */
    private fun Mix.tap(f: Double, at: Double = 0.0, amp: Double = 1.0) {
        glide(f * 1.35, f, .012, amp, .028, at, .003)
        sine(f * 2.3, .22 * amp, .014, at, .003)
        noise(560.0, .7, .7 * amp, .007, at, .002)
    }

    private fun cozy(sfx: Sfx): Mix = when (sfx) {
        Sfx.PICKUP -> Mix(80).apply { tap(520.0) }
        Sfx.GRID_TICK -> Mix(28).apply { sine(700.0, 1.0, .006, 0.0, .002); noise(600.0, .8, .4, .004, 0.0, .002) }
        Sfx.DROP -> Mix(200).apply { tap(196.0); felt(98.0, 0.0, .7, .05) }
        in Sfx.CLEAR_1..Sfx.CLEAR_8 -> Mix(620).apply {
            val i = sfx.ordinal - Sfx.CLEAR_1.ordinal
            felt(blocks[i] / 2)
            kalimba(blocks.at(i + 2) / 2, .07, .42)
            kalimba(blocks[i], .14, .34)
        }
        // A pillow and not a bomb.
        Sfx.NOVA_BOOM -> Mix(560).apply {
            glide(210.0, 88.0, .05, .8, .13, attack = .005)
            noise(360.0, .6, 1.8, .08, 0.0, .006)
            for ((i, n) in intArrayOf(48, 55, 60).withIndex()) felt(hz(n), .01 + i * .012, .5, .16)
        }
        Sfx.PRISM_LASER -> Mix(420).apply { for (i in 0..5) musicBox(blocks.at(8 - i), i * .032, .75 - i * .06, .1) }
        Sfx.ARMOR_CRACK -> Mix(170).apply { tap(310.0); tap(420.0, .036, .7); kalimba(622.25, 0.0, .3, .04) }
        Sfx.ARMOR_SHATTER -> Mix(440).apply {
            tap(240.0, 0.0, .8)
            for (i in 0..6) kalimba(blocks[intArrayOf(5, 3, 6, 2, 4, 1, 3)[i]], .01 + i * .036, .55, .06)
        }
        Sfx.AMP_CHIME -> Mix(520).apply { musicBox(hz(79)); musicBox(hz(86), .08, .8) }
        Sfx.PERFECT_CLEAR -> Mix(1450).apply {
            felt(hz(48), 0.0, .7, .5)
            for ((i, n) in intArrayOf(55, 60, 64, 67, 71).withIndex()) felt(hz(n), i * .075, .7, .42)
            for ((i, n) in intArrayOf(76, 79, 83, 86).withIndex()) musicBox(hz(n), .42 + i * .09, .4, .26)
        }
        Sfx.ABILITY_USE -> Mix(400).apply { for (i in 0..3) kalimba(hz(intArrayOf(60, 67, 72, 76)[i]), i * .042, .7 + i * .08, .1) }
        Sfx.GAME_OVER -> Mix(1300).apply {
            for ((i, n) in intArrayOf(67, 64, 60).withIndex()) felt(hz(n), i * .2, .85, .3)
            for (n in intArrayOf(41, 53, 57)) felt(hz(n), .6, .55, .3)
        }
        Sfx.ZEN_RELIEF -> Mix(1450).apply {
            for ((i, n) in intArrayOf(48, 55, 60, 64, 71).withIndex()) {
                sine(hz(n), .9 - i * .1, .42, i * .06, .24)
                sine(hz(n) * 1.003, .4, .45, i * .06, .28)
            }
            musicBox(hz(79), .5, .14); musicBox(hz(76), .68, .12)
        }
        Sfx.BLITZ_TICK_LOW -> Mix(90).apply { tap(440.0); sine(880.0, .3, .016, 0.0, .003) }
        Sfx.CRYSTAL_SWAP -> Mix(200).apply { kalimba(hz(74), 0.0, .7, .03); kalimba(hz(81), .055, .8, .036) }
        Sfx.CRYSTAL_INVALID -> Mix(260).apply { tap(165.0); tap(140.0, .1, .85); felt(hz(50), .0, .3, .06) }
        // The music box winds one tooth higher for every link of the chain.
        in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 -> Mix(680).apply {
            val i = sfx.ordinal - Sfx.CRYSTAL_CASCADE_1.ordinal
            felt(crystals[i] / 2, 0.0, .6, .16)
            musicBox(crystals[i], .045)
            musicBox(crystals.at(i + 3, 6), .12, .36)
        }
        Sfx.CRYSTAL_BEAM -> Mix(620).apply { for (i in 0..6) musicBox(crystals.at(i, 6), i * .036, .55 + i * .04, .11) }
        Sfx.CRYSTAL_NOVA -> Mix(760).apply {
            glide(140.0, 60.0, .05, .9, .13, attack = .005)
            noise(260.0, .6, 1.4, .06, 0.0, .005)
            for ((i, n) in intArrayOf(62, 69, 74, 78, 81).withIndex()) musicBox(hz(n), .03 + i * .045, .42, .17)
        }
        Sfx.CRYSTAL_PRISM -> Mix(900).apply {
            for (i in 0..7) musicBox(crystals[i], i * .05, .75 - i * .03, .17)
            lullaby(hz(50), .0, .7, .3)
        }
        Sfx.CRYSTAL_MEGA -> Mix(1480).apply {
            felt(hz(38), 0.0, .6, .5)
            for ((i, n) in intArrayOf(50, 57, 62, 66, 69, 73).withIndex()) felt(hz(n), i * .05, .6, .42)
            for ((i, n) in intArrayOf(78, 81, 85, 86, 90).withIndex()) musicBox(hz(n), .38 + i * .085, .34, .24)
        }
        Sfx.CRYSTAL_SHUFFLE -> Mix(620).apply { for (i in 0..9) kalimba(crystals[i * 3 % 8] * .75, i * .042, .7, .04) }
        Sfx.WORD_TICK -> Mix(34).apply { sine(880.0, 1.0, .007, 0.0, .002); noise(700.0, .8, .4, .004, 0.0, .002) }
        in Sfx.WORD_FIND_1..Sfx.WORD_FIND_8 -> Mix(780).apply {
            val i = sfx.ordinal - Sfx.WORD_FIND_1.ordinal
            lullaby(words[i])
            lullaby(words.at(i + 2), .07, .44)
            lullaby(words.at(i + 4), .14, .32)
            felt(words[i] / 2, 0.0, .25, .16)
        }
        Sfx.WORD_INVALID -> Mix(300).apply { felt(hz(57), 0.0, .9, .04); felt(hz(53), .08, .9, .05) }
        Sfx.WORD_BONUS -> Mix(700).apply { musicBox(hz(77), 0.0, .8, .18); musicBox(hz(81), .08, .75, .18); musicBox(hz(84), .16, .7, .18) }
        Sfx.WORD_HINT -> Mix(760).apply {
            for (i in 0..2) sine(words[i * 2], .8, .18, i * .1, .05)
            kalimba(hz(77), .3, .5, .12)
        }
        Sfx.WORD_WAVE -> Mix(1200).apply {
            for (i in 0..7) lullaby(words[i], i * .062, .6 + i * .03, .26)
            musicBox(hz(84), .52, .3); musicBox(hz(89), .6, .24)
        }
        Sfx.WORD_ALL_FOUND -> Mix(1490).apply {
            felt(hz(41), 0.0, .6, .5)
            for ((i, n) in intArrayOf(53, 57, 60, 64, 67, 69).withIndex()) lullaby(hz(n), i * .075, .7, .4)
            for ((i, n) in intArrayOf(77, 81, 84, 89).withIndex()) musicBox(hz(n), .5 + i * .1, .36, .24)
        }
        // The last bar of a lullaby, played by someone smiling.
        Sfx.NEW_BEST -> Mix(1490).apply {
            for ((i, n) in intArrayOf(67, 72, 76, 79).withIndex()) musicBox(hz(n), i * .095, .95 - i * .04, .2)
            for ((i, n) in intArrayOf(48, 55, 64, 67, 72).withIndex()) felt(hz(n), .38 + i * .018, .48, .42)
            musicBox(hz(84), .38, .55, .3)
            musicBox(hz(79), .58, .26, .24); musicBox(hz(88), .68, .32, .26)
        }
        Sfx.UI_POP -> Mix(110).apply { tap(262.0, 0.0, .6); kalimba(349.23, .004, 1.0, .024) }
        else -> error("Unhandled $sfx")
    }.soften(4200.0)

    // ---------------------------------------------------------------- RETRO
    // Two pulse channels, a triangle and a noise channel, through a clean modern filter.

    private const val TRIANGLE = 0.0
    private const val THIN = .125
    private const val LEAD = .25
    private const val SQUARE = .5

    private fun notes(vararg midi: Int) = DoubleArray(midi.size) { hz(midi[it]) }

    private fun retro(sfx: Sfx): Mix = when (sfx) {
        Sfx.PICKUP -> Mix(52).apply { chip(notes(79, 86), .014, SQUARE, 1.0, .009) }
        Sfx.GRID_TICK -> Mix(24).apply { chip(notes(84), .0, SQUARE, 1.0, .005) }
        Sfx.DROP -> Mix(150).apply { chip(notes(45), .0, TRIANGLE, 1.0, .042, bend = 2.4); chip(notes(57), .0, SQUARE, .22, .016, bend = 1.2); crunch(5200.0, .4, .009) }
        // Two quick steps up from below, then the streak's own note rings with its echo.
        in Sfx.CLEAR_1..Sfx.CLEAR_8 -> Mix(440).apply {
            val i = sfx.ordinal - Sfx.CLEAR_1.ordinal
            val run = doubleArrayOf(blocks.at(i - 2), blocks.at(i - 1), blocks[i])
            chip(run, .026, LEAD, 1.0, .085, hold = .05)
            // A square echo: the same pulse again would cancel the note's own fundamental on some steps.
            chip(run, .026, SQUARE, .24, .085, .11, .05)
            chip(run, .026, TRIANGLE, .5, .1, hold = .05)
        }
        Sfx.NOVA_BOOM -> Mix(480).apply {
            chip(notes(33), .0, TRIANGLE, 1.2, .13, bend = 3.5)
            crunch(3800.0, 1.0, .06)
            crunch(1500.0, 1.0, .13)
        }
        Sfx.PRISM_LASER -> Mix(260).apply { chip(notes(67), .0, LEAD, 1.0, .075, bend = 3.6); chip(notes(67), .0, SQUARE, .3, .06, .06, bend = 2.6) }
        Sfx.ARMOR_CRACK -> Mix(130).apply { crunch(6400.0, 1.0, .013); crunch(4200.0, .8, .014, .036); chip(notes(64), .0, SQUARE, .5, .018, bend = 1.0) }
        Sfx.ARMOR_SHATTER -> Mix(380).apply {
            crunch(7000.0, 1.0, .03)
            crunch(3600.0, .7, .05, .05)
            chip(notes(91, 86, 88, 83, 84, 79, 76, 72), .028, LEAD, .5, .05)
        }
        // The coin.
        Sfx.AMP_CHIME -> Mix(380).apply { chip(notes(83, 88), .055, SQUARE, 1.0, .085, hold = .03); chip(notes(83, 88), .055, SQUARE, .2, .08, .1, .03) }
        Sfx.PERFECT_CLEAR -> Mix(1100).apply {
            chip(notes(60, 64, 67, 72, 64, 67, 72, 76, 67, 72, 76, 79, 84), .042, LEAD, .8, .16, hold = .12, vibrato = .006)
            chip(notes(76), .0, SQUARE, .38, .16, .504, .12)
            chip(notes(48, 55, 43, 48), .168, TRIANGLE, .8, .16, hold = .14)
        }
        Sfx.ABILITY_USE -> Mix(290).apply { chip(notes(60, 64, 67, 72, 76, 79, 84), .02, LEAD, 1.0, .045); chip(notes(48), .0, TRIANGLE, .5, .06, bend = -.5) }
        Sfx.GAME_OVER -> Mix(960).apply {
            chip(notes(67, 64, 60, 57), .13, LEAD, .8, .16, hold = .14, vibrato = .008)
            chip(notes(64, 60, 57, 53), .13, SQUARE, .3, .15, .004, .14)
            chip(notes(48, 45, 41), .195, TRIANGLE, .9, .16, hold = .16)
        }
        Sfx.ZEN_RELIEF -> Mix(1100).apply {
            for ((i, n) in intArrayOf(53, 60, 64, 67).withIndex()) chip(notes(n), .0, TRIANGLE, .8 - i * .1, .3, i * .08, .1, .004, attack = .05)
            chip(notes(72, 76, 79), .11, SQUARE, .16, .15, .34, .05, attack = .02)
        }
        Sfx.BLITZ_TICK_LOW -> Mix(70).apply { chip(notes(81), .0, SQUARE, 1.0, .012, hold = .01) }
        Sfx.CRYSTAL_SWAP -> Mix(130).apply { chip(notes(74, 78, 81), .024, THIN, 1.0, .022) }
        Sfx.CRYSTAL_INVALID -> Mix(210).apply { for (i in 0..1) chip(notes(50 - i * 2), .0, SQUARE, 1.0, .022, i * .085, .025) }
        // A gem counter: root, fifth and octave flicker, then the root holds.
        in Sfx.CRYSTAL_CASCADE_1..Sfx.CRYSTAL_CASCADE_8 -> Mix(480).apply {
            val f = crystals[sfx.ordinal - Sfx.CRYSTAL_CASCADE_1.ordinal]
            chip(doubleArrayOf(f, f * 1.5, f * 2, f), .022, LEAD, .7, .09, hold = .05)
            chip(doubleArrayOf(f, f * 1.5, f * 2, f), .022, TRIANGLE, .8, .1, hold = .05)
            chip(doubleArrayOf(f * 2), .0, SQUARE, .1, .06, .16, .02)
        }
        Sfx.CRYSTAL_BEAM -> Mix(330).apply { chip(notes(86), .0, LEAD, .8, .085, bend = -.75); chip(notes(74, 81, 86, 90), .03, THIN, .5, .06) }
        Sfx.CRYSTAL_NOVA -> Mix(600).apply {
            chip(notes(35), .0, TRIANGLE, 1.1, .12, bend = 3.2)
            crunch(4600.0, 1.0, .05)
            crunch(1800.0, .7, .1)
            chip(notes(74, 78, 81, 86, 90), .035, THIN, .5, .09, .06)
        }
        Sfx.CRYSTAL_PRISM -> Mix(700).apply {
            chip(notes(74, 78, 81, 85, 78, 81, 85, 88, 81, 85, 88, 90), .034, THIN, .9, .1, hold = .03)
            chip(notes(50, 57), .2, TRIANGLE, .7, .12, hold = .1)
        }
        Sfx.CRYSTAL_MEGA -> Mix(1360).apply {
            crunch(3600.0, .5, .05)
            chip(notes(62, 66, 69, 74, 66, 69, 74, 78, 69, 74, 78, 81, 86), .046, LEAD, .8, .2, hold = .2, vibrato = .007)
            chip(notes(62, 69, 74, 78), .184, SQUARE, .35, .2, hold = .2)
            chip(notes(38, 45, 38, 50), .184, TRIANGLE, 1.0, .2, hold = .2)
        }
        Sfx.CRYSTAL_SHUFFLE -> Mix(540).apply { chip(notes(74, 81, 78, 85, 76, 83, 79, 86, 78, 85, 81, 88, 86), .03, THIN, 1.0, .05) }
        Sfx.WORD_TICK -> Mix(28).apply { chip(notes(88), .0, SQUARE, 1.0, .006) }
        // The triangle sings the word's note, and a pulse repeats it from further and further away.
        in Sfx.WORD_FIND_1..Sfx.WORD_FIND_8 -> Mix(520).apply {
            val i = sfx.ordinal - Sfx.WORD_FIND_1.ordinal
            chip(doubleArrayOf(words[i]), .0, TRIANGLE, 1.0, .07, hold = .05)
            chip(doubleArrayOf(words.at(i + 2), words.at(i + 5)), .035, LEAD, .4, .03, .07, .02)
            for (k in 1..3) chip(doubleArrayOf(words[i]), .0, SQUARE, .8 - k * .2, .035, .07 + k * .085, .02)
        }
        Sfx.WORD_INVALID -> Mix(190).apply { chip(notes(56, 51), .06, SQUARE, 1.0, .03, hold = .02) }
        Sfx.WORD_BONUS -> Mix(460).apply { chip(notes(77, 81, 84, 89), .045, SQUARE, .9, .1, hold = .03); chip(notes(77, 81, 84, 89), .045, SQUARE, .2, .1, .1, .03) }
        Sfx.WORD_HINT -> Mix(620).apply { chip(notes(65, 72, 69, 77), .085, TRIANGLE, 1.0, .11, hold = .05, vibrato = .006, attack = .008); chip(notes(84), .0, SQUARE, .14, .08, .3) }
        Sfx.WORD_WAVE -> Mix(900).apply {
            chip(words, .045, SQUARE, .7, .14, hold = .08, vibrato = .006)
            chip(words, .045, SQUARE, .18, .14, .1, .08)
            chip(notes(41, 48, 53), .12, TRIANGLE, .9, .15, hold = .1)
        }
        Sfx.WORD_ALL_FOUND -> Mix(1400).apply {
            chip(notes(65, 65, 69, 72, 70, 74, 77), .085, LEAD, .8, .2, hold = .25, vibrato = .007)
            chip(notes(60, 60, 65, 69, 65, 70, 72), .085, SQUARE, .32, .2, .002, .25)
            chip(notes(41, 48, 46, 53), .17, TRIANGLE, 1.0, .2, hold = .25)
        }
        // Level up.
        Sfx.NEW_BEST -> Mix(1340).apply {
            chip(notes(67, 72, 76, 79, 76, 79, 84), .07, LEAD, .8, .2, hold = .26, vibrato = .007)
            chip(notes(64, 67, 72, 76, 72, 76, 79), .07, SQUARE, .34, .2, .002, .26)
            chip(notes(48, 55, 43, 48), .14, TRIANGLE, 1.0, .2, hold = .26)
            crunch(6000.0, .25, .03, .42)
        }
        Sfx.UI_POP -> Mix(64).apply { chip(notes(76, 83), .016, SQUARE, 1.0, .012) }
        else -> error("Unhandled $sfx")
    }.soften(5500.0)

    // ---------------------------------------------------------------- DSP

    private const val TABLE = 4096
    private val sines = DoubleArray(TABLE + 1) { sin(2 * PI * it / TABLE) }

    /** Interpolated sine of a phase counted in turns, which may lag by up to four. */
    private fun turn(phase: Double): Double {
        val x = (phase + 4) * TABLE
        val whole = x.toInt()
        val i = whole and (TABLE - 1)
        return sines[i] + (sines[i + 1] - sines[i]) * (x - whole)
    }

    /** One clip under construction. Voices add to a shared buffer, and each one brings its own soft attack. */
    private class Mix(ms: Int) {
        private val out = DoubleArray(RATE * ms / 1000)
        private var seed = 0x2545F491

        private fun start(at: Double) = (at * RATE).toInt()
        /** A voice is over once it has fallen by 70 dB. */
        private fun end(from: Int, attack: Double, tau: Double) = min(out.size, from + ((attack + 8 * tau) * RATE).toInt())
        private fun rise(i: Int, length: Int) = if (i >= length) 1.0 else .5 - .5 * cos(PI * i / length)
        private fun white(): Double {
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            return seed / 2147483648.0
        }

        /** A decaying partial as a two-pole resonator: two multiplications a sample. */
        fun sine(f: Double, amp: Double, tau: Double, at: Double = 0.0, attack: Double = .0012) {
            if (f > 15_000) return
            val from = start(at)
            val ramp = (attack * RATE).toInt()
            val r = exp(-1 / (tau * RATE))
            val w = 2 * PI * f / RATE
            val a = 2 * r * cos(w)
            val b = r * r
            var y = 0.0
            var last = -amp * sin(w) / r
            for (i in from until end(from, attack, tau)) {
                out[i] += if (i - from < ramp) y * rise(i - from, ramp) else y
                val next = a * y - b * last
                last = y
                y = next
            }
        }

        /** A sine whose pitch settles from one frequency to another. Drive rounds it into something fuller. */
        fun glide(start: Double, stop: Double, bend: Double, amp: Double, tau: Double, at: Double = 0.0,
            attack: Double = .0012, drive: Double = 0.0) {
            val from = start(at)
            val ramp = (attack * RATE).toInt()
            val settle = exp(-1 / (bend * RATE))
            val fade = exp(-1 / (tau * RATE))
            val pace = stop / RATE
            var offset = (start - stop) / RATE
            var phase = 0.0
            var level = amp
            for (i in from until end(from, attack, tau)) {
                var s = turn(phase)
                if (drive > 0) s = s * (1 + drive) / (1 + drive * abs(s))
                out[i] += s * level * rise(i - from, ramp)
                phase += pace + offset
                offset *= settle
                level *= fade
            }
        }

        /** Two-operator FM. High notes get less modulation, as on any real struck thing. */
        fun fm(f: Double, ratio: Double, index: Double, dull: Double, amp: Double, tau: Double, at: Double = 0.0,
            attack: Double = .0015) {
            if (f > 12_000) return
            val from = start(at)
            val ramp = (attack * RATE).toInt()
            val dulling = exp(-1 / (dull * RATE))
            val fade = exp(-1 / (tau * RATE))
            val pace = f / RATE
            var depth = index * min(1.0, 3600 / (f * ratio)) / (2 * PI)
            var phase = 0.0
            var level = amp
            for (i in from until end(from, attack, tau)) {
                // Past -70 dB the modulator is inaudible, and half the work.
                val sway = if (depth > 3e-4) depth * turn(phase * ratio) else 0.0
                out[i] += turn(phase + sway) * level * rise(i - from, ramp)
                phase += pace
                depth *= dulling
                level *= fade
            }
        }

        /** White noise through a resonant band-pass, so a knock has a size and a hiss never has an edge. */
        fun noise(f: Double, q: Double, amp: Double, tau: Double, at: Double = 0.0, attack: Double = .0012) {
            val from = start(at)
            val ramp = (attack * RATE).toInt()
            val fade = exp(-1 / (tau * RATE))
            val g = tan(PI * min(f, 9000.0) / RATE)
            val k = 1 / q
            val a = 1 / (1 + g * (g + k))
            var band = 0.0
            var low = 0.0
            var level = amp
            for (i in from until end(from, attack, tau)) {
                val v3 = white() - low
                val v1 = a * (band + g * v3)
                val v2 = low + g * v1
                band = 2 * v1 - band
                low = 2 * v2 - low
                out[i] += k * v1 * level * rise(i - from, ramp)
                level *= fade
            }
        }

        /**
         * One chip channel. It steps through [run] without breaking phase, holds the last note and lets it
         * fade. The wave is summed from harmonics below 8.5 kHz, so it is square without ever aliasing.
         * [bend] starts the pitch that many times above its note, or below it when negative.
         */
        fun chip(run: DoubleArray, step: Double, duty: Double, amp: Double, tau: Double, at: Double = 0.0,
            hold: Double = 0.0, vibrato: Double = 0.0, bend: Double = 0.0, attack: Double = .0015) {
            val wave = cycle(duty, run.max() * (1 + max(0.0, bend) * .5))
            val from = start(at)
            val ramp = (attack * RATE).toInt()
            val stride = (step * RATE).toInt()
            val lastFrom = stride * (run.size - 1)
            val held = lastFrom + (hold * RATE).toInt()
            val fade = exp(-1 / (tau * RATE))
            val accent = exp(-1 / (.02 * RATE))
            val settle = exp(-1 / (.024 * RATE))
            val slew = 1 / (.0012 * RATE)
            var pitch = bend
            var level = 1.0
            var punch = 1.0
            var smooth = 1.0
            var phase = 0.0
            var note = 0
            for (i in from until min(out.size, from + held + (8 * tau * RATE).toInt())) {
                val t = i - from
                if (note < run.size - 1 && t >= (note + 1) * stride) {
                    note++
                    punch = 1.0
                }
                if (t > held) level *= fade
                punch *= accent
                pitch *= settle
                smooth += ((.72 + .28 * punch) * level - smooth) * slew
                val sway = if (vibrato > 0 && t > lastFrom) {
                    1 + vibrato * min(1.0, (t - lastFrom) / (.12 * RATE)) * turn(t * 6.0 / RATE)
                } else 1.0
                phase += run[note] / RATE * (1 + pitch) * sway
                phase -= phase.toInt()
                val x = phase * CYCLE
                val k = min(x.toInt(), CYCLE - 1)
                out[i] += (wave[k] + (wave[k + 1] - wave[k]) * (x - k)) * amp * smooth * rise(t, ramp)
            }
        }

        /** One period of a pulse of the given duty, or of a triangle, with its top harmonics eased out. */
        private fun cycle(duty: Double, top: Double): DoubleArray {
            val count = (8500 / top).toInt().coerceIn(3, 20)
            val wave = DoubleArray(CYCLE + 1)
            for (k in 1..count) {
                val x = PI * k / (count + 1)
                val size = sin(x) / x * if (duty > 0) 4 / (PI * k) * sin(PI * k * duty)
                    else if (k % 2 == 1) 8 / (PI * PI * k * k) else 0.0
                for (i in wave.indices) wave[i] += size * sines[(i * (TABLE / CYCLE) * k + TABLE / 4) and (TABLE - 1)]
            }
            return wave
        }

        /** The noise channel: random steps at [rate] a second, with the corners taken off. */
        fun crunch(rate: Double, amp: Double, tau: Double, at: Double = 0.0) {
            val from = start(at)
            val fade = exp(-1 / (tau * RATE))
            val slew = 1 - exp(-2 * PI * min(rate * .6, 3200.0) / RATE)
            var clock = 1.0
            var step = 0.0
            var one = 0.0
            var two = 0.0
            var level = amp
            for (i in from until end(from, .0015, tau)) {
                clock += rate / RATE
                if (clock >= 1) {
                    clock -= 1
                    step = white()
                }
                one += (step - one) * slew
                two += (one - two) * slew
                out[i] += two * level * rise(i - from, 66)
                level *= fade
            }
        }

        /** Rolls the whole clip off above [f], 12 dB an octave. */
        fun soften(f: Double): Mix {
            val slew = 1 - exp(-2 * PI * f / RATE)
            var one = 0.0
            var two = 0.0
            for (i in out.indices) {
                one += (out[i] - one) * slew
                two += (one - two) * slew
                out[i] = two
            }
            return this
        }

        /**
         * Ramps both ends to zero and sets the level by ear and not by peak. A pulse wave carries far more
         * energy under the same peak than a felt hammer does, so equal peaks would make packs jump in volume.
         */
        fun finish(target: Double): ShortArray {
            val size = out.size
            // Long enough that a note still ringing is let go of, and not cut.
            val tail = min(size * 2 / 5, RATE / 4)
            var peak = 1e-9
            for (i in 0 until 48) out[i] *= rise(i, 48)
            for (i in 0 until tail) out[size - 1 - i] *= rise(i, tail)
            for (v in out) peak = max(peak, abs(v))
            // At most 4 dB of a drum's first few milliseconds may lean into the knee below the ceiling.
            val gain = min(10.0.pow((target - loudness(out)) / 20), 1.6 * CEILING / peak)
            val bend = peak * gain > CEILING
            return ShortArray(size) {
                val v = out[it] * gain
                val over = abs(v) - KNEE
                val y = if (!bend || over <= 0) v else (KNEE + (CEILING - KNEE) * tanh(over / (CEILING - KNEE))) * sign(v)
                (y * Short.MAX_VALUE).toInt().toShort()
            }
        }
    }

    private const val CYCLE = 2048
    /** Leaves the mixer room for a few voices at once. */
    private const val CEILING = .88
    private const val KNEE = .6

    /**
     * Loudest moment of a clip in dB, as a phone plays it and an ear hears it: a small speaker loses what
     * lies under 300 Hz, hearing gains about 4 dB around 3 kHz, and both average over some 50 ms.
     */
    fun loudness(pcm: DoubleArray): Double {
        val bass = 1 - exp(-2 * PI * 300 / RATE)
        val treble = 1 - exp(-2 * PI * 1800 / RATE)
        val window = 1 - exp(-1 / (.05 * RATE))
        var low = 0.0
        var low2 = 0.0
        var mid = 0.0
        var power = 0.0
        var top = 1e-12
        for (v in pcm) {
            low += (v - low) * bass
            val high = v - low
            low2 += (high - low2) * bass
            val heard = high - low2
            mid += (heard - mid) * treble
            val shaped = heard + .6 * (heard - mid)
            power += (shaped * shaped - power) * window
            top = max(top, power)
        }
        return 10 * log10(top)
    }
}
