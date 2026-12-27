package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.JuiceLevel
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

// Every number a JuiceLevel turns up or down, for the Block board and for the HUD all games share.

/** A blow to a spring at rest, given by how far it should fly. */
@Immutable
internal class Kick(val peak: Float, damping: Float, stiffness: Float) {
    val spec = spring(damping, stiffness, Strike.STILL)
    /** The speed that carries the spring exactly to [peak] before it turns back. */
    val velocity = sqrt(1 - damping * damping).let { swing -> peak * sqrt(stiffness) * exp(damping * acos(damping) / swing) }
}

/**
 * A spring that is struck, swings and comes home. A second blow catches it wherever it is, so quick
 * scoring never makes a number jump. It asks for frames only while it moves.
 */
@Stable
internal class Strike {
    private val spring = Animatable(0f, STILL)
    /** Displacement from rest. Read it while placing or drawing, never while composing. */
    val value get() = spring.value

    suspend fun hit(kick: Kick) {
        spring.animateTo(0f, kick.spec, kick.velocity)
    }

    companion object {
        /** A fifth of a percent. Nobody sees the last of the swing being cut there. */
        const val STILL = .002f
    }
}

/** What the header of every game does when a number goes up. */
@Immutable
internal class HudJuice private constructor(
    /** Null where the figure only rolls. */
    val score: Kick?, val streak: Kick?,
    /** How much "New best" grows as it is earned. Zero leaves it be. */
    val best: Float,
    /** How long the score stays gilded, and how long the streak badge glows. */
    val gildMs: Int, val glowMs: Int,
    /** How long the score takes to count up to what it is. */
    val rollMs: Int = 220
) {
    companion object {
        /** One look at the header's new words, from the first glint to the last. */
        const val BEST_MS = 420
        private val calm = HudJuice(null, null, 0f, 0, 0)
        private val lively = HudJuice(Kick(.08f, .6f, 900f), Kick(.1f, .55f, 820f), .12f, 0, 280)
        private val juicy = HudJuice(Kick(.15f, .45f, 680f), Kick(.18f, .42f, 620f), .28f, 360, 440)
        private val arcade = HudJuice(Kick(.22f, .4f, 560f), Kick(.2f, .36f, 520f), .4f, 480, 560, 420)

        fun of(level: JuiceLevel) = when (level) {
            JuiceLevel.CALM -> calm
            JuiceLevel.LIVELY -> lively
            JuiceLevel.JUICY -> juicy
            JuiceLevel.ARCADE -> arcade
        }
    }
}

