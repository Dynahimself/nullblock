package dev.dyna.nullblock.ui.crystal

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.data.CrystalFxDensity
import dev.dyna.nullblock.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Strokes and the one gradient of the light layer, sized once per layout and theme. */
@Immutable
class CrystalInk(palette: Palette, cell: Float) {
    val hair = Stroke(cell * .035f)
    val thin = Stroke(cell * .06f)
    val ring = Stroke(cell * .12f)
    val wide = Stroke(cell * .3f)
    /** A ring gets thinner as it spreads and stays bright. Fading a broad one only muddies the well. */
    private val waves = Array(10) { Stroke(cell * (.14f - .0125f * it)) }
    fun wave(t: Float, offset: Int = 0) = waves[(t * 10).toInt().plus(offset).coerceIn(0, 9)]
    /** Every hue of the theme around a hot centre. */
    val spectrum = Brush.radialGradient(listOf(palette.specular) + palette.crystals + palette.crystals.first().copy(alpha = 0f),
        center = Offset(cell * 4, cell * 4), radius = cell * 6.2f)
}

private fun unit(now: Float, start: Float, length: Float) = ((now - start) / length).coerceIn(0f, 1f)
private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
private fun smooth(t: Float) = t * t * (3 - 2 * t)

/** Accelerates like a dropped stone and settles with one small give at the end. */
private fun fall(t: Float): Float = if (t < .84f) (t / .84f).let { it * it } else 1 - .035f * sin((t - .84f) / .16f * PI.toFloat())

/** The gems of one frame. New ones enter from behind the top edge of the board. */
fun DrawScope.drawMotion(fx: CrystalFxController, now: Float, art: CrystalArt, ink: CrystalInk, g: CrystalGeometry) {
    withTransform({
        translate(g.boardLeft, g.boardTop)
        clipRect(0f, 0f, g.board, g.board)
    }) {
        val cell = g.cell
        if (fx.flashAt >= 0f && fx.density >= CrystalFxDensity.RICH) flash(fx, now, ink, g)
        if (fx.refusedFrom >= 0) return@withTransform refusal(fx, now, art, cell)
        for (i in 0..63) if (fx.goneHue[i] >= 0) departure(fx, now, art, i)
        for (i in 0..63) {
            val hue = fx.hue[i].toInt()
            if (hue < 0) continue
            val length = fx.moveMs[i]
            val t = if (length <= 0f) 1f else unit(now, fx.moveAt[i], length)
            val left = if (t >= 1f) 0f else 1 - if (fx.falling && fx.fromX[i] == 0f) fall(t) else smooth(t)
            val age = now - fx.forgedAt[i]
            if (age < 0f) {
                // Turned by a prism but not lit yet: still the plain stone it was.
                with(art) { drawGem((i % 8) * cell, (i / 8) * cell, hue) }
                continue
            }
            // A forged special strikes in oversized and settles. OFF skips the ceremony.
            val grown = if (fx.tier.wave == 0f || age >= CrystalFxController.FORGE_MS) 1f
                else 1f + .42f * (1 - age / CrystalFxController.FORGE_MS).let { it * it }
            with(art) {
                drawGem((i % 8 + fx.fromX[i] * left) * cell, (i / 8 + fx.fromY[i] * left) * cell, hue,
                    specials[fx.kind[i].toInt()], grown)
            }
        }
    }
}

private val specials = CrystalSpecial.entries.toTypedArray()

/** Stands until its moment, swells for a beat, then bursts. */
private fun DrawScope.departure(fx: CrystalFxController, now: Float, art: CrystalArt, i: Int) {
    val t = (now - fx.goneAt[i]) / fx.tier.pop
    if (t >= 1f) return
    val scale = if (t <= 0f) 1f else if (fx.tier.wave == 0f) 1 - .3f * t else if (t < .3f) 1 + .5f * t else 1.15f * (1 - (t - .3f) / .7f)
    val alpha = if (t <= 0f) 1f else min(1f, 1.7f * (1 - t))
    with(art) { drawGem(i % 8 * cell, i / 8 * cell, fx.goneHue[i].toInt(), specials[fx.goneKind[i].toInt()], scale, alpha) }
}

