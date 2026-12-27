package dev.dyna.nullblock.ui.game

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import dev.dyna.nullblock.data.FxIntensity
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.engine.SpecialTileType
import dev.dyna.nullblock.ui.theme.Palette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Constant-width strokes for the effects layer, sized once per layout. */
@Immutable
class FxInk(cell: Float) {
    val ring = Stroke(cell * .12f)
    val thinRing = Stroke(cell * .05f)
    val edge = Stroke(cell * .09f)
}

private fun unit(now: Float, start: Float, length: Float) = ((now - start) / length).coerceIn(0f, 1f)
private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
/** Shoots past the mark by about a tenth and comes back to rest on it. */
internal fun backOut(t: Float): Float = (t - 1).let { 1 + it * it * (2.7f * it + 1.7f) }

/** One frame of [fx]. Reads preallocated arrays only: no objects are created here. */
fun DrawScope.drawFx(fx: FxPlaybackController, now: Float, art: BlockArt, ink: FxInk, g: PlayfieldGeometry) {
    val p = art.palette
    val rich = fx.intensity != FxIntensity.MINIMAL
    withTransform({ translate(g.boardLeft, g.boardTop) }) {
        if (fx.rising) rise(fx, now, art)
        if (fx.landed != 0uL) landing(fx, now, art)
        if (fx.juice.shove > 0f && fx.landed != 0uL && now < fx.juice.landMs) shoved(fx, now, art)
        if (rich && fx.relief != 0uL) breath(fx, now, p, ink, g.cell)
        departures(fx, now, art, rich)
        if (!rich) return@withTransform
        if (fx.lines.count > 0) {
            shimmer(fx, now, p, g.cell)
            sweeps(fx, now, p, g.cell)
        }
        for (m in 0 until fx.marks) {
            val start = fx.markAt[m]
            if (now < start) continue
            val cell = fx.markCell[m]
            val x = (cell % 8 + .5f) * g.cell
            val y = (cell / 8 + .5f) * g.cell
            when (fx.markKind[m]) {
                FxPlaybackController.MARK_NOVA -> nova(now - start, x, y, g.cell, ink, p)
                FxPlaybackController.MARK_PRISM -> prism(now - start, x, y, g.cell, g.board, p)
                FxPlaybackController.MARK_CRACK -> flash(now - start, x, y, g.cell, p.specular, 170f)
                FxPlaybackController.MARK_SHATTER -> shatter(now - start, x, y, g.cell, ink, p)
                FxPlaybackController.MARK_AMP -> amp(now - start, x, y, art)
            }
        }
        if (fx.bowAt >= 0f && now >= fx.bowAt) bow(fx, now - fx.bowAt, art)
        flights(fx, now, art)
        squares(fx.particles, now, p, g.cell)
        if (fx.perfectAt >= 0f) perfect(now - fx.perfectAt, p, g, ink)
        else if (fx.bestAt >= 0f && fx.juice.level != JuiceLevel.CALM) gilt(now - fx.bestAt, p, g, ink, fx.juice.level >= JuiceLevel.JUICY)
    }
}

/**
 * New tiles glint once as they seat. While they settle the board leaves their cells open, and they are
 * drawn here: pressed into the board by the drop, springing back out, then still.
 */
private fun DrawScope.landing(fx: FxPlaybackController, now: Float, art: BlockArt) {
    val cell = art.cell
    val t = unit(now, 0f, max(150f, fx.juice.landMs))
    if (t >= 1f) return
    val loose = fx.seating
    val still = fx.juice.landMs == 0f
    val scale = if (still) 1.12f - .12f * t else fx.juice.settle(now)
    val inset = cell * (1 - scale) / 2 + if (still) 0f else cell * .035f
    val side = cell - 2 * inset
    val glint = fx.juice.glint * (1 - t) * (1 - t * .5f)
    val slideX = fx.glideX(now) * cell
    val slideY = fx.glideY(now) * cell
    var cells = fx.landed and fx.removed.inv()
    while (cells != 0uL) {
        val i = cells.countTrailingZeroBits()
        cells = cells and (cells - 1uL)
        val x = i % 8 * cell + slideX
        val y = i / 8 * cell + slideY
        if ((loose shr i) and 1uL != 0uL) with(art) { drawTile(x, y, fx.colors[i].toInt(), fx.types[i], fx.armor[i].toInt(), scale) }
        drawRoundRect(art.palette.specular, Offset(x + inset, y + inset), Size(side, side), CornerRadius(side * art.roundness), alpha = glint)
    }
}

