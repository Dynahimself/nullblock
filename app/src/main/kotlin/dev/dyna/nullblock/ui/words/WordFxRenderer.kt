package dev.dyna.nullblock.ui.words

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.dyna.nullblock.data.WordFxDensity
import dev.dyna.nullblock.ui.crystal.HINT_MS
import dev.dyna.nullblock.ui.crystal.ShardPool
import dev.dyna.nullblock.ui.crystal.hintGlow
import dev.dyna.nullblock.ui.game.scatter
import dev.dyna.nullblock.words.WordAbility
import dev.dyna.nullblock.words.WordGrid
import dev.dyna.nullblock.words.WordPath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal fun unit(now: Float, start: Float, length: Float) = if (length <= 0f) 1f else ((now - start) / length).coerceIn(0f, 1f)
private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
private fun smooth(t: Float) = t * t * (3 - 2 * t)
private val worth = charArrayOf('+', '2', '×')

/**
 * How far a cell of the solved wave has gone, 0 to 1. It leaves in a ripple from the last letter
 * that was found.
 */
internal fun leaving(fx: WordFxController, now: Float, cell: Int, size: Int): Float {
    val from = fx.found.end
    val dr = cell / size - from / size
    val dc = cell % size - from % size
    val away = sqrt((dr * dr + dc * dc).toFloat()) / (size * 1.42f)
    return unit(now, fx.clearedAt + fx.fadeMs * .5f * away, fx.fadeMs * .5f)
}

/** The next wave comes down row by row, the top one first. */
internal fun arriving(fx: WordFxController, now: Float, cell: Int, size: Int): Float = easeOut(descent(fx, now, cell, size))

private fun descent(fx: WordFxController, now: Float, cell: Int, size: Int): Float {
    val turn = (cell / size + cell % size * .3f) / (size * 1.3f)
    return unit(now, fx.dealtAt + fx.enterMs * .5f * turn, fx.enterMs * .5f)
}

/** Falls to the page, bounces off it once, and lies still. 1 is on the page. */
private fun bounce(t: Float): Float = if (t < .62f) (t / .62f).let { it * it } else 1 - .13f * sin((t - .62f) / .38f * PI.toFloat())

/** A letter off its seat by [dx], [dy] cells and out of true by [turn] degrees. */
private fun DrawScope.loose(letter: Char, cell: Int, dx: Float, dy: Float, turn: Float, scale: Float, alpha: Float, art: WordArt, g: WordGeometry) {
    val x = g.centerX(cell) + dx * g.cell
    val y = g.centerY(cell) + dy * g.cell
    withTransform({ if (turn != 0f) rotate(turn, Offset(x, y)) }) {
        with(art.letters) { letter(letter, x, y, art.tiles.ink, alpha, scale) }
    }
}

/** How high letter [i] of the page is on its bow, from 0 to 1: one hop each, corner to corner. */
private fun bowing(fx: WordFxController, now: Float, i: Int, size: Int): Float {
    if (fx.bowAt < 0f) return 0f
    val turn = (i / size + i % size) / (2f * size - 2)
    return sin(unit(now, fx.bowAt + fx.bowMs * .55f * turn, fx.bowMs * .45f) * PI.toFloat())
}

/**
 * The ARCADE page while a word closes. Its letters leap off it one after another and tip as they go. When the pill snaps
 * shut the jolt runs out through the letters around it. A solved or finished page takes its bow in the same way.
 */
private fun DrawScope.leapingLetters(fx: WordFxController, now: Float, grid: WordGrid, art: WordArt, g: WordGeometry) {
    val juice = fx.juice
    val path = fx.found
    val n = if (path.exists) path.length else 0
    val since = now - fx.tier.lock
    for (i in 0 until g.size * g.size) {
        if (n > 0 && i in path) continue
        val up = bowing(fx, now, i, g.size)
        var dx = 0f
        var dy = -.42f * up
        var scale = 1 + .22f * up
        if (n > 0 && since > 0f) {
            // From the nearest point of the word, straight out.
            val ray = path.direction
            val px = (i % g.size - path.start % g.size).toFloat()
            val py = (i / g.size - path.start / g.size).toFloat()
            val along = ((px * ray.dc + py * ray.dr) / if (ray.isDiagonal) 2f else 1f).coerceIn(0f, n - 1f)
            val ox = px - ray.dc * along
            val oy = py - ray.dr * along
            val far = sqrt(ox * ox + oy * oy)
            val age = since - 30f * (far - 1)
            if (age > 0f && far < 4.5f) {
                val swing = 1.5f * exp(-age / 75f) * sin(age * PI.toFloat() / 125f) / far
                dx += ox / far * juice.ripple * swing
                dy += oy / far * juice.ripple * swing
                scale += .1f * swing
            }
        }
        loose(grid.letter(i), i, dx, dy, juice.tumble * .6f * up * if ((i + i / g.size) % 2 == 0) 1f else -1f, scale, 1f, art, g)
    }
    // Drawn last, so that a letter in the air is over its neighbours.
    for (k in 0 until n) {
        val swing = juice.swing((now - fx.tier.lock * k / max(1, n - 1)) / juice.hopMs)
        val up = bowing(fx, now, path[k], g.size)
        val side = if (k % 2 == 0) 1f else -1f
        loose(grid.letter(path[k]), path[k], 0f, -juice.leap * max(0f, swing) - .42f * up, juice.tumble * (swing + .6f * up) * side,
            1 + juice.hop * swing + .22f * up, 1f, art, g)
    }
}