private fun DrawScope.refusal(fx: CrystalFxController, now: Float, art: CrystalArt, cell: Float) {
    val t = unit(now, 0f, CrystalFxController.REFUSE_MS)
    val lunge = .52f * (1 - t) * exp(-1.6f * t) * sin(2.5f * PI.toFloat() * t)
    val a = fx.refusedFrom
    val b = fx.refusedTo
    val dx = (b % 8 - a % 8) * lunge
    val dy = (b / 8 - a / 8) * lunge
    val p = art.palette
    for (i in 0..63) {
        val way = if (i == a) 1f else if (i == b) -1f else 0f
        if (way != 0f) drawRoundRect(p.danger, Offset(i % 8 * cell, i / 8 * cell), Size(cell, cell), CornerRadius(cell * .2f),
            alpha = .3f * (1 - t))
        with(art) {
            drawGem((i % 8 + dx * way) * cell, (i / 8 + dy * way) * cell, fx.hue[i].toInt(), specials[fx.kind[i].toInt()])
        }
    }
}

/** Everything that glows, in one frame. Reads preallocated arrays only: no objects are created here. */
fun DrawScope.drawLight(fx: CrystalFxController, now: Float, art: CrystalArt, ink: CrystalInk, g: CrystalGeometry) {
    if (fx.density == CrystalFxDensity.OFF) return
    val p = art.palette
    val cell = g.cell
    withTransform({
        translate(g.boardLeft, g.boardTop)
        clipRect(0f, 0f, g.board, g.board)
    }) {
        for (i in 0..63) if (fx.goneHue[i] >= 0) ripple(fx, now, p, ink, cell, i)
        val lights = fx.lights
        for (n in 0 until lights.count) {
            val age = now - lights.atMs[n]
            if (age < 0f || age >= lights.lifeMs[n]) continue
            val t = age / lights.lifeMs[n]
            val x = (lights.cell[n] % 8 + .5f) * cell
            val y = (lights.cell[n] / 8 + .5f) * cell
            val hue = lights.hue[n]
            when (lights.kind[n]) {
                LightPool.BEAM_H -> laser(true, x, y, age, t, 1f, hue, p, cell, g.board, fx.density)
                LightPool.BEAM_V -> laser(false, x, y, age, t, 1f, hue, p, cell, g.board, fx.density)
                LightPool.NOVA -> shockwave(x, y, t, 1.75f, p, ink, cell, fx.density)
                LightPool.ARCS -> arcs(lights.targets[n].toULong(), x, y, age, t, hue, p, ink, cell, fx.density)
                LightPool.FORGE -> forge(x, y, t, hue, p, ink, cell)
                LightPool.STRIKE -> strike(x, y, t, p, ink, cell)
                LightPool.CLEAVE -> {
                    laser(true, x, y, age, t, 1.55f, hue, p, cell, g.board, fx.density)
                    laser(false, x, y, age, t, 1.55f, hue, p, cell, g.board, fx.density)
                    star(x, y, t, p, cell)
                }
                LightPool.HYPER -> {
                    for (k in -1..1) {
                        val wide = if (k == 0) 1.6f else 1.1f
                        if (y + k * cell in 0f..g.board) laser(true, x, y + k * cell, age, t, wide, hue, p, cell, g.board, fx.density)
                        if (x + k * cell in 0f..g.board) laser(false, x + k * cell, y, age, t, wide, hue, p, cell, g.board, fx.density)
                    }
                    shockwave(x, y, t, 2f, p, ink, cell, fx.density)
                }
                LightPool.SUPERNOVA -> {
                    shockwave(x, y, t, 3.1f, p, ink, cell, fx.density)
                    star(x, y, t, p, cell * 1.5f)
                }
                LightPool.ANNIHILATE -> annihilation(x, y, t, p, ink, cell)
            }
        }
        splinters(fx.shards, now, art, cell)
    }
}

/** A quiet ring where a gem was. The higher tiers add the hot instant of the break. */
private fun DrawScope.ripple(fx: CrystalFxController, now: Float, p: Palette, ink: CrystalInk, cell: Float, i: Int) {
    val t = (now - fx.goneAt[i]) / 250f
    if (t <= 0f || t >= 1f) return
    val center = Offset((i % 8 + .5f) * cell, (i / 8 + .5f) * cell)
    val hue = fx.goneHue[i].toInt()
    if (fx.density == CrystalFxDensity.SUBTLE) {
        drawCircle(p.crystalGlows[hue], cell * (.26f + .26f * easeOut(t)), center, .55f * (1 - t), ink.hair)
        return
    }
    if (t < .4f) drawCircle(p.core(p.crystalFacets[hue]), cell * .4f * (1 - t / .4f), center, .8f)
    drawCircle(p.crystalGlows[hue], cell * (.24f + .4f * easeOut(t)), center, .8f * (1 - t), ink.thin)
}