/** The tiles beside a landing are shoved aside, the nearest first and hardest, and swing back into their cells. */
private fun DrawScope.shoved(fx: FxPlaybackController, now: Float, art: BlockArt) {
    val cell = art.cell
    var cells = fx.seating and fx.landed.inv()
    while (cells != 0uL) {
        val i = cells.countTrailingZeroBits()
        cells = cells and (cells - 1uL)
        val age = now - fx.shoveAt[i]
        val swing = if (age <= 0f) 0f else 1.55f * exp(-age / 66f) * sin(age * PI.toFloat() / 92f)
        with(art) {
            drawTile((i % 8 + fx.shoveX[i] * swing) * cell, (i / 8 + fx.shoveY[i] * swing) * cell, fx.colors[i].toInt(), fx.types[i],
                fx.armor[i].toInt(), 1 - .05f * abs(swing))
        }
    }
}

/** A run begins: a light crosses the empty floor from corner to corner, and the tiles there are stand up in its wake. */
private fun DrawScope.rise(fx: FxPlaybackController, now: Float, art: BlockArt) {
    val cell = art.cell
    val inset = cell * .05f
    val side = Size(cell - 2 * inset, cell - 2 * inset)
    for (i in 0..63) {
        val age = now - (i / 8 + i % 8) * 18f
        if (age <= 0f) continue
        val x = i % 8 * cell
        val y = i / 8 * cell
        if ((fx.seating shr i) and 1uL != 0uL) {
            val t = min(1f, age / 300f)
            with(art) { drawTile(x, y, fx.colors[i].toInt(), fx.types[i], fx.armor[i].toInt(), max(.02f, backOut(t)), min(1f, t * 4)) }
            continue
        }
        val t = age / 260f
        if (t < 1f) drawRoundRect(art.palette.accent, Offset(x + inset, y + inset), side, CornerRadius(cell * .19f), alpha = .26f * sin(t * PI.toFloat()))
    }
}

/** A run ends: what is left of the board takes a bow, row after row from the bottom up. */
private fun DrawScope.bow(fx: FxPlaybackController, age: Float, art: BlockArt) {
    val cell = art.cell
    var cells = fx.seating
    while (cells != 0uL) {
        val i = cells.countTrailingZeroBits()
        cells = cells and (cells - 1uL)
        val t = ((age - (7 - i / 8) * 34f - abs(i % 8 - 3.5f) * 7f) / 340f).coerceIn(0f, 1f)
        val hop = sin(t * PI.toFloat())
        withTransform({
            translate((i % 8 + .5f) * cell, (i / 8 + .5f - .42f * hop) * cell)
            rotate((scatter(i, 3) - .5f) * 34f * hop * (1 - t), Offset.Zero)
        }) {
            with(art) { drawTile(-cell / 2, -cell / 2, fx.colors[i].toInt(), fx.types[i], fx.armor[i].toInt(), 1 + .1f * hop) }
        }
    }
}

/** Every full line catches the light for a moment, all of it at once, before the wave comes to take it. */
private fun DrawScope.shimmer(fx: FxPlaybackController, now: Float, p: Palette, cell: Float) {
    val juice = fx.juice
    if (juice.shimmer == 0f) return
    val t = now / juice.shimmerMs
    if (t >= 1f) return
    val glow = juice.shimmer * if (t < .35f) .4f + .6f * t / .35f else 1 - (t - .35f) / .65f
    val inset = cell * .035f
    val long = cell * 8 - 2 * inset
    val wide = cell - 2 * inset
    val corner = CornerRadius(cell * .2f)
    for (n in 0..7) {
        if (fx.lines.rows and (1 shl n) != 0) drawRoundRect(p.specular, Offset(inset, n * cell + inset), Size(long, wide), corner, alpha = glow)
        if (fx.lines.cols and (1 shl n) != 0) drawRoundRect(p.specular, Offset(n * cell + inset, inset), Size(wide, long), corner, alpha = glow)
    }
}

