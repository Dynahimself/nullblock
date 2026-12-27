package dev.dyna.nullblock.ui.crystal

import dev.dyna.nullblock.data.GemShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Silhouettes as plain polygons: x then y, clockwise on screen, in units of the gem from -0.5 to 0.5
 * about its centre with y down. Curves are sampled finely enough that no phone shows their corners.
 */

/** Collects an outline the way a pen would draw it. */
internal class Trace {
    private val points = ArrayList<Float>()
    private val x get() = points[points.size - 2]
    private val y get() = points[points.size - 1]
    fun to(x: Float, y: Float) = apply {
        points += x
        points += y
    }
    fun quad(cx: Float, cy: Float, x: Float, y: Float, steps: Int = 8) = cubic(this.x + (cx - this.x) * 2 / 3, this.y + (cy - this.y) * 2 / 3,
        x + (cx - x) * 2 / 3, y + (cy - y) * 2 / 3, x, y, steps)
    fun cubic(ax: Float, ay: Float, bx: Float, by: Float, x: Float, y: Float, steps: Int = 14) = apply {
        val sx = this.x
        val sy = this.y
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            val u = 1 - t
            to(u * u * u * sx + 3 * u * u * t * ax + 3 * u * t * t * bx + t * t * t * x,
                u * u * u * sy + 3 * u * u * t * ay + 3 * u * t * t * by + t * t * t * y)
        }
    }
    /** Degrees, clockwise from east. */
    fun arc(cx: Float, cy: Float, r: Float, from: Double, to: Double, steps: Int = 14) = apply {
        for (i in 0..steps) {
            val a = Math.toRadians(from + (to - from) * i / steps)
            to(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat())
        }
    }
    fun closed() = points.toFloatArray()
}

internal fun FloatArray.scaled(by: Float, cy: Float = 0f, cx: Float = 0f) =
    FloatArray(size) { if (it % 2 == 0) cx + (this[it] - cx) * by else cy + (this[it] - cy) * by }

/** The same outline drawn at both sides of the vertical axis, still clockwise. */
private fun FloatArray.mirrored(): FloatArray {
    val n = size / 2
    return FloatArray(size) { if (it % 2 == 0) -this[(n - 1 - it / 2) * 2] else this[(n - 1 - it / 2) * 2 + 1] }
}

internal fun radial(n: Int, radius: Float, start: Double, cy: Float = 0f) = FloatArray(n * 2) {
    val a = start + it / 2 * 2 * PI / n
    if (it % 2 == 0) (radius * cos(a)).toFloat() else cy + (radius * sin(a)).toFloat()
}

/** [n] tips at [outer] with dents at [inner] between them. */
internal fun starry(n: Int, outer: Float, inner: Float, cy: Float = 0f): FloatArray {
    val tips = radial(n, outer, -PI / 2, cy)
    val dents = radial(n, inner, -PI / 2 + PI / n, cy)
    return FloatArray(n * 4) { if (it % 4 < 2) tips[it / 4 * 2 + it % 4] else dents[it / 4 * 2 + it % 4 - 2] }
}

private fun polar(steps: Int, radius: (Double) -> Double) = FloatArray(steps * 2) {
    val a = -90.0 + it / 2 * 360.0 / steps
    val r = radius(a)
    (r * if (it % 2 == 0) cos(Math.toRadians(a)) else sin(Math.toRadians(a))).toFloat()
}

/** Where a ray from the origin, [off] degrees beside the centre of a circle, leaves that circle. */
private fun leaves(off: Double, distance: Double, radius: Double): Double {
    val a = Math.toRadians(off)
    val under = radius * radius - distance * distance * sin(a) * sin(a)
    return if (under < 0 || cos(a) < 0) 0.0 else distance * cos(a) + sqrt(under)
}

private fun apart(a: Double, b: Double) = abs((a - b + 540) % 360 - 180)

/** A smooth heart. The first of its [n] points is the cleft, the middle one the tip. */
internal fun heart(n: Int) = FloatArray(n * 2) {
    val t = it / 2 * 2 * PI / n
    (if (it % 2 == 0) .03 * 16 * sin(t).pow(3) else -.03 * (13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) - .075).toFloat()
}