/** A front that leaves the stone both ways at once, a hot core in a coloured sheath. */
private fun DrawScope.laser(across: Boolean, x: Float, y: Float, age: Float, t: Float, girth: Float, hue: Int, p: Palette,
    cell: Float, board: Float, density: CrystalFxDensity) {
    val subtle = density == CrystalFxDensity.SUBTLE
    val origin = if (across) x else y
    val middle = if (across) y else x
    val reach = cell * (.5f + age / 13f)
    val from = max(0f, origin - reach)
    val to = min(board, origin + reach)
    val fade = 1 - unit(t, if (subtle) .3f else .42f, if (subtle) .4f else .58f)
    if (fade <= 0f) return
    val body = girth * (.3f + .7f * fade)
    val first = if (density == CrystalFxDensity.HYPER) 0 else if (subtle) 2 else 1
    for (layer in first..3) {
        val width = cell * body * when (layer) {
            0 -> 1.15f
            1 -> .74f
            2 -> if (subtle) .2f else .36f
            else -> if (subtle) .07f else .13f
        }
        val tint = when (layer) {
            0 -> p.crystals[hue]
            1 -> p.prism
            2 -> p.crystalGlows[hue]
            else -> p.specular
        }
        bar(across, from, to, middle, width, tint, fade * when (layer) {
            0 -> .2f
            1 -> .3f
            2 -> .8f
            else -> 1f
        })
    }
    if (subtle) return
    if (from > 0f) glint(across, from, middle, girth, fade, hue, p, cell)
    if (to < board) glint(across, to, middle, girth, fade, hue, p, cell)
    if (density != CrystalFxDensity.HYPER) return
    // Two thin rails split off and spread, which gives the beam an edge to read against bright gems.
    val spread = cell * (.2f + .34f * easeOut(t)) * girth
    bar(across, from, to, middle - spread, cell * .045f, p.crystalGlows[hue], .9f * fade)
    bar(across, from, to, middle + spread, cell * .045f, p.crystalGlows[hue], .9f * fade)
}

/** The leading edge of a beam: a hot point with a short flare across it. */
private fun DrawScope.glint(across: Boolean, along: Float, middle: Float, girth: Float, fade: Float, hue: Int, p: Palette, cell: Float) {
    val at = if (across) Offset(along, middle) else Offset(middle, along)
    val reach = cell * .52f * girth
    val dx = if (across) 0f else reach
    val dy = if (across) reach else 0f
    drawCircle(p.crystalGlows[hue], cell * .26f * girth, at, .45f * fade)
    drawLine(p.core(p.crystals[hue]), Offset(at.x - dx, at.y - dy), Offset(at.x + dx, at.y + dy), cell * .05f, StrokeCap.Round, alpha = fade)
    drawCircle(p.specular, cell * .12f * girth, at, fade)
}

private fun DrawScope.bar(across: Boolean, from: Float, to: Float, middle: Float, width: Float, tint: Color, alpha: Float) =
    drawRoundRect(tint, if (across) Offset(from, middle - width / 2) else Offset(middle - width / 2, from),
        if (across) Size(to - from, width) else Size(width, to - from), CornerRadius(width / 2), alpha = alpha.coerceIn(0f, 1f))

private fun DrawScope.shockwave(x: Float, y: Float, t: Float, radius: Float, p: Palette, ink: CrystalInk, cell: Float,
    density: CrystalFxDensity) {
    val center = Offset(x, y)
    val reach = easeOut(t)
    val fade = 1 - t
    if (density == CrystalFxDensity.SUBTLE) {
        drawCircle(p.nova, cell * (.3f + (radius - .2f) * reach), center, .7f * fade, ink.thin)
        return
    }
    // Heat stays at the heart. A filled disc would only dull the gems it passes over.
    val heat = 1 - unit(t, 0f, .38f)
    if (heat > 0f) {
        drawCircle(p.ember, cell * radius * (.3f + .2f * heat), center, .4f * heat)
        drawCircle(p.nova, cell * radius * (.12f + .2f * heat), center, .8f * heat)
        drawCircle(p.specular, cell * radius * .18f * heat, center)
    }
    val bright = min(1f, 2.6f * fade)
    drawCircle(p.nova, cell * (.2f + radius * reach), center, bright, ink.wave(t))
    drawCircle(p.core(p.ember), cell * (.15f + radius * .84f * reach), center, .8f * bright * fade, ink.wave(t, 5))
    if (density != CrystalFxDensity.HYPER) return
    // The second ring chases the first out.
    val chase = unit(t, .16f, .84f)
    drawCircle(p.ember, cell * (.1f + radius * 1.12f * easeOut(chase)), center, min(1f, 2.6f * (1 - chase)), ink.wave(chase, 3))
    // Sixteen sparks fly off the front and die before it does.
    val spark = unit(t, 0f, .5f)
    if (spark >= 1f) return
    val outer = cell * radius * (.5f + .8f * reach)
    for (i in 0 until 16) {
        val a = i * PI.toFloat() / 8 + .2f
        val far = outer * if (i % 2 == 0) 1f else .82f
        val near = far - cell * radius * .3f * (1 - spark)
        drawLine(if (i % 2 == 0) p.core(p.ember) else p.nova, Offset(x + cos(a) * near, y + sin(a) * near),
            Offset(x + cos(a) * far, y + sin(a) * far), cell * .05f, StrokeCap.Round, alpha = 1 - spark * spark)
    }
}

