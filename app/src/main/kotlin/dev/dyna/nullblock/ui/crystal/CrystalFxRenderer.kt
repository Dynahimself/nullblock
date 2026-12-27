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
    val edge = Stroke(cell * .08f)
    val ring = Stroke(cell * .12f)
    val wide = Stroke(cell * .3f)
    /** A ring gets thinner as it spreads and stays bright. Fading a broad one only muddies the well. */
    private val waves = Array(10) { Stroke(cell * (.14f - .0125f * it)) }
    fun wave(t: Float, offset: Int = 0) = waves[(t * 10).toInt().plus(offset).coerceIn(0, 9)]
    /** Every hue of the theme around a hot centre. */
    val spectrum = Brush.radialGradient(listOf(palette.specular) + palette.crystals + palette.crystals.first().copy(alpha = 0f),
        center = Offset(cell * 4, cell * 4), radius = cell * 6.2f)
    /** What a hint is drawn with. It has to be seen on the bare floor of every theme, pale ones included. */
    val pointer = palette.legible(palette.accent, palette.cell)
}

private fun unit(now: Float, start: Float, length: Float) = ((now - start) / length).coerceIn(0f, 1f)
private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
private fun smooth(t: Float) = t * t * (3 - 2 * t)

/** Accelerates like a dropped stone and settles with one small give at the end. */
private fun fall(t: Float): Float = if (t < .84f) (t / .84f).let { it * it } else 1 - .035f * sin((t - .84f) / .16f * PI.toFloat())

/** Overshoots by about a tenth for a [give] of 1.7, and comes to rest exactly on the mark. */
private fun spring(t: Float, give: Float): Float = (t - 1).let { 1 + it * it * ((give + 1) * it + give) }

/** How much of a swap is done. A tapped pair first draws back, as an arm does before it throws. */
internal fun swapped(t: Float, give: Float, windUp: Boolean): Float = when {
    give == 0f -> smooth(t)
    !windUp -> spring(t, give)
    t < WIND_UP -> -.045f * give * sin(t / WIND_UP * PI.toFloat())
    else -> spring((t - WIND_UP) / (1 - WIND_UP), give)
}

private const val WIND_UP = .24f

/**
 * The gems of one frame. New ones enter from behind the top edge of the board. A gem that is [held]
 * belongs to the finger as soon as the board has landed, even if it still wobbles.
 */
fun DrawScope.drawMotion(fx: CrystalFxController, now: Float, art: CrystalArt, ink: CrystalInk, g: CrystalGeometry, held: Int = -1) {
    // A springy swap at the rim may lean over the frame, and a hint's ring may leave it. Falling gems must stay behind it.
    val rim = if (fx.hintFrom >= 0) g.cell else g.boardLeft - g.wellLeft
    withTransform({
        translate(g.boardLeft, g.boardTop)
        clipRect(-rim, if (fx.falling) 0f else -rim, g.board + rim, g.board + rim)
    }) {
        val cell = g.cell
        if (fx.flashAt >= 0f && fx.density >= CrystalFxDensity.RICH) flash(fx, now, ink, g)
        if (fx.refusedFrom >= 0) return@withTransform refusal(fx, now, art, cell)
        if (fx.hintFrom >= 0) return@withTransform pointer(fx, now, art, ink, cell)
        // What is thrown clear of the board passes over the gems that stay. Everything else goes from under them.
        val acted = fx.juice.gather > 0f && fx.density != CrystalFxDensity.OFF
        for (i in 0..63) if (fx.goneHue[i] >= 0) if (!acted) departure(fx, now, art, i) else if (!thrown(fx, i)) exit(fx, now, art, i)
        val front = fx.swapTo
        val taken = if (now >= fx.settleMs) held else -1
        for (i in 0..63) if (i != front && i != taken) standing(fx, now, art, i)
        if (front >= 0 && front != taken) standing(fx, now, art, front)
        if (acted) for (i in 0..63) if (fx.goneHue[i] >= 0 && thrown(fx, i)) exit(fx, now, art, i)
    }
}

private fun thrown(fx: CrystalFxController, i: Int) = (fx.goneHome shr i) and 1uL != 0uL || fx.goneX[i] != 0f || fx.goneY[i] != 0f

/**
 * The ARCADE way out. A gem shrinks back as its moment comes. Then it streams into the special it forges, or
 * is thrown clear of a blast, or swells, tips and pops where it stood.
 */