/**
 * How much larger letter [i] of the word just found is drawn. It hops as the closing pill passes under it,
 * and the last one leaves the page on the very beat on which the pill snaps shut.
 */
private fun hop(fx: WordFxController, now: Float, i: Int): Float =
    if (fx.juice.hop == 0f) 1f else 1 + fx.juice.hop * fx.juice.swing((now - fx.tier.lock * i / max(1, fx.found.length - 1)) / fx.juice.hopMs)

/** The letters of a board on which [fx] has a word closing at [now]. */
internal fun DrawScope.hoppingLetters(fx: WordFxController, now: Float, grid: WordGrid, art: WordArt, g: WordGeometry) {
    if (fx.juice.leap > 0f) return leapingLetters(fx, now, grid, art, g)
    val ink = art.tiles.ink
    val path = fx.found
    with(art.letters) {
        for (i in 0 until g.size * g.size) if (i !in path) letter(grid.letter(i), g.centerX(i), g.centerY(i), ink)
        // Drawn last, so that a letter in the air is over its neighbours.
        for (i in 0 until path.length) {
            val cell = path[i]
            val scale = hop(fx, now, i)
            letter(grid.letter(cell), g.centerX(cell), g.centerY(cell) - g.cell * .7f * (scale - 1), ink, scale = scale)
        }
    }
}

/** The letters while one wave replaces another. */
internal fun DrawScope.dealLetters(fx: WordFxController, now: Float, next: WordGrid, art: WordArt, g: WordGeometry) {
    val tumble = fx.juice.tumble
    if (fx.opening) return droppingLetters(fx, now, next, tumble, art, g)
    val old = fx.solved?.grid ?: return
    val ink = art.tiles.ink
    // Nothing leaves before the last word has had its moment.
    if (now < fx.clearedAt) return hoppingLetters(fx, now, old, art, g)
    if (tumble > 0f) {
        if (now >= fx.dealtAt) return droppingLetters(fx, now, next, tumble, art, g)
        // Each letter hops off its seat, turns over and falls out of the page.
        for (i in 0 until old.size * old.size) {
            val t = leaving(fx, now, i, old.size)
            val side = scatter(i, 1) - .5f
            loose(old.letter(i), i, side * 1.3f * t, -1.5f * t + 3.6f * t * t, side * 9 * tumble * t, 1 + .3f * t * (1 - t), 1 - t * t * t, art, g)
        }
        return
    }
    with(art.letters) {
        if (now < fx.dealtAt) for (i in 0 until old.size * old.size) {
            val t = leaving(fx, now, i, old.size)
            // The end of the last word may still be in the air.
            var scale = 1 - .35f * t
            if (now < fx.pillLasts) for (k in 0 until fx.found.length) if (fx.found[k] == i) scale *= hop(fx, now, k)
            letter(old.letter(i), g.centerX(i), g.centerY(i) + g.cell * .25f * t * t, ink, 1 - t, scale)
        } else for (i in 0 until next.size * next.size) {
            val t = arriving(fx, now, i, next.size)
            letter(next.letter(i), g.centerX(i), g.centerY(i) - g.cell * .55f * (1 - t), ink, t)
        }
    }
}

/** The letters of a new page come down on it row by row, bounce once and lie still. */
private fun DrawScope.droppingLetters(fx: WordFxController, now: Float, next: WordGrid, tumble: Float, art: WordArt, g: WordGeometry) {
    for (i in 0 until next.size * next.size) {
        val t = descent(fx, now, i, next.size)
        if (t <= 0f) continue
        val down = bounce(t)
        loose(next.letter(i), i, 0f, -1.2f * (1 - down), (scatter(i, 2) - .5f) * 4 * tumble * (1 - t), 1.25f - .25f * t, min(1f, t * 3.5f), art, g)
    }
}