/** A repeatable number in -0.5..0.5, so a bolt needs no state and no allocation to flicker. */
private fun jitter(a: Int, b: Int): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xffff) / 65535f - .5f
}

/** One bolt to every target. They leap out, crackle in place, and let go. */
private fun DrawScope.arcs(targets: ULong, x: Float, y: Float, age: Float, t: Float, hue: Int, p: Palette, ink: CrystalInk,
    cell: Float, density: CrystalFxDensity) {
    val leap = unit(age, 0f, 85f)
    val fade = 1 - unit(t, .55f, .45f)
    val subtle = density == CrystalFxDensity.SUBTLE
    val beat = (age / 42f).toInt()
    var rest = targets
    while (rest != 0uL) {
        val i = rest.countTrailingZeroBits()
        rest = rest and (rest - 1uL)
        val tx = x + ((i % 8 + .5f) * cell - x) * leap
        val ty = y + ((i / 8 + .5f) * cell - y) * leap
        if (subtle) {
            drawLine(p.crystalGlows[hue], Offset(x, y), Offset(tx, ty), cell * .04f, StrokeCap.Round, alpha = .6f * fade)
            continue
        }
        // Neighbouring bolts take neighbouring hues, so a storm reads as split light.
        bolt(x, y, tx, ty, i, beat, p.crystals[(hue + i) % p.crystals.size], p, cell, fade, density)
        if (leap >= 1f) {
            drawCircle(p.crystalGlows[hue], cell * (.36f + .1f * jitter(i, beat)), Offset(tx, ty), .9f * fade, ink.thin)
        }
    }
    drawCircle(p.crystalGlows[hue], cell * (.3f + .34f * easeOut(t)), Offset(x, y), fade, ink.thin)
    drawCircle(p.specular, cell * .24f * fade, Offset(x, y), fade)
}

private fun DrawScope.bolt(x0: Float, y0: Float, x1: Float, y1: Float, id: Int, beat: Int, tint: Color, p: Palette, cell: Float,
    fade: Float, density: CrystalFxDensity) {
    val dx = x1 - x0
    val dy = y1 - y0
    val length = max(1f, kotlin.math.hypot(dx, dy))
    val bend = min(cell * .85f, length * .3f)
    var px = x0
    var py = y0
    for (k in 1..BOLT) {
        val along = k / BOLT.toFloat()
        val off = if (k == BOLT) 0f else jitter(id * 31 + k, beat) * bend
        val nx = x0 + dx * along - dy / length * off
        val ny = y0 + dy * along + dx / length * off
        val a = Offset(px, py)
        val b = Offset(nx, ny)
        if (density == CrystalFxDensity.HYPER) {
            drawLine(tint, a, b, cell * .3f, StrokeCap.Round, alpha = .28f * fade)
            if (k in 2 until BOLT && (k + id) % 2 == 0) {
                // A branch that dies in the air.
                val turn = jitter(id + k, beat + 7) * 2.6f
                val fork = cell * .8f
                val fx = nx + (dx * cos(turn) - dy * sin(turn)) / length * fork
                val fy = ny + (dx * sin(turn) + dy * cos(turn)) / length * fork
                drawLine(tint, b, Offset(fx, fy), cell * .08f, StrokeCap.Round, alpha = .8f * fade)
                drawLine(p.specular, b, Offset(fx, fy), cell * .03f, StrokeCap.Round, alpha = .9f * fade)
            }
        }
        drawLine(tint, a, b, cell * .13f, StrokeCap.Round, alpha = .9f * fade)
        drawLine(p.specular, a, b, cell * .05f, StrokeCap.Round, alpha = fade)
        px = nx
        py = ny
    }
}

private const val BOLT = 5