private fun DrawScope.exit(fx: CrystalFxController, now: Float, art: CrystalArt, i: Int) {
    val age = now - fx.goneAt[i]
    val t = age / fx.goneMs[i]
    if (t >= 1f) return
    var x = i % 8 + .5f
    var y = i / 8 + .5f
    var turn = 0f
    val scale: Float
    var alpha = 1f
    if (t <= 0f) scale = 1 - .14f * unit(now, fx.goneAt[i] - 60f, 60f)
    else if ((fx.goneHome shr i) and 1uL != 0uL) {
        // Back a little, and then in, each on a small curve of its own.
        val go = t * t * (2.2f * t - 1.2f)
        val bow = .16f * sin(t * PI.toFloat())
        x += fx.goneX[i] * go - fx.goneY[i] * bow
        y += fx.goneY[i] * go + fx.goneX[i] * bow
        scale = if (t < .3f) .86f + .6f * t else 1.04f - .5f * (t - .3f) / .7f
        alpha = min(1f, 5 * (1 - t))
    } else if (fx.goneX[i] != 0f || fx.goneY[i] != 0f) {
        val go = easeOut(t)
        x += fx.goneX[i] * go
        y += fx.goneY[i] * go + .7f * t * t
        turn = fx.goneTurn[i] * go
        scale = 1.16f - .7f * t
        alpha = min(1f, 2.2f * (1 - t))
    } else {
        turn = fx.goneTurn[i] * t
        y -= .16f * sin(t * PI.toFloat())
        scale = if (t < .45f) .86f + .46f * smooth(t / .45f) else 1.32f * (1 - smooth((t - .45f) / .55f))
        alpha = min(1f, 3f * (1 - t))
    }
    if (scale <= .02f) return
    val half = art.cell / 2
    withTransform({
        translate(x * art.cell, y * art.cell)
        if (turn != 0f) rotate(turn, Offset.Zero)
    }) { with(art) { drawGem(-half, -half, fx.goneHue[i].toInt(), specials[fx.goneKind[i].toInt()], scale, alpha) } }
}

private fun DrawScope.standing(fx: CrystalFxController, now: Float, art: CrystalArt, i: Int) {
    val hue = fx.hue[i].toInt()
    if (hue < 0) return
    val cell = art.cell
    val age = now - fx.forgedAt[i]
    if (age < 0f) {
        // Turned by a prism but not lit yet: still the plain stone it was.
        with(art) { drawGem((i % 8) * cell, (i / 8) * cell, hue) }
        return
    }
    val juice = fx.juice
    val length = fx.moveMs[i]
    val t = if (length <= 0f) 1f else unit(now, fx.moveAt[i], length)
    val dx = fx.fromX[i]
    val dy = fx.fromY[i]
    var x = 0f
    var y = 0f
    // A forged special strikes in oversized and settles. OFF skips the ceremony.
    var scale = if (fx.tier.wave == 0f || age >= CrystalFxController.FORGE_MS) 1f
        else 1f + juice.forge * (1 - age / CrystalFxController.FORGE_MS).let { it * it }
    var gleam = -1f
    if (t < 1f) {
        val way = if (i == fx.swapTo) 1f else if (i == fx.swapFrom) -1f else 0f
        if (way != 0f) {
            val left = 1 - swapped(t, juice.spring, fx.windUp)
            // The pair bows out around each other, and the one the finger sent passes closer to the eye.
            val bow = juice.arc * way * sin(t * PI.toFloat())
            x = dx * left + (if (dy != 0f) bow else 0f)
            y = dy * left - (if (dx != 0f) bow else 0f)
            scale += .8f * bow
            if (juice.arc >= .1f && fx.density != CrystalFxDensity.OFF) gleam = t
        } else {
            val done = if (!fx.falling || dx != 0f) smooth(t) else if (juice.squash == 0f) fall(t) else t * t
            x = dx * (1 - done)
            y = dy * (1 - done)
            if (juice.swirl > 0f && !fx.falling) {
                // A shuffle stirs the board. Nobody goes straight, and everybody shrinks a little to get past the others.
                val out = sin(t * PI.toFloat())
                x -= dy * juice.swirl * out
                y += dx * juice.swirl * out
                scale -= .24f * out
            }
        }
    }
    with(art) {
        drawGem((i % 8 + x) * cell, (i / 8 + y) * cell, hue, specials[fx.kind[i].toInt()], scale, 1f, fx.squash(i, now),
            fx.joltAcross[i], gleam)
    }
}

/**
 * The idle hint: a pool of light under two gems that may trade places. They lean towards each other
 * twice while a glint crosses both, and then the board is as still as before.
 */