/**
 * Everything over the letters. Pills, runes and hints live below them and stay when this ends. The
 * well keeps its rings to itself. Only a few sparks get away.
 */
internal fun DrawScope.drawWordLight(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    clipPath(g.outline) {
        if (fx.missed.exists) miss(fx, now, art, g)
        if (fx.found.exists) lockIn(fx, now, art, g)
        for (i in 0 until fx.runes) flare(fx, i, now, art, g)
        if (fx.hinted.exists) reveal(fx, now, art, g)
        if (fx.hintCell >= 0) halo(fx, now, art, g)
        if (fx.clearedAt >= 0f && now > fx.clearedAt) if (fx.finale) finale(fx, now, art, g) else ripple(fx, now, art, g)
    }
    if (fx.hintCell >= 0) coin(fx, now, art, g)
    fx.cheer?.let { gild(now - it.atMs, it.lifeMs, art, g) }
    sparks(fx, now, art, g)
}

/** The edge of the board turns to gold for as long as a new best is cheered. */
private fun DrawScope.gild(age: Float, life: Float, art: WordArt, g: WordGeometry) {
    if (age <= 0f || age >= life) return
    val alpha = unit(age, 0f, 90f) * (1 - unit(age, life * .55f, life * .45f))
    val at = Offset(g.wellLeft, g.wellTop)
    drawRoundRect(art.palette.ember, at, Size(g.well, g.well), CornerRadius(g.corner), art.glow, .4f * alpha)
    drawRoundRect(art.palette.nova, at, Size(g.well, g.well), CornerRadius(g.corner), art.edge, alpha)
}

/** The two rings an idle hint sends out, one per breath. */
private fun DrawScope.halo(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val t = unit(now, 0f, HINT_MS)
    val beat = (t * 2) % 1f
    drawCircle(art.pointer, g.cell * (.5f + .62f * easeOut(beat)), Offset(g.centerX(fx.hintCell), g.centerY(fx.hintCell)),
        hintGlow(t) * (1 - beat), art.ring(beat))
}

/**
 * The idle hint: the first letter of a word nobody has found yet becomes a lit coin and breathes twice.
 * It has nothing in common with the brackets of a paid hint, which stay on the board.
 */
private fun DrawScope.coin(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val grid = fx.hintGrid ?: return
    val t = unit(now, 0f, HINT_MS)
    val glow = hintGlow(t)
    if (glow <= 0f) return
    val p = art.palette
    val x = g.centerX(fx.hintCell)
    val y = g.centerY(fx.hintCell)
    drawCircle(art.pointer, g.cell * (.44f + .06f * glow), Offset(x, y), glow)
    with(art.letters) { letter(grid.letter(fx.hintCell), x, y, art.pointed, glow, 1 + .18f * glow) }
    // One glint runs round the rim of the coin.
    val turn = (t * 1.5f - .3f) * 2 * PI.toFloat()
    withTransform({
        translate(x + cos(turn) * g.cell * .47f, y + sin(turn) * g.cell * .47f)
        scale(.34f * glow, .34f * glow, Offset.Zero)
    }) {
        drawPath(art.star, p.nova)
        drawCircle(p.specular, g.cell * .16f, Offset.Zero)
    }
}

/** A pill over part of [path], from one letter to another, counted from its start. */
internal fun DrawScope.along(path: WordPath, from: Float, to: Float, half: Float, color: Color, alpha: Float,
    art: WordArt, g: WordGeometry, stroke: Stroke? = null) {
    val ray = path.direction
    with(art) {
        pill(g.centerX(path.start) + ray.dc * g.cell * from, g.centerY(path.start) + ray.dr * g.cell * from, ray,
            (to - from) * ray.stride(g.cell), half * g.cell, color, alpha, stroke)
    }
}

/** The ghost of the swipe turns red and lets go. In OFF it holds one flat tint and is gone. */
private fun DrawScope.miss(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val t = unit(now, 0f, fx.tier.miss)
    if (t >= 1f) return
    val p = art.palette
    val fade = if (fx.density == WordFxDensity.OFF) 1f else 1 - smooth(t)
    val tint = if (fx.calm) p.subtext else p.danger
    // In ARCADE it snaps back to where the finger began, like a rubber band that found nothing to hold on to.
    val end = (fx.missed.length - 1f) * if (fx.juice.curtain) 1 - smooth(unit(t, .12f, .7f)) else 1f
    along(fx.missed, 0f, end, WordArt.LIVE, tint, .26f * fade, art, g)
    along(fx.missed, 0f, end, WordArt.LIVE, tint, .9f * fade, art, g, art.edge)
}