/** Every relieved line fills with light and lets it go, like one slow breath. */
private fun DrawScope.breath(fx: FxPlaybackController, now: Float, p: Palette, ink: FxInk, cell: Float) {
    val t = unit(now, fx.reliefAt - 60f, 760f)
    if (t <= 0f || t >= 1f) return
    val glow = sin(t * PI.toFloat())
    val open = easeOut(t)
    for (n in 0..7) {
        if (fx.reliefLines.rows and (1 shl n) != 0) lightTube(true, n * cell, glow, open, p, ink, cell)
        if (fx.reliefLines.cols and (1 shl n) != 0) lightTube(false, n * cell, glow, open, p, ink, cell)
    }
}

/** A bright rim and a thread of light that opens from the middle. The faint fill keeps crossings from showing as patches. */
private fun DrawScope.lightTube(across: Boolean, at: Float, glow: Float, open: Float, p: Palette, ink: FxInk, cell: Float) {
    val board = cell * 8
    val inset = cell * .03f
    val corner = CornerRadius(cell * .3f)
    val from = if (across) Offset(inset, at + inset) else Offset(at + inset, inset)
    val size = if (across) Size(board - 2 * inset, cell - 2 * inset) else Size(cell - 2 * inset, board - 2 * inset)
    drawRoundRect(p.zen, from, size, corner, alpha = .12f * glow)
    drawRoundRect(p.zen, from, size, corner, ink.thinRing, .85f * glow)
    val middle = at + cell / 2
    val near = board / 2 * (1 - open) + cell * .2f
    val far = board - near
    val thread = if (across) Offset(near, middle) else Offset(middle, near)
    val end = if (across) Offset(far, middle) else Offset(middle, far)
    drawLine(p.zen, thread, end, cell * .3f, StrokeCap.Round, alpha = .22f * glow)
    drawLine(p.core(p.zen), thread, end, cell * .06f, StrokeCap.Round, alpha = .7f * glow)
}

/** A relieved tile loses its weight: it lightens, drifts up and thins out. Nothing bursts. */
private fun DrawScope.dissolve(fx: FxPlaybackController, now: Float, art: BlockArt, i: Int) {
    val t = unit(now, fx.vanishAt[i], FxPlaybackController.DISSOLVE_MS)
    if (t >= 1f) return
    val cell = art.cell
    val x = i % 8 * cell
    val y = i / 8 * cell - cell * .22f * t * t
    val scale = 1 - .22f * t
    with(art) { drawTile(x, y, fx.colors[i].toInt(), scale = scale, alpha = 1 - t * t * t) }
    val inset = cell * (1 - scale) / 2 + cell * .035f
    val side = cell - 2 * inset
    drawRoundRect(art.palette.specular, Offset(x + inset, y + inset), Size(side, side), CornerRadius(side * art.roundness),
        alpha = .5f * sin(t * PI.toFloat()))
}

/**
 * Tiles that left the board hold their place until their wave arrives, flare, then collapse. The livelier
 * the board, the more they swell as it draws near. Those that have only just landed settle on the way.
 */
