package dev.dyna.nullblock.ui.crystal

import androidx.compose.ui.graphics.Path
import dev.dyna.nullblock.data.GemShape
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** How a facet meets the light, which always falls from the upper left. */
internal enum class Tone { HIGH, LIT, BODY, DIM, DARK }

/**
 * One cut as flat paths, one per tone, so a gem costs a handful of fills however many facets it
 * has. Coordinates run from -0.5 to 0.5 about the gem's centre, y down. [at] maps them to pixels.
 */
internal class Cut(shape: GemShape, private val at: (Float) -> Float) {
    val outline = Path()
    val tones = Array(Tone.entries.size) { Path() }
    /** The arrises between facets. */
    val ridges = Path()

    init {
        when (shape) {
            // Brilliant, seen from the side: crown, girdle and a deep pavilion.
            GemShape.DIAMOND -> {
                outline(shape.loops()[0])
                facet(Tone.LIT, -.5f, -.13f, -.28f, -.4f, -.2f, -.13f)
                facet(Tone.HIGH, -.28f, -.4f, 0f, -.4f, -.2f, -.13f)
                facet(Tone.LIT, 0f, -.4f, .2f, -.13f, -.2f, -.13f)
                facet(Tone.BODY, 0f, -.4f, .28f, -.4f, .2f, -.13f)
                facet(Tone.DIM, .28f, -.4f, .5f, -.13f, .2f, -.13f)
                facet(Tone.BODY, -.5f, -.13f, -.2f, -.13f, 0f, .47f)
                facet(Tone.LIT, -.2f, -.13f, .2f, -.13f, 0f, .47f)
                facet(Tone.DARK, .2f, -.13f, .5f, -.13f, 0f, .47f)
            }
            GemShape.HEX -> {
                val edge = shape.loops()[0]
                outline(edge)
                ring(edge, edge.scaled(.6f))
                table(edge.scaled(.6f))
            }
            // A pear: one sharp tip over a round belly.
            GemShape.TEARDROP -> {
                val edge = Trace().to(0f, -.5f).arc(0f, .125f, .355f, -33.0, 213.0, 8).closed()
                outline(edge)
                ring(edge, edge.scaled(.55f, .1f))
                table(edge.scaled(.55f, .1f))
            }
            // Step cut: a square stone with cropped corners and concentric terraces.
            GemShape.OCTAGON -> {
                val edge = shape.loops()[0]
                outline(edge)
                ring(edge, edge.scaled(.74f))
                ring(edge.scaled(.74f), edge.scaled(.46f), softer = true)
                table(edge.scaled(.46f))
            }
            // A natural prism standing on its point, three faces towards the viewer.
            GemShape.PRISM_BAR -> {
                outline(shape.loops()[0])
                facet(Tone.HIGH, -.29f, -.27f, -.02f, -.5f, -.12f, -.18f)
                facet(Tone.LIT, -.02f, -.5f, .13f, -.18f, -.12f, -.18f)
                facet(Tone.DIM, -.02f, -.5f, .29f, -.27f, .13f, -.18f)
                facet(Tone.LIT, -.29f, -.27f, -.12f, -.18f, -.12f, .3f, -.29f, .24f)
                facet(Tone.HIGH, -.12f, -.18f, -.03f, -.18f, -.12f, .12f)
                facet(Tone.BODY, -.12f, -.18f, .13f, -.18f, .13f, .3f, -.12f, .3f)
                facet(Tone.DARK, .13f, -.18f, .29f, -.27f, .29f, .24f, .13f, .3f)
                facet(Tone.BODY, -.29f, .24f, -.12f, .3f, .02f, .5f)
                facet(Tone.DIM, -.12f, .3f, .13f, .3f, .02f, .5f)
                facet(Tone.DARK, .13f, .3f, .29f, .24f, .02f, .5f)
            }
            GemShape.STAR -> {
                val edge = shape.loops()[0]
                val core = starry(5, .15f, .15f, .035f)
                outline(edge)
                ring(edge, core)
                table(core)
            }
            GemShape.HEART -> {
                val edge = heart(20)
                outline(edge)
                ring(edge, edge.scaled(.56f, -.05f))
                table(edge.scaled(.56f, -.05f))
            }
            GemShape.BLOSSOM -> {
                outline(shape.loops()[0])
                lobes(shape, 5, -90.0)
                table(radial(5, .125f, PI / 2))
            }
            GemShape.CLOVER -> {
                outline(shape.loops()[0])
                lobes(shape, 4, 45.0)
                table(radial(4, .1f, -PI / 2))
            }
            // A roof with its ridge along the middle of the horn.
            GemShape.CRESCENT -> {
                outline(shape.loops()[0])
                val steps = 8
                val out = Trace().arc(0f, 0f, .47f, 283.3, 14.7, steps).closed()
                val dip = Trace().arc(.2f, -.12f, .35f, 254.7, 43.3, steps).closed()
                val spine = FloatArray(out.size) { out[it] * .56f + dip[it] * .44f }
                for (i in 0 until steps) {
                    val a = i * 2
                    val c = a + 2
                    val mx = (out[a] + out[c]) / 2
                    val my = (out[a + 1] + out[c + 1]) / 2
                    facet(facing(mx, my), out[a], out[a + 1], out[c], out[c + 1], spine[c], spine[c + 1], spine[a], spine[a + 1])
                    facet(facing(-mx, -my).softer, dip[a], dip[a + 1], dip[c], dip[c + 1], spine[c], spine[c + 1], spine[a], spine[a + 1])
                }
            }
            GemShape.CROWN -> {
                outline(shape.loops()[0])
                facet(Tone.HIGH, -.396f, CROWN_BAND, -.418f, -.16f, -.31f, CROWN_BAND)
                facet(Tone.BODY, -.418f, -.16f, -.215f, .06f, -.19f, CROWN_BAND, -.31f, CROWN_BAND)
                facet(Tone.LIT, -.19f, CROWN_BAND, -.215f, .06f, 0f, -.31f, 0f, CROWN_BAND)
                facet(Tone.DIM, 0f, CROWN_BAND, 0f, -.31f, .215f, .06f, .19f, CROWN_BAND)
                facet(Tone.LIT, .19f, CROWN_BAND, .215f, .06f, .418f, -.16f, .31f, CROWN_BAND)
                facet(Tone.DARK, .31f, CROWN_BAND, .418f, -.16f, .396f, CROWN_BAND)
                facet(Tone.HIGH, -.396f, CROWN_BAND, -.13f, CROWN_BAND, -.125f, .41f, -.375f, .41f)
                facet(Tone.BODY, -.13f, CROWN_BAND, .13f, CROWN_BAND, .125f, .41f, -.125f, .41f)
                facet(Tone.DARK, .13f, CROWN_BAND, .396f, CROWN_BAND, .375f, .41f, .125f, .41f)
                tone(Tone.LIT, 0f, .235f, .07f, .305f, 0f, .375f, -.07f, .305f)
                for (i in crownBalls.indices step 2) tone(Tone.HIGH,
                    *radial(10, .042f, 0.0).let { p -> FloatArray(p.size) { p[it] - .016f + crownBalls[i + it % 2] } })
            }
            GemShape.PAW -> for (part in 0..4) {
                val edge = paw(part, if (part == 0) 12 else 8)
                val cx = (0 until edge.size / 2).map { edge[it * 2] }.average().toFloat()
                val cy = (0 until edge.size / 2).map { edge[it * 2 + 1] }.average().toFloat()
                outline(edge)
                ring(edge, edge.scaled(.55f, cy, cx))
                table(edge.scaled(.55f, cy, cx))
            }
            // Each ray is a ridge: one side towards the light, one away.
            GemShape.SPARKLE -> {
                val edge = shape.loops()[0]
                outline(edge)
                val n = edge.size / 2
                val arm = n / 8
                for (i in 0 until 8) {
                    val side = Trace().to(0f, 0f)
                    for (k in 0..arm) {
                        val v = (i * arm + k) % n
                        side.to(edge[v * 2], edge[v * 2 + 1])
                    }
                    val a = Math.toRadians(-90 + 45 * i + if (i % 2 == 0) 70.0 else -25.0)
                    facet(facing(cos(a).toFloat(), sin(a).toFloat()), *side.closed())
                }
                table(radial(4, .1f, -PI / 2))
            }
            // A square brilliant: its table stands on a corner and the main facets run out to the cushion's.
            GemShape.CUSHION -> {
                outline(shape.loops()[0])
                val t = .235f
                facet(Tone.HIGH, -.32f, -.435f, 0f, -.398f, .32f, -.435f, 0f, -t)
                facet(Tone.LIT, -.435f, .32f, -.398f, 0f, -.435f, -.32f, -t, 0f)
                facet(Tone.DIM, .435f, -.32f, .398f, 0f, .435f, .32f, t, 0f)
                facet(Tone.DARK, .32f, .435f, 0f, .398f, -.32f, .435f, 0f, t)
                facet(Tone.HIGH, -.435f, -.32f, -.438f, -.438f, -.32f, -.435f, 0f, -t, -t, 0f)
                facet(Tone.BODY, .32f, -.435f, .438f, -.438f, .435f, -.32f, t, 0f, 0f, -t)
                facet(Tone.DARK, .435f, .32f, .438f, .438f, .32f, .435f, 0f, t, t, 0f)
                facet(Tone.BODY, -.32f, .435f, -.438f, .438f, -.435f, .32f, -t, 0f, 0f, t)
                table(floatArrayOf(0f, -t, t, 0f, 0f, t, -t, 0f))
            }
            GemShape.SHELL -> {
                outline(shape.loops()[0])
                for (i in 0 until RIBS) for (side in 0..1) {
                    val rib = Trace().to(0f, HINGE)
                    for (k in 0..4) {
                        val u = (i + (side + k / 4.0) / 2) / RIBS
                        rib.to(scallop(u, 0), scallop(u, 1))
                    }
                    val a = Math.toRadians(ray((i + .5) / RIBS) + if (side == 0) -40 else 40)
                    facet(facing(cos(a).toFloat(), sin(a).toFloat()), *rib.closed())
                }
                facet(Tone.LIT, 0f, HINGE - .03f, 0f, .48f, -.21f, .48f, -.13f, .36f)
                facet(Tone.DIM, 0f, HINGE - .03f, .13f, .36f, .21f, .48f, 0f, .48f)
            }
            GemShape.SHIELD -> {
                val edge = Trace().to(0f, -.48f).quad(.17f, -.37f, .42f, -.39f, 2).cubic(.45f, .02f, .34f, .32f, 0f, .5f, 4)
                    .cubic(-.34f, .32f, -.45f, .02f, -.42f, -.39f, 4).quad(-.17f, -.37f, 0f, -.48f, 2).closed().let { it.copyOf(it.size - 2) }
                val field = edge.scaled(.7f, -.02f)
                outline(edge)
                ring(edge, field)
                val left = Trace()
                val right = Trace()
                for (i in 0..edge.size / 4) right.to(field[i * 2], field[i * 2 + 1])
                for (i in edge.size / 4..edge.size / 2) left.to(field[i * 2 % field.size], field[(i * 2 + 1) % field.size])
                facet(Tone.LIT, *left.closed())
                facet(Tone.DIM, *right.closed())
            }
        }
    }