private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, tilt: Double, n: Int = 28) = FloatArray(n * 2) {
    val a = it / 2 * 2 * PI / n
    val x = rx * cos(a)
    val y = ry * sin(a)
    val turn = Math.toRadians(tilt)
    (if (it % 2 == 0) cx + x * cos(turn) - y * sin(turn) else cy + x * sin(turn) + y * cos(turn)).toFloat()
}

private const val PETALS = 5
private const val LEAVES = 4

/** One petal or leaf of [count], from the cleft before it to the cleft after it and back to the heart of the flower. */
internal fun GemShape.lobe(index: Int, steps: Int): FloatArray {
    val count = if (this == GemShape.BLOSSOM) PETALS else LEAVES
    val span = 360.0 / count
    val axis = -90 + if (this == GemShape.BLOSSOM) index * span else 45 + index * span
    val points = Trace()
    for (i in 0..steps) {
        val a = axis - span / 2 + span * i / steps
        val r = if (this == GemShape.BLOSSOM) petal(a) else leaf(a, stem = false)
        points.to((r * cos(Math.toRadians(a))).toFloat(), (r * sin(Math.toRadians(a))).toFloat())
    }
    return points.to(0f, 0f).closed()
}

/** Cherry blossom: round petals parted well towards the eye, each with the small nick that tells it from any other flower. */
private fun petal(a: Double): Double = (0 until PETALS).maxOf {
    val off = apart(a, -90.0 + it * 360.0 / PETALS)
    leaves(off, .322, .173) - .05 * (1 - off / 9).coerceAtLeast(0.0)
}.coerceAtLeast(.19)

/** Four hearts around one point, parted almost to the middle, and the stalk. */
private fun leaf(a: Double, stem: Boolean = true): Double {
    val lobes = (0 until LEAVES * 2).maxOf { leaves(apart(a, -45.0 + it / 2 * 90 + if (it % 2 == 0) -17 else 17), .34, .135) }
    return if (stem && apart(a, 92.0) < 4.5) .52 else maxOf(lobes, .13)
}

private val crescentOut = Trace().arc(0f, 0f, .47f, 14.7, 283.3, 40).closed()
private val crescentIn = Trace().arc(.2f, -.12f, .35f, 254.7, 43.3, 30).closed()

/** The crown's two rails, and the ball on each of its points. */
internal const val CROWN_BAND = .2f
internal val crownBalls = floatArrayOf(-.415f, -.215f, 0f, -.375f, .415f, -.215f)

private val shell: FloatArray = Trace().apply {
    val steps = 60
    for (i in 0..steps) to(scallop(i / steps.toDouble(), 0), scallop(i / steps.toDouble(), 1))
    to(.13f, .36f).to(.21f, .48f).to(-.21f, .48f).to(-.13f, .36f)
}.closed()

internal const val RIBS = 5
internal const val HINGE = .4f
/** Where the fan opens, and how far round it goes, in degrees. */
private const val FAN = 205
internal const val SPREAD = 130
internal fun ray(u: Double) = FAN + SPREAD * u
/** A point on the rim of the fan, [u] of the way from left to right. */
internal fun scallop(u: Double, axis: Int): Float {
    val a = Math.toRadians(ray(u))
    val r = (.48 + .37 * sin(PI * u).pow(.75)) * (.885 + .115 * abs(sin(PI * RIBS * u)).pow(.55))
    return if (axis == 0) (r * cos(a)).toFloat() else HINGE + (r * sin(a)).toFloat()
}