private fun DrawScope.departures(fx: FxPlaybackController, now: Float, art: BlockArt, rich: Boolean) {
    val cell = art.cell
    val swell = fx.juice.swell
    val landing = fx.juice.settle(now)
    if (rich) {
        var calm = fx.relief
        while (calm != 0uL) {
            dissolve(fx, now, art, calm.countTrailingZeroBits())
            calm = calm and (calm - 1uL)
        }
    }
    // In ARCADE they fly, and [flights] has them from the first frame.
    if (fx.juice.toss > 0f) return
    var cells = if (rich) fx.removed and fx.relief.inv() else fx.removed
    while (cells != 0uL) {
        val i = cells.countTrailingZeroBits()
        cells = cells and (cells - 1uL)
        val start = fx.vanishAt[i]
        val t = if (rich) unit(now, start, 185f) else unit(now, 0f, 200f)
        if (t >= 1f) continue
        val x = i % 8 * cell
        val y = i / 8 * cell
        val special = fx.types[i]
        val hp = if (special == SpecialTileType.ARMOR) fx.armor[i].toInt() else 0
        val near = unit(now, start - NEAR_MS, NEAR_MS)
        var scale = if (!rich) 1f else if (t < .25f) 1f + swell * near * near + .36f * t else (1.09f + swell) * (1 - (t - .25f) / .75f)
        if ((fx.landed shr i) and 1uL != 0uL) scale *= landing
        with(art) { drawTile(x, y, fx.colors[i].toInt(), special, hp, scale, if (rich) min(1f, 1.6f * (1 - t)) else 1 - t) }
        val flare = if (t < .25f) t * 4 else 1 - (t - .25f) / .75f
        if (now >= start && flare > 0f) {
            val inset = cell * (1 - scale) / 2 + cell * .035f
            val side = cell - 2 * inset
            if (side > 0f) drawRoundRect(art.palette.specular, Offset(x + inset, y + inset), Size(side, side),
                CornerRadius(side * art.roundness), alpha = flare * if (rich) .8f else .3f)
        }
    }
}

/** How long a tile sees its wave coming. */
private const val NEAR_MS = 60f

/** A light front runs outward along each cleared line from where the piece landed. */
private fun DrawScope.sweeps(fx: FxPlaybackController, now: Float, p: Palette, cell: Float) {
    val t = (now - 24f) / FxPlaybackController.SWEEP_MS
    if (t < 0f) return
    val fade = 1 - unit(now, 60f, 250f)
    if (fade <= 0f) return
    val board = cell * 8
    val girth = fx.juice.sweep
    val row = fx.origin / 8
    val col = fx.origin % 8
    for (n in 0..7) {
        if (fx.lines.rows and (1 shl n) != 0) {
            val reach = (t - abs(n - row) + .5f) * cell
            if (reach > 0f) {
                front(true, (col + .5f) * cell - reach, (col + .5f) * cell + reach, (n + .5f) * cell, board, cell, fade, girth, p)
            }
        }
        if (fx.lines.cols and (1 shl n) != 0) {
            val reach = (t - abs(n - col) + .5f) * cell
            if (reach > 0f) {
                front(false, (row + .5f) * cell - reach, (row + .5f) * cell + reach, (n + .5f) * cell, board, cell, fade, girth, p)
            }
        }
    }
}

/** A hot core inside a wide glow, round at both ends, with a spark on each travelling tip. */
private fun DrawScope.front(horizontal: Boolean, start: Float, end: Float, middle: Float, board: Float, cell: Float,
    fade: Float, girth: Float, p: Palette) {
    val from = max(0f, start)
    val to = min(board, end)
    for (layer in 0..2) {
        val width = cell * when (layer) {
            0 -> .7f
            1 -> .26f
            else -> .1f
        } * (.35f + .65f * fade) * girth
        drawRoundRect(if (layer == 2) p.specular else p.accent,
            if (horizontal) Offset(from, middle - width / 2) else Offset(middle - width / 2, from),
            if (horizontal) Size(to - from, width) else Size(width, to - from), CornerRadius(width / 2),
            alpha = fade * if (layer == 0) .3f else .95f)
    }
    val spark = cell * .2f * fade * girth
    if (start > 0f) drawCircle(p.core(p.accent), spark, if (horizontal) Offset(from, middle) else Offset(middle, from), fade)
    if (end < board) drawCircle(p.core(p.accent), spark, if (horizontal) Offset(to, middle) else Offset(middle, to), fade)
}