/** What a move on the Block board sets off. Times are in milliseconds, sizes are shares of a tile or of the board. */
@Immutable
internal class BlockJuice private constructor(
    val level: JuiceLevel,
    /** How long a dropped piece takes to settle, and the smallest and largest it gets on the way. Zero seats it at once. */
    val landMs: Float, private val squash: Float, private val stretch: Float,
    /** Catchlight on the tiles as they seat. */
    val glint: Float,
    /** How far one cleared line knocks the board towards the player. */
    val punch: Float,
    /** How much a tile swells while the wave that takes it draws near. */
    val swell: Float,
    /** Light over a full line before it goes, and the width of the front that follows. */
    val shimmer: Float, val shimmerMs: Float, val sweep: Float,
    /** Most particles in the air at once, most from one tile, and how hard they are thrown. */
    val particles: Int, val perTile: Int, val throwSpeed: Float,
    /** Paper from each corner after a double or better. */
    val confetti: Int,
    /** Gold sparks for a new best. */
    val gold: Int,
    /** How long a clear and a new best stay on the board. */
    val clearMs: Float, val bestMs: Float,
    /** A tray piece in the hand, and back on its plate. */
    val pickup: Kick?, val putDown: Kick?,
    // From here on ARCADE alone. Zero leaves the thing where it stands.
    /** Cleared tiles leap off the board instead of collapsing in place: how hard, against a full throw. */
    val toss: Float = 0f,
    /** How far a landing shoves the tiles around it, in cells, and how long the piece takes to slide in from the hand. */
    val shove: Float = 0f, val glideMs: Float = 0f,
    /** The most a carried piece leans behind the hand, in degrees, and how far a clear rocks the board. */
    val sway: Float = 0f, val rock: Float = 0f,
    /** The wait between one piece of a new tray and the next. Each of them is thrown in by itself. */
    val dealMs: Float = 0f,
    /** The board assembles itself for a run and takes its bow after one. */
    val curtain: Boolean = false
) {
    /** Size of a landing tile, [now] milliseconds after the drop: pressed in, sprung out, at rest. */
    fun settle(now: Float): Float {
        if (now >= landMs) return 1f
        val t = now / landMs
        if (t < TURN) {
            val rest = 1 - t / TURN
            return stretch + (squash - stretch) * rest * rest
        }
        val back = (t - TURN) / (1 - TURN)
        return stretch + (1 - stretch) * back * back * (3 - 2 * back)
    }

    companion object {
        private const val TURN = .42f
        private const val PUNCH_MS = 300f
        /** The knock dies out over this many milliseconds, swinging once every [SWING]. */
        private const val FADE = 62f
        private const val SWING = 110f
        /** Brings the crest of the damped sine to one. */
        private const val CREST = 2.09f

        private val calm = BlockJuice(JuiceLevel.CALM, 0f, 1f, 1f, .42f, 0f, 0f, 0f, 1f, .8f, 40, 3, 4.5f, 0, 8, 550f, 900f, null, null)
        private val lively = BlockJuice(JuiceLevel.LIVELY, 140f, .86f, 1.06f, .5f, .011f, .05f, .34f, 95f, 1f, 96, 6, 5.5f, 0, 28,
            550f, 1050f, Kick(.06f, .55f, 1100f), Kick(-.05f, .6f, 1500f))
        private val juicy = BlockJuice(JuiceLevel.JUICY, 185f, .82f, 1.1f, .62f, .02f, .1f, .6f, 75f, 1.3f, 160, 8, 6.8f, 9, 48,
            700f, 1250f, Kick(.12f, .42f, 850f), Kick(-.1f, .45f, 1100f))
        // The tiles themselves are the show, so there are fewer splinters in it than in JUICY.
        private val arcade = BlockJuice(JuiceLevel.ARCADE, 240f, .74f, 1.15f, .62f, .026f, .1f, .66f, 75f, 1.3f, 128, 4, 7.6f, 9, 48,
            900f, 1250f, Kick(.18f, .38f, 700f), Kick(-.14f, .4f, 900f), toss = 1f, shove = .16f, glideMs = 70f, sway = 13f, rock = .9f,
            dealMs = 75f, curtain = true)

        /** Whoever asks for less motion gets it: reduced effects stop at LIVELY, and minimal ones at CALM. */
        fun of(level: JuiceLevel, intensity: FxIntensity) = when {
            level == JuiceLevel.CALM || intensity == FxIntensity.MINIMAL -> calm
            level == JuiceLevel.LIVELY || intensity == FxIntensity.REDUCED -> lively
            level == JuiceLevel.JUICY -> juicy
            else -> arcade
        }

        /** The knock itself, [age] milliseconds after the blow. Its crest is one, and before and after it there is nothing. */
        fun knock(age: Float): Float =
            if (age <= 0f || age >= PUNCH_MS) 0f else CREST * exp(-age / FADE) * sin(age * (PI.toFloat() / SWING))
    }
}

/** Size of a callout [age] milliseconds after it appears. Calm ones ease in, the others land past their size and come back. */
internal fun JuiceLevel.arrival(age: Float): Float = when (this) {
    JuiceLevel.CALM -> .94f + .06f * ramp(age, 0f, 90f)
    JuiceLevel.LIVELY -> if (age < 70f) .7f + .38f * ramp(age, 0f, 70f) else 1.08f - .08f * ramp(age, 70f, 90f)
    JuiceLevel.JUICY -> when {
        age < 80f -> .5f + .72f * ramp(age, 0f, 80f)
        age < 180f -> 1.22f - .27f * ramp(age, 80f, 100f)
        else -> .95f + .05f * ramp(age, 180f, 90f)
    }
    JuiceLevel.ARCADE -> when {
        age < 90f -> .3f + 1.04f * ramp(age, 0f, 90f)
        age < 200f -> 1.34f - .43f * ramp(age, 90f, 110f)
        age < 290f -> .91f + .13f * ramp(age, 200f, 90f)
        else -> 1.04f - .04f * ramp(age, 290f, 90f)
    }
}

/** How far a callout hangs out of true [age] milliseconds after it appears, in degrees. Only ARCADE slams them down askew. */
internal fun JuiceLevel.askew(age: Float): Float =
    if (this != JuiceLevel.ARCADE || age < 0f || age >= 420f) 0f else -9f * exp(-age / 120f) * cos(age * .021f) * (1 - age / 420f)

private fun ramp(now: Float, start: Float, length: Float) = ((now - start) / length).coerceIn(0f, 1f)