/** Every outline as sharp as it was drawn. Only the paw needs more than one. */
internal fun GemShape.loops(): List<FloatArray> = when (this) {
    GemShape.DIAMOND -> listOf(floatArrayOf(-.28f, -.4f, .28f, -.4f, .5f, -.13f, 0f, .47f, -.5f, -.13f))
    GemShape.HEX -> listOf(radial(6, .495f, -PI / 2))
    GemShape.TEARDROP -> listOf(Trace().to(0f, -.5f).arc(0f, .125f, .355f, -33.0, 213.0, 40).closed())
    GemShape.OCTAGON -> listOf(floatArrayOf(-.25f, -.45f, .25f, -.45f, .45f, -.25f, .45f, .25f, .25f, .45f, -.25f, .45f, -.45f, .25f, -.45f, -.25f))
    GemShape.PRISM_BAR -> listOf(floatArrayOf(-.02f, -.5f, .29f, -.27f, .29f, .24f, .02f, .5f, -.29f, .24f, -.29f, -.27f))
    GemShape.STAR -> listOf(starry(5, .53f, .285f, .035f))
    GemShape.HEART -> listOf(heart(72))
    GemShape.BLOSSOM -> listOf(polar(240, ::petal))
    GemShape.CRESCENT -> listOf(crescentOut + crescentIn)
    GemShape.CLOVER -> listOf(polar(240, ::leaf))
    GemShape.CROWN -> listOf(Trace().to(-.375f, .41f).arc(crownBalls[0], crownBalls[1], .08f, 100.0, 392.0).to(-.215f, .06f)
        .arc(crownBalls[2], crownBalls[3], .085f, 148.0, 392.0).to(.215f, .06f)
        .arc(crownBalls[4], crownBalls[5], .08f, 148.0, 440.0).to(.375f, .41f).closed())
    GemShape.PAW -> listOf(paw(0), paw(1), paw(2), paw(3), paw(4))
    GemShape.SPARKLE -> listOf(Trace().to(0f, -.5f).quad(.11f, -.11f, .5f, 0f, 12).quad(.11f, .11f, 0f, .5f, 12).quad(-.11f, .11f, -.5f, 0f, 12)
        .quad(-.11f, -.11f, 0f, -.5f, 12).closed().let { it.copyOf(it.size - 2) })
    GemShape.CUSHION -> listOf(Trace().to(-.32f, -.435f).quad(0f, -.36f, .32f, -.435f).quad(.48f, -.48f, .435f, -.32f).quad(.36f, 0f, .435f, .32f)
        .quad(.48f, .48f, .32f, .435f).quad(0f, .36f, -.32f, .435f).quad(-.48f, .48f, -.435f, .32f).quad(-.36f, 0f, -.435f, -.32f)
        .quad(-.48f, -.48f, -.32f, -.435f).closed().let { it.copyOf(it.size - 2) })
    GemShape.SHELL -> listOf(shell)
    GemShape.SHIELD -> listOf(Trace().to(0f, -.48f).quad(.17f, -.37f, .42f, -.39f).cubic(.45f, .02f, .34f, .32f, 0f, .5f)
        .cubic(-.34f, .32f, -.45f, .02f, -.42f, -.39f).quad(-.17f, -.37f, 0f, -.48f).closed().let { it.copyOf(it.size - 2) })
}

/** The pad, then the toes from left to right. */
internal fun paw(part: Int, n: Int = 32): FloatArray = when (part) {
    0 -> FloatArray(n * 2) {
        val a = it / 2 * 2 * PI / n
        // Broad at the heel, narrow towards the toes, and a little flat underneath.
        (if (it % 2 == 0) .33 * cos(a) * (1 + .2 * sin(a)) else .245 + .225 * sin(a) * (1 - .1 * sin(a))).toFloat()
    }
    1 -> ellipse(-.39f, -.075f, .1f, .135f, -22.0, n)
    2 -> ellipse(-.15f, -.32f, .112f, .155f, -8.0, n)
    3 -> paw(2, n).mirrored()
    else -> paw(1, n).mirrored()
}

/** How far soft finishes round this outline's corners. Curves have none. */
private val GemShape.corner get() = when (this) {
    GemShape.DIAMOND, GemShape.STAR -> .075f
    GemShape.HEX, GemShape.OCTAGON, GemShape.PRISM_BAR -> .1f
    GemShape.TEARDROP -> .03f
    else -> 0f
}