private fun DrawScope.nova(age: Float, x: Float, y: Float, cell: Float, ink: FxInk, p: Palette) {
    val t = age / 270f
    if (t >= 1f) return
    val reach = easeOut(t)
    val fade = 1 - t
    val center = Offset(x, y)
    drawCircle(p.ember, cell * 1.75f * reach, center, .34f * fade)
    drawCircle(p.nova, cell * 1.1f * (1 - t * .6f), center, .75f * fade * fade)
    drawCircle(p.nova, cell * (.3f + 1.85f * reach), center, fade, ink.ring)
    drawCircle(p.core(p.ember), cell * (.2f + 1.5f * reach), center, .8f * fade, ink.thinRing)
}

private fun DrawScope.prism(age: Float, x: Float, y: Float, cell: Float, board: Float, p: Palette) {
    val t = age / 270f
    if (t >= 1f) return
    val fade = 1 - t
    val reach = min(1f, t * 3.2f) * board
    val left = max(0f, x - reach)
    val right = min(board, x + reach)
    val top = max(0f, y - reach)
    val bottom = min(board, y + reach)
    var thickness = cell * .8f * fade
    var alpha = .38f
    for (layer in 0..2) {
        val tint = if (layer == 2) p.specular else p.prism
        drawRect(tint, Offset(left, y - thickness / 2), Size(right - left, thickness), alpha = alpha)
        drawRect(tint, Offset(x - thickness / 2, top), Size(thickness, bottom - top), alpha = alpha)
        thickness *= .42f
        alpha = min(1f, alpha + .3f)
    }
    drawCircle(p.specular, cell * .42f * fade, Offset(x, y), fade)
}

private fun DrawScope.flash(age: Float, x: Float, y: Float, cell: Float, color: Color, length: Float) {
    val t = age / length
    if (t >= 1f) return
    val side = cell * (.96f + .22f * t)
    drawRoundRect(color, Offset(x - side / 2, y - side / 2), Size(side, side), CornerRadius(side * .2f), alpha = .78f * (1 - t))
}

private fun DrawScope.shatter(age: Float, x: Float, y: Float, cell: Float, ink: FxInk, p: Palette) {
    flash(age, x, y, cell, p.steel, 150f)
    val t = age / 260f
    if (t < 1f) drawCircle(p.steel, cell * (.4f + .8f * easeOut(t)), Offset(x, y), .8f * (1 - t), ink.thinRing)
}

private fun DrawScope.amp(age: Float, x: Float, y: Float, art: BlockArt) {
    val t = age / 420f
    if (t >= 1f) return
    val scale = 1f + 1.1f * easeOut(min(1f, t * 1.8f))
    val alpha = if (t < .55f) 1f else 1 - (t - .55f) / .45f
    with(art) { drawAmpBadge(x, y - cell * .5f * easeOut(t), scale, alpha) }
}

private fun DrawScope.squares(pool: ParticlePool, now: Float, p: Palette, cell: Float) {
    for (i in 0 until pool.count) {
        val t = (now - pool.bornMs[i]) / pool.lifeMs[i]
        if (t < 0f || t >= 1f) continue
        val side = pool.size[i] * cell * (1 - t * .55f)
        val x = pool.x[i] * cell
        val y = pool.y[i] * cell
        if (pool.color[i] == ParticlePool.MOTE) {
            drawCircle(p.zen, side * 1.9f, Offset(x, y), .3f * (1 - t))
            drawCircle(p.core(p.zen), side * .8f, Offset(x, y), .9f * (1 - t))
            continue
        }
        if (pool.color[i] == ParticlePool.GOLD) {
            star(x, y, pool.size[i] * cell * sin(PI.toFloat() * sqrt(t)), pool.spin[i] * t * 90f, p)
            continue
        }
        if (pool.color[i] >= ParticlePool.FLAKE) {
            // Paper turning over as it falls: edge-on for an instant, then broad again.
            val turn = abs(cos(t * 11f + pool.spin[i] * 3f))
            val flake = pool.size[i] * cell
            withTransform({
                translate(x, y)
                rotate(pool.spin[i] * t * 200f, Offset.Zero)
            }) {
                drawRect(p.blocks[pool.color[i] - ParticlePool.FLAKE], Offset(-flake / 2, -flake * turn / 2), Size(flake, flake * turn),
                    alpha = min(1f, 2.6f * (1 - t)))
            }
            continue
        }
        withTransform({
            translate(x, y)
            rotate(pool.spin[i] * t * 260f, Offset.Zero)
        }) {
            drawRect(p.blocks[pool.color[i]], Offset(-side / 2, -side / 2), Size(side, side), alpha = 1 - t * t)
        }
    }
}