/** Light runs down the word as its pill closes, then the rim cools. */
private fun DrawScope.lockIn(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val p = art.palette
    val end = fx.found.length - 1f
    val glow = p.blockGlows[fx.slot]
    val cool = 1 - unit(now, fx.tier.lock, fx.tier.flare)
    if (fx.density == WordFxDensity.SUBTLE) {
        along(fx.found, 0f, end, WordArt.FOUND, glow, .5f * cool * unit(now, 0f, fx.tier.lock), art, g, art.edge)
        return
    }
    val hyper = fx.density == WordFxDensity.HYPER
    val run = unit(now, 0f, fx.tier.lock + fx.tier.flare * if (hyper) .55f else .2f)
    if (run < 1f) {
        // The sheen is three nested pills, brightest at its heart.
        val head = (end + 1.6f) * smooth(run) - .8f
        for (i in 0..2) {
            val reach = (if (hyper) 1.15f else .8f) - i * .32f
            val from = (head - reach).coerceIn(0f, end)
            val to = (head + reach * .5f).coerceIn(0f, end)
            if (to > 0f && from < end) along(fx.found, from, to, WordArt.FOUND - i * .07f, p.core(glow), .13f + .05f * i, art, g)
        }
    }
    if (cool <= 0f) return
    val swell = 1 - cool
    along(fx.found, 0f, end, WordArt.FOUND + .16f * easeOut(swell), glow, .85f * cool * unit(now, 0f, fx.tier.lock * .6f), art, g, art.edge)
    if (hyper) along(fx.found, 0f, end, WordArt.FOUND + .34f * easeOut(swell), glow, .4f * cool * swell * 2, art, g, art.hair)
}

/** A rune goes off under its letter, one after another along the swipe. */
private fun DrawScope.flare(fx: WordFxController, index: Int, now: Float, art: WordArt, g: WordGeometry) {
    val t = unit(now, fx.runeAt[index], fx.tier.flare * 1.4f)
    if (t <= 0f || t >= 1f) return
    val p = art.palette
    val x = g.centerX(fx.runeCells[index])
    val y = g.centerY(fx.runeCells[index])
    val fade = 1 - t
    with(art) { rune(x, y, 1 + .7f * easeOut(t), fade, tag = false) }
    if (fx.density == WordFxDensity.SUBTLE) return
    drawCircle(p.nova, g.cell * (.4f + .75f * easeOut(t)), Offset(x, y), fade, art.ring(t))
    if (fx.density == WordFxDensity.HYPER) {
        val late = unit(t, .18f, .82f)
        if (late > 0f) drawCircle(p.ember, g.cell * (.3f + 1.35f * easeOut(late)), Offset(x, y), .8f * (1 - late), art.ring(late))
    }
    with(art.letters) {
        text(worth, 0, 3, x, y - g.cell * (.55f + .75f * easeOut(t)), p.crust, (fade * 2).coerceAtMost(1f) * .8f, .84f)
        text(worth, 0, 3, x, y - g.cell * (.58f + .75f * easeOut(t)), art.runeInk, (fade * 2).coerceAtMost(1f), .8f)
    }
}

internal fun hintColor(ability: WordAbility, art: WordArt) = when (ability) {
    WordAbility.HINT_FIRST -> art.palette.prism
    WordAbility.HINT_LETTER -> art.palette.ember
    WordAbility.SOLAR_SWEEP -> art.palette.nova
}

/** A radiant pulse from the first letter outwards, over the marks that stay. */
private fun DrawScope.reveal(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val t = unit(now, 0f, fx.tier.pulse)
    if (t >= 1f) return
    val p = art.palette
    val path = fx.hinted
    val tint = hintColor(fx.ability, art)
    val x = g.centerX(path.start)
    val y = g.centerY(path.start)
    if (fx.density == WordFxDensity.SUBTLE) {
        along(path, 0f, path.length - 1f, WordArt.LIVE, tint, .45f * (1 - t), art, g)
        return
    }
    for (i in 0..if (fx.density == WordFxDensity.HYPER) 2 else 1) {
        val local = unit(t, i * .16f, .6f)
        if (local > 0f && local < 1f) drawCircle(tint, g.cell * (.4f + (1.5f + .5f * i) * easeOut(local)), Offset(x, y), .9f * (1 - local), art.ring(local))
    }
    if (path.length < 2) return
    // The sun crosses the whole word and leaves its trail glowing behind it.
    val end = path.length - 1f
    val head = end * smooth(unit(t, .06f, .6f))
    val fade = 1 - unit(t, .6f, .4f)
    along(path, 0f, head, WordArt.LIVE, tint, WordArt.SWIPE * fade, art, g)
    val ray = path.direction
    val sun = Offset(x + ray.dc * g.cell * head, y + ray.dr * g.cell * head)
    drawCircle(tint, g.cell * .62f, sun, .3f * fade)
    drawCircle(p.core(tint), g.cell * .5f, sun, .55f * fade, art.edge)
}