/** Folds and ribs inside the outline, as open lines. A smooth finish has no facets to tell these shapes by. */
internal fun GemShape.grooves(): List<FloatArray> {
    fun spoke(degrees: Double, from: Double, to: Double, cy: Float = 0f): FloatArray {
        val a = Math.toRadians(degrees)
        return floatArrayOf((from * cos(a)).toFloat(), cy + (from * sin(a)).toFloat(), (to * cos(a)).toFloat(), cy + (to * sin(a)).toFloat())
    }
    return when (this) {
        GemShape.SHELL -> (1 until RIBS).map { spoke(ray(it / RIBS.toDouble()), .12, .6, HINGE) }
        GemShape.CROWN -> listOf(floatArrayOf(-.36f, CROWN_BAND, .36f, CROWN_BAND))
        GemShape.BLOSSOM -> (0 until PETALS).map { spoke(-90 + it * 360.0 / PETALS, .06, .17) }
        GemShape.CLOVER -> (0 until LEAVES).map { spoke(45 + it * 90.0, .07, .29) }
        else -> emptyList()
    }
}

/** The outline as candy, enamel, glass or silk would take it. */
internal fun GemShape.softLoops(): List<FloatArray> = loops().map { if (corner > 0f) it.rounded(corner) else it.thin() }

private fun FloatArray.rounded(by: Float): FloatArray {
    val n = size / 2
    val out = Trace()
    for (i in 0 until n) {
        val x = this[i * 2]
        val y = this[i * 2 + 1]
        fun towards(j: Int): Pair<Float, Float> {
            val dx = this[j * 2] - x
            val dy = this[j * 2 + 1] - y
            val far = hypot(dx, dy)
            val t = (by / far).coerceAtMost(.5f)
            return x + dx * t to y + dy * t
        }
        val (ax, ay) = towards((i + n - 1) % n)
        val (bx, by2) = towards((i + 1) % n)
        out.to(ax, ay).quad(x, y, bx, by2, 6)
    }
    return out.closed()
}

/** Outward unit normals, one per corner, as nx, ny pairs. */
private fun FloatArray.normals(): FloatArray {
    val n = size / 2
    val out = FloatArray(size)
    for (i in 0 until n) {
        val a = (i + n - 1) % n
        val c = (i + 1) % n
        // Coincident samples have no direction of their own, so the chord between the neighbours stands in.
        val dx = this[c * 2] - this[a * 2]
        val dy = this[c * 2 + 1] - this[a * 2 + 1]
        val far = hypot(dx, dy).coerceAtLeast(1e-6f)
        out[i * 2] = dy / far
        out[i * 2 + 1] = -dx / far
    }
    return out
}

private fun FloatArray.distance(x: Float, y: Float): Float {
    val n = size / 2
    var best = Float.MAX_VALUE
    for (i in 0 until n) best = minOf(best, distance(x, y, i, (i + 1) % n))
    return best
}

/** From [x], [y] to the straight line between corners [i] and [j]. */
private fun FloatArray.distance(x: Float, y: Float, i: Int, j: Int): Float {
    val ax = this[i * 2]
    val ay = this[i * 2 + 1]
    val dx = this[j * 2] - ax
    val dy = this[j * 2 + 1] - ay
    val long = dx * dx + dy * dy
    val t = if (long == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / long).coerceIn(0f, 1f)
    return hypot(x - ax - dx * t, y - ay - dy * t)
}

/** The same outline with no two corners further apart than [step], so a long edge can be cut anywhere along it. */
private fun FloatArray.fine(step: Float = .014f): FloatArray {
    val n = size / 2
    val out = Trace()
    for (i in 0 until n) {
        val j = (i + 1) % n
        val dx = this[j * 2] - this[i * 2]
        val dy = this[j * 2 + 1] - this[i * 2 + 1]
        val parts = ceil(hypot(dx, dy) / step).toInt().coerceAtLeast(1)
        for (k in 0 until parts) out.to(this[i * 2] + dx * k / parts, this[i * 2 + 1] + dy * k / parts)
    }
    return out.closed()
}