/** Gold to look at. Words on a pale page need the deep amber of [Palette.warning], but a star may shine like a yellow block. */
internal val Palette.gold get() = if (isLight) blocks[6] else warning

/** A four-pointed star. Its long arms are thin and its heart is hot, so it reads as a glint and not as a tile. */
private fun DrawScope.star(x: Float, y: Float, reach: Float, turn: Float, p: Palette) {
    if (reach <= 0f) return
    val gold = p.gold
    withTransform({
        translate(x, y)
        rotate(turn, Offset.Zero)
    }) {
        drawCircle(gold, reach * 1.05f, Offset.Zero, alpha = .2f)
        drawLine(gold, Offset(-reach * 1.5f, 0f), Offset(reach * 1.5f, 0f), reach * .34f, StrokeCap.Round)
        drawLine(gold, Offset(0f, -reach * 1.5f), Offset(0f, reach * 1.5f), reach * .34f, StrokeCap.Round)
        drawCircle(gold, reach * .55f, Offset.Zero)
        drawCircle(p.specular, reach * .3f, Offset.Zero)
    }
}

/** One gold frame leaving the board. JUICY sends a second after it. */
private fun DrawScope.gilt(age: Float, p: Palette, g: PlayfieldGeometry, ink: FxInk, twice: Boolean) {
    for (wave in 0..if (twice) 1 else 0) {
        val t = (age - wave * 170f) / 460f
        if (t <= 0f || t >= 1f) continue
        val grow = g.cell * .16f * easeOut(t)
        drawRoundRect(p.warning, Offset(-grow, -grow), Size(g.board + 2 * grow, g.board + 2 * grow), CornerRadius(g.cell * .26f),
            if (wave == 0) ink.edge else ink.thinRing, alpha = if (t < .15f) t / .15f else 1 - (t - .15f) / .85f)
    }
}

/** The whole well lights from corner to corner, framed by a widening border. */
private fun DrawScope.perfect(age: Float, p: Palette, g: PlayfieldGeometry, ink: FxInk) {
    if (age < 0f) return
    val t = min(1f, age / 430f)
    if (t >= 1f) return
    val glow = if (t < .22f) t / .22f else 1 - (t - .22f) / .78f
    for (i in 0..63) {
        val lag = (i / 8 + i % 8) * .032f
        val local = ((t - lag) / .34f)
        if (local <= 0f || local >= 1f) continue
        val tint = p.blocks[(i / 8 + i % 8) % 8]
        val pulse = if (local < .4f) local / .4f else 1 - (local - .4f) / .6f
        val inset = g.cell * .06f
        drawRoundRect(tint, Offset(i % 8 * g.cell + inset, i / 8 * g.cell + inset),
            Size(g.cell - 2 * inset, g.cell - 2 * inset), CornerRadius(g.cell * .2f), alpha = .85f * pulse)
    }
    drawRoundRect(p.specular, Offset.Zero, Size(g.board, g.board), CornerRadius(g.cell * .2f), alpha = .2f * glow)
    val grow = g.cell * .14f * t
    drawRoundRect(p.warning, Offset(-grow, -grow), Size(g.board + 2 * grow, g.board + 2 * grow),
        CornerRadius(g.cell * .26f), ink.edge, alpha = glow)
}