/** Rings chase the solved letters off the board. */
private fun DrawScope.ripple(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    if (fx.density == WordFxDensity.SUBTLE) return
    val p = art.palette
    val x = g.centerX(fx.found.end)
    val y = g.centerY(fx.found.end)
    val rings = if (fx.density == WordFxDensity.HYPER) 3 else 1
    for (i in 0 until rings) {
        val t = unit(now, fx.clearedAt + i * 70f, fx.fadeMs * 1.35f)
        if (t <= 0f || t >= 1f) continue
        val tint = if (i == 0) p.blockGlows[fx.slot] else p.blocks[(fx.slot + i) % p.blocks.size]
        drawCircle(tint, g.board * 1.25f * easeOut(t), Offset(x, y), (if (rings == 1) .5f else .75f) * (1 - t), art.ring(t))
    }
}

/** Two bands of warm light cross the finished board, corner to corner. */
private fun DrawScope.finale(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val t = unit(now, fx.clearedAt, fx.tier.finale)
    if (t <= 0f || t >= 1f) return
    val p = art.palette
    val n = g.size
    val soft = fx.density == WordFxDensity.SUBTLE
    val hyper = fx.density == WordFxDensity.HYPER
    val span = 2f * n + 6f
    for (band in 0..if (hyper) 1 else 0) {
        val front = span * unit(t, band * .28f, .72f) - 3f
        for (i in 0 until n * n) {
            val near = 1 - abs(i / n + i % n - front) / 2.6f
            if (near <= 0f) continue
            val inset = g.cell * (.08f + .1f * (1 - near))
            drawRoundRect(if (band == 0) p.nova else p.ember, Offset(g.centerX(i) - g.cell / 2 + inset, g.centerY(i) - g.cell / 2 + inset),
                Size(g.cell - 2 * inset, g.cell - 2 * inset), CornerRadius(g.cell * .24f), alpha = near * if (soft) .16f else .32f)
        }
    }
    if (hyper) for (i in 0..1) {
        val local = unit(t, i * .12f, .6f)
        if (local > 0f && local < 1f) drawCircle(p.nova, g.board * .8f * easeOut(local), Offset(g.boardLeft + g.board / 2, g.boardTop + g.board / 2),
            .6f * (1 - local), art.ring(local))
    }
}

private fun DrawScope.sparks(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val p = art.palette
    val pool = fx.shards
    for (i in 0 until pool.count) {
        val t = (now - pool.bornMs[i]) / pool.lifeMs[i]
        if (t < 0f || t >= 1f) continue
        val hue = pool.color[i]
        if (!pool.twinkle[i]) {
            // A scrap of paper turns over as it falls, which is all that tells it from a dot.
            val wide = g.cell * pool.size[i] * 1.25f
            val high = wide * (.16f + .5f * abs(cos(pool.spin[i] * 4f + t * 9f)))
            withTransform({
                translate(g.boardLeft + pool.x[i] * g.cell, g.boardTop + pool.y[i] * g.cell)
                rotate(pool.spin[i] * (90f + 260f * t), Offset.Zero)
            }) {
                drawRoundRect(p.blocks[hue], Offset(-wide / 2, -high / 2), Size(wide, high), CornerRadius(wide * .12f), alpha = 1 - t * t * t)
            }
            continue
        }
        val size = max(0f, pool.size[i] * sin(t * PI.toFloat()))
        withTransform({
            translate(g.boardLeft + pool.x[i] * g.cell, g.boardTop + pool.y[i] * g.cell)
            rotate(pool.spin[i] * 60f, Offset.Zero)
            scale(size, size, Offset.Zero)
        }) {
            drawPath(art.star, if (hue >= 0) p.blockGlows[hue] else if (hue == ShardPool.GOLD) p.nova else p.ember, .95f)
            drawCircle(p.specular, g.cell * .14f, Offset.Zero)
        }
    }
}