/** The same outline without the corners nobody could see, those less than [off] away from a straight line. */
private fun FloatArray.thin(off: Float = .0007f): FloatArray {
    val n = size / 2
    if (n < 4) return this
    val out = Trace().to(this[0], this[1])
    var from = 0
    for (to in 2..n) if ((from + 1 until to).any { distance(this[it * 2], this[it * 2 + 1], from, to % n) > off }) {
        from = to - 1
        out.to(this[from * 2], this[from * 2 + 1])
    }
    return out.closed()
}

/**
 * The same outline [by] further in. What would fold over itself is dropped, which leaves two edges
 * meeting where they ought to. Parts too narrow to have an inside vanish.
 */
internal fun FloatArray.inset(by: Float): FloatArray {
    val edge = fine()
    val normal = edge.normals()
    val out = Trace()
    for (i in edge.indices step 2) {
        val x = edge[i] - normal[i] * by
        val y = edge[i + 1] - normal[i + 1] * by
        if (edge.distance(x, y) >= by * .985f && holds(x, y)) out.to(x, y)
    }
    return out.closed().thin()
}

private fun FloatArray.holds(x: Float, y: Float): Boolean {
    var inside = false
    for (a in indices step 2) {
        val b = (a + 2) % size
        if ((this[a + 1] <= y) != (this[b + 1] <= y) &&
            x < this[a] + (y - this[a + 1]) / (this[b + 1] - this[a + 1]) * (this[b] - this[a])) inside = !inside
    }
    return inside
}

/** What lies between two parallel diagonals, [from] and [to] measured along [dx], [dy]. */
internal fun FloatArray.band(from: Float, to: Float, dx: Float, dy: Float): FloatArray = beyond(from, dx, dy).beyond(-to, -dx, -dy)

private fun FloatArray.beyond(limit: Float, dx: Float, dy: Float): FloatArray {
    val n = size / 2
    val out = Trace()
    for (i in 0 until n) {
        val j = (i + 1) % n
        val a = this[i * 2] * dx + this[i * 2 + 1] * dy - limit
        val b = this[j * 2] * dx + this[j * 2 + 1] * dy - limit
        if (a >= 0) out.to(this[i * 2], this[i * 2 + 1])
        if (a >= 0 != b >= 0) {
            val t = a / (a - b)
            out.to(this[i * 2] + (this[j * 2] - this[i * 2]) * t, this[i * 2 + 1] + (this[j * 2 + 1] - this[i * 2 + 1]) * t)
        }
    }
    return out.closed()
}

/** Shapes made of narrow parts. Light and shade as broad as a whole gem takes would drown them. */
internal val GemShape.slender get() = when (this) {
    GemShape.BLOSSOM, GemShape.CLOVER, GemShape.CRESCENT, GemShape.CROWN, GemShape.PAW, GemShape.SHELL -> true
    else -> false
}

/** Shapes with nothing in the middle. A mark set there needs ground of its own. */
internal val GemShape.hollow get() = this == GemShape.CRESCENT || this == GemShape.PAW

/**
 * Twelve by twelve, drawn by hand. A dot is empty and any other mark is stone: `o` lies in a groove
 * and `*` catches the light.
 */