    private fun outline(p: FloatArray) = outline.poly(p, at)
    private fun tone(tone: Tone, vararg p: Float) {
        if (tone != Tone.BODY) tones[tone.ordinal].poly(p, at)
    }
    private fun facet(tone: Tone, vararg p: Float) {
        tone(tone, *p)
        ridges.poly(p, at)
    }

    /** The ring of facets between [outer] and [inner], shaded by the way each edge faces. */
    private fun ring(outer: FloatArray, inner: FloatArray, softer: Boolean = false) {
        for (i in outer.indices step 2) {
            val j = (i + 2) % outer.size
            val tone = facing(outer[j + 1] - outer[i + 1], outer[i] - outer[j])
            facet(if (softer) tone.softer else tone,
                outer[i], outer[i + 1], outer[j], outer[j + 1], inner[j], inner[j + 1], inner[i], inner[i + 1])
        }
    }

    /** The flat top of the stone. Its upper left half mirrors the light. */
    private fun table(p: FloatArray) {
        facet(Tone.LIT, *p)
        val n = p.size / 2
        // The lit half starts at the vertex furthest up and left.
        val first = (0 until n).minBy { p[it * 2] + p[it * 2 + 1] * 1.2f }
        val half = FloatArray((n / 2 + 1) * 2)
        for (k in 0..n / 2) {
            val v = (first - n / 4 + k + n) % n
            half[k * 2] = p[v * 2]
            half[k * 2 + 1] = p[v * 2 + 1]
        }
        tone(Tone.HIGH, *half)
    }