private fun DrawScope.pointer(fx: CrystalFxController, now: Float, art: CrystalArt, ink: CrystalInk, cell: Float) {
    val a = min(fx.hintFrom, fx.hintTo)
    val b = max(fx.hintFrom, fx.hintTo)
    val t = unit(now, 0f, HINT_MS)
    val glow = hintGlow(t)
    val across = b - a == 1
    val at = Offset(a % 8 * cell, a / 8 * cell)
    val size = Size(if (across) cell * 2 else cell, if (across) cell else cell * 2)
    val beat = (t * 2) % 1f
    if (glow > 0f) {
        drawRoundRect(ink.pointer, at, size, CornerRadius(cell * .3f), alpha = .34f * glow)
        drawRoundRect(ink.pointer, at, size, CornerRadius(cell * .3f), ink.edge, alpha = glow)
    }
    val lean = fx.juice.lean * (.5f - .5f * cos(4 * PI.toFloat() * t)) * min(1f, glow * 1.4f)
    for (i in 0..63) if (i != a && i != b) with(art) { drawGem(i % 8 * cell, i / 8 * cell, fx.hue[i].toInt(), specials[fx.kind[i].toInt()]) }
    // The ring that leaves the pair crosses the gems around it, or they would hide it.
    val out = cell * .34f * easeOut(beat)
    if (glow > 0f) drawRoundRect(ink.pointer, Offset(at.x - out, at.y - out), Size(size.width + 2 * out, size.height + 2 * out),
        CornerRadius(cell * .3f + out), ink.thin, alpha = .8f * glow * (1 - beat))
    with(art) {
        drawGem((a % 8 + if (across) lean else 0f) * cell, (a / 8 + if (across) 0f else lean) * cell, fx.hue[a].toInt(),
            specials[fx.kind[a].toInt()], 1 + .08f * glow, gleam = beat)
        drawGem((b % 8 - if (across) lean else 0f) * cell, (b / 8 - if (across) 0f else lean) * cell, fx.hue[b].toInt(),
            specials[fx.kind[b].toInt()], 1 + .08f * glow, gleam = beat)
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
    fx.cheer?.let { gild(now - it.atMs, it.lifeMs, p, ink, g) }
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
                LightPool.FORGE -> forge(x, y, t, hue, fx.juice.flare, p, ink, cell)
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

/** The frame around the gems turns to gold for as long as a new best is cheered. It covers none of them. */
private fun DrawScope.gild(age: Float, life: Float, p: Palette, ink: CrystalInk, g: CrystalGeometry) {
    if (age <= 0f || age >= life) return
    val alpha = min(1f, age / 90f) * (1 - unit(age, life * .55f, life * .45f))
    val frame = (g.boardLeft - g.wellLeft) / 2
    val at = Offset(g.wellLeft + frame, g.wellTop + frame)
    val size = Size(g.board + 2 * frame, g.board + 2 * frame)
    drawRoundRect(p.ember, at, size, CornerRadius(g.cell * .24f), ink.ring, .45f * alpha)
    drawRoundRect(p.nova, at, size, CornerRadius(g.cell * .24f), ink.thin, alpha)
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

/** Light closes in on the new special, then flashes off it. The prouder the [flare], the longer its rays. */
private fun DrawScope.forge(x: Float, y: Float, t: Float, hue: Int, flare: Float, p: Palette, ink: CrystalInk, cell: Float) {
    val center = Offset(x, y)
    if (t < .4f) drawCircle(p.crystalGlows[hue], cell * (1.05f - 1.5f * t), center, t / .4f, ink.thin)
    val burst = unit(t, .3f, .7f)
    if (burst > 0f) {
        drawCircle(p.core(p.crystals[hue]), cell * (.35f + .4f * easeOut(burst)), center, .8f * (1 - burst), ink.thin)
        drawCircle(p.specular, cell * .5f, center, .45f * (1 - burst) * (1 - burst))
        // Rays alone. The hot heart of a combo's star is a dark disc on a light theme, and would sit on the very gem it is for.
        if (flare > 0f) star(x, y, burst, p, cell * (.45f + .4f * flare), hot = false)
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
private fun DrawScope.star(x: Float, y: Float, t: Float, p: Palette, cell: Float, hot: Boolean = true) {
    val fade = 1 - t
    val long = cell * 1.5f * (1 - .5f * t)
    if (hot) drawCircle(p.core(p.nova), cell * .55f * fade, Offset(x, y), .95f * fade)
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
        val glow = if (hue >= 0) p.crystalGlows[hue] else if (hue == ShardPool.GOLD) p.nova else p.ember
        if (pool.twinkle[i]) {
            val size = pool.size[i] * sin(t * PI.toFloat())
            withTransform({
                translate(pool.x[i] * cell, pool.y[i] * cell)
                rotate(pool.spin[i] * 60f, Offset.Zero)
                scale(size, size, Offset.Zero)
            }) {
                drawPath(art.sparkle, glow, .9f)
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