internal val GemShape.pixels: Array<String> get() = when (this) {
    GemShape.DIAMOND -> arrayOf(
        "............",
        "..########..",
        ".##########.",
        "############",
        "oooooooooooo",
        ".####oo####.",
        "..###oo###..",
        "...##oo##...",
        "....####....",
        ".....##.....",
        "............",
        "............")
    GemShape.HEX -> arrayOf(
        ".....##.....",
        "...######...",
        ".##########.",
        ".##########.",
        ".###oooo###.",
        ".###o##o###.",
        ".###o##o###.",
        ".###oooo###.",
        ".##########.",
        ".##########.",
        "...######...",
        ".....##.....")
    GemShape.TEARDROP -> arrayOf(
        ".....##.....",
        ".....##.....",
        "....####....",
        "....####....",
        "...######...",
        "..########..",
        ".##########.",
        ".##########.",
        ".##########.",
        ".##########.",
        "..########..",
        "....####....")
    GemShape.OCTAGON -> arrayOf(
        "...######...",
        "..########..",
        ".#oooooooo#.",
        "##o######o##",
        "##o######o##",
        "##o######o##",
        "##o######o##",
        "##o######o##",
        "##o######o##",
        ".#oooooooo#.",
        "..########..",
        "...######...")
    GemShape.PRISM_BAR -> arrayOf(
        ".....##.....",
        "....####....",
        "...######...",
        "...##oo##...",
        "...##oo##...",
        "...##oo##...",
        "...##oo##...",
        "...##oo##...",
        "...##oo##...",
        "...######...",
        "....####....",
        ".....##.....")
    GemShape.STAR -> arrayOf(
        ".....##.....",
        ".....##.....",
        "....####....",
        "############",
        "############",
        ".##########.",
        "..########..",
        "..########..",
        ".##########.",
        ".####..####.",
        ".##......##.",
        "............")
    GemShape.HEART -> arrayOf(
        "............",
        ".####..####.",
        "############",
        "############",
        "############",
        "############",
        ".##########.",
        "..########..",
        "...######...",
        "....####....",
        ".....##.....",
        "............")
    GemShape.BLOSSOM -> arrayOf(
        "....####....",
        "...######...",
        "...######...",
        ".##o####o##.",
        "####o##o####",
        "#####**#####",
        "####o**o####",
        "..oo#oo#oo..",
        ".####oo####.",
        ".####..####.",
        "..##....##..",
        "............")
    GemShape.CRESCENT -> arrayOf(
        "....####....",
        "..#####.....",
        ".#####......",
        ".####.......",
        "#####.......",
        "#####.......",
        "######.....#",
        "#######...##",
        "############",
        ".##########.",
        "..########..",
        "....####....")
    GemShape.CLOVER -> arrayOf(
        "..###..###..",
        "..###..###..",
        "#####..#####",
        "#####oo#####",
        "#####oo#####",
        "...oo##oo...",
        "#####oo#####",
        "#####oo#####",
        "#####.######",
        "..###.#.##..",
        "..###.##.#..",
        ".......##...")
    GemShape.CROWN -> arrayOf(
        ".....##.....",
        ".....##.....",
        "##...##...##",
        "##..####..##",
        "###.####.###",
        "############",
        "############",
        ".##########.",
        ".oooooooooo.",
        ".#**#**#**#.",
        ".##########.",
        "............")
    GemShape.PAW -> arrayOf(
        "...##..##...",
        "..###..###..",
        "..###..###..",
        "...##..##...",
        "##........##",
        "##..####..##",
        "##.######.##",
        "..########..",
        ".##########.",
        ".##########.",
        "..########..",
        "............")
    GemShape.SPARKLE -> arrayOf(
        ".....##.....",
        ".....##.....",
        "....####....",
        "....####....",
        "..########..",
        "############",
        "############",
        "..########..",
        "....####....",
        "....####....",
        ".....##.....",
        ".....##.....")
    GemShape.CUSHION -> arrayOf(
        "............",
        "###......###",
        "############",
        "############",
        ".##########.",
        ".####oo####.",
        ".####oo####.",
        ".##########.",
        "############",
        "############",
        "###......###",
        "............")
    GemShape.SHELL -> arrayOf(
        "....####....",
        "..##o##o##..",
        ".###o##o###.",
        ".#o#o##o#o#.",
        "##o#o##o#o##",
        "##o#o##o#o##",
        ".##oo##oo##.",
        "..##o##o##..",
        "...#o##o#...",
        "....#oo#....",
        "...######...",
        "...######...")
    GemShape.SHIELD -> arrayOf(
        "##..####..##",
        "############",
        "#####oo#####",
        "#####oo#####",
        "############",
        "oooooooooooo",
        ".####oo####.",
        ".####oo####.",
        "..###oo###..",
        "...######...",
        "....####....",
        ".....##.....")
}