    /** Petals and leaves, each folded along its own vein. */
    private fun lobes(shape: GemShape, count: Int, first: Double) {
        val steps = 12
        for (i in 0 until count) {
            val rim = shape.lobe(i, steps)
            for (side in 0..1) {
                val half = Trace()
                for (k in 0..steps / 2) half.to(rim[(side * steps / 2 + k) * 2], rim[(side * steps / 2 + k) * 2 + 1])
                val a = Math.toRadians(first + i * 360.0 / count + if (side == 0) -45 else 45)
                facet(facing(cos(a).toFloat(), sin(a).toFloat()), *half.to(0f, 0f).closed())
            }
        }
    }

    private fun facing(nx: Float, ny: Float): Tone {
        val lit = (nx * -.5f + ny * -.866f) / hypot(nx, ny)
        return when {
            lit > .7f -> Tone.HIGH
            lit > .1f -> Tone.LIT
            lit > -.4f -> Tone.BODY
            lit > -.8f -> Tone.DIM
            else -> Tone.DARK
        }
    }
    private val Tone.softer get() = if (this == Tone.HIGH) Tone.LIT else if (this == Tone.DARK) Tone.DIM else this
}

internal inline fun Path.poly(p: FloatArray, at: (Float) -> Float) {
    if (p.size < 6) return
    moveTo(at(p[0]), at(p[1]))
    for (i in 2 until p.size step 2) lineTo(at(p[i]), at(p[i + 1]))
    close()
}