/** Light closes in on the new special, then flashes off it. */
private fun DrawScope.forge(x: Float, y: Float, t: Float, hue: Int, p: Palette, ink: CrystalInk, cell: Float) {
    val center = Offset(x, y)
    if (t < .4f) drawCircle(p.crystalGlows[hue], cell * (1.05f - 1.5f * t), center, t / .4f, ink.thin)
    val burst = unit(t, .3f, .7f)
    if (burst > 0f) {
        drawCircle(p.core(p.crystals[hue]), cell * (.35f + .4f * easeOut(burst)), center, .8f * (1 - burst), ink.thin)
        drawCircle(p.specular, cell * .5f, center, .45f * (1 - burst) * (1 - burst))
    }
}

/** The hammer blow of Shatter. */
private fun DrawScope.strike(x: Float, y: Float, t: Float, p: Palette, ink: CrystalInk, cell: Float) {
    val fade = 1 - t
    drawCircle(p.steel, cell * (.95f - .5f * min(1f, t * 4)), Offset(x, y), fade, ink.thin)
    for (i in 0 until 6) {
        val a = i * PI.toFloat() / 3 + .4f
        val from = cell * (.15f + .35f * easeOut(t))
        val to = cell * (.3f + .75f * easeOut(t))
        drawLine(p.core(p.steel), Offset(x + cos(a) * from, y + sin(a) * from), Offset(x + cos(a) * to, y + sin(a) * to), cell * .06f,
            StrokeCap.Round, alpha = fade)
    }
}

/** A lens star at the heart of a combo. */
private fun DrawScope.star(x: Float, y: Float, t: Float, p: Palette, cell: Float) {
    val fade = 1 - t
    val long = cell * 1.5f * (1 - .5f * t)
    drawCircle(p.core(p.nova), cell * .55f * fade, Offset(x, y), .95f * fade)
    for (i in 0..1) {
        val a = PI.toFloat() / 4 + i * PI.toFloat() / 2
        drawLine(p.core(p.nova), Offset(x - cos(a) * long, y - sin(a) * long), Offset(x + cos(a) * long, y + sin(a) * long), cell * .07f,
            StrokeCap.Round, alpha = .9f * fade)
    }
}

/** Six rings, one per hue, chase each other off the board. */
private fun DrawScope.annihilation(x: Float, y: Float, t: Float, p: Palette, ink: CrystalInk, cell: Float) {
    for (i in p.crystals.indices) {
        val local = unit(t, i * .07f, .65f)
        if (local <= 0f || local >= 1f) continue
        val radius = cell * (.3f + 9.5f * easeOut(local))
        drawCircle(p.crystals[i], radius, Offset(x, y), .5f * (1 - local), ink.wide)
        drawCircle(p.crystalGlows[i], radius, Offset(x, y), .95f * (1 - local), ink.thin)
    }
    star(x, y, t, p, cell * 1.8f)
}

/** Split light in the well behind the gems, for the moment a prism lets go. Their colours stay clean in front of it. */
private fun DrawScope.flash(fx: CrystalFxController, now: Float, ink: CrystalInk, g: CrystalGeometry) {
    val hyper = fx.density == CrystalFxDensity.HYPER
    val t = unit(now, fx.flashAt, if (hyper) 340f else 240f)
    if (t <= 0f || t >= 1f) return
    val glow = if (t < .18f) t / .18f else 1 - (t - .18f) / .82f
    drawRoundRect(ink.spectrum, size = Size(g.board, g.board), cornerRadius = CornerRadius(g.cell * .2f), alpha = glow * if (hyper) .5f else .3f)
}

private fun DrawScope.splinters(pool: ShardPool, now: Float, art: CrystalArt, cell: Float) {
    val p = art.palette
    for (i in 0 until pool.count) {
        val t = (now - pool.bornMs[i]) / pool.lifeMs[i]
        if (t < 0f || t >= 1f) continue
        val hue = pool.color[i]
        if (pool.twinkle[i]) {
            val size = pool.size[i] * sin(t * PI.toFloat())
            withTransform({
                translate(pool.x[i] * cell, pool.y[i] * cell)
                rotate(pool.spin[i] * 60f, Offset.Zero)
                scale(size, size, Offset.Zero)
            }) {
                drawPath(art.sparkle, p.crystalGlows[hue], .9f)
                drawCircle(p.specular, cell * .13f, Offset.Zero)
            }
        } else {
            val size = pool.size[i] * (1 - .5f * t)
            withTransform({
                translate(pool.x[i] * cell, pool.y[i] * cell)
                rotate(pool.spin[i] * (120f + 330f * t), Offset.Zero)
                scale(size * 1.5f, size * 1.5f, Offset.Zero)
            }) {
                val alpha = 1 - t * t
                drawPath(art.shard, p.crystals[hue], alpha)
                drawPath(art.shardLight, p.crystalHighlights[hue], alpha)
            }
        }
    }
}
