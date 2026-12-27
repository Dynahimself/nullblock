package dev.dyna.nullblock.ui.words

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.BoardSurface
import dev.dyna.nullblock.data.WordTileStyle
import dev.dyna.nullblock.ui.game.BoardCallout
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.words.WordAbility
import dev.dyna.nullblock.words.WordDirection
import dev.dyna.nullblock.words.WordEngine
import dev.dyna.nullblock.words.WordFairnessSpec
import dev.dyna.nullblock.words.WordGrid
import dev.dyna.nullblock.words.WordPath
import dev.dyna.nullblock.words.WordPuzzle

/**
 * The letter board in layers, each re-recorded only by the state it reads: the empty well never,
 * the pills and the letters when a word is found or a wave changes, the capsule while a finger
 * drags it, the light while it glows. Everything a letter could be confused by lies below it.
 */
@Composable
fun WordPlayfield(session: WordSession, touch: WordTouch, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val density = LocalDensity.current.density
    val fx = session.fx
    val size = session.engine?.info?.mode?.size ?: return

    BoxWithConstraints(modifier.semantics { contentDescription = describe(session) }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val geometry = remember(size, width, height, density) { WordGeometry(size, width, height, density) }
        val art = rememberWordArt(geometry.cell, density)
        // Read at event time: a layout change must not restart a gesture in progress.
        val currentGeometry by rememberUpdatedState(geometry)

        // A swipe belongs to the board it began on. Leaving, a new run and the final bell all drop it.
        DisposableEffect(session.active, session.engine, session.report == null) { onDispose { touch.clear() } }
        val trigger = fx.trigger
        LaunchedEffect(fx, trigger) { fx.run(trigger) }
        LaunchedEffect(touch) { touch.animate() }

        val layer = Modifier.fillMaxSize().graphicsLayer()
        Box(Modifier.fillMaxSize().wordInput(session, touch) { currentGeometry }) {
            Canvas(layer) { letterWell(art, geometry, density) }
            Box(Modifier.fillMaxSize().graphicsLayer {
                val now = fx.clockMs
                translationX = fx.shake(now, vertical = false) * density
                translationY = fx.shake(now, vertical = true) * density
            }) {
                Canvas(layer) {
                    session.revision
                    fx.trigger
                    val dealing = fx.dealMs
                    val closing = fx.pillMs
                    val solved = fx.solved
                    if (dealing >= 0f && solved != null) solvedMarks(solved, fx, dealing, art, geometry)
                    else session.engine?.let { marks(it, fx, closing, art, geometry) }
                }
                Canvas(layer) { capsule(touch, art, geometry) }
                Canvas(layer) {
                    session.revision
                    val dealing = fx.dealMs
                    val closing = fx.pillMs
                    session.engine?.let {
                        if (dealing >= 0f) dealLetters(fx, dealing, it.puzzle.grid, art, geometry)
                        else if (closing >= 0f && fx.juice.hop > 0f && it.puzzle.grid.size == geometry.size)
                            hoppingLetters(fx, closing, it.puzzle.grid, art, geometry)
                        else letters(it.puzzle.grid, art, geometry)
                    }
                }
                Canvas(layer) { session.engine?.let { fingertip(touch, it.puzzle.grid, art, geometry) } }
                Canvas(layer) {
                    fx.trigger
                    val now = fx.clockMs
                    if (now >= 0f) drawWordLight(fx, now, art, geometry)
                }
            }
            BoardCallout(fx.callout?.takeIf { it.row != WordFxController.SLOT }, { fx.clockMs }, geometry.wellLeft + geometry.well / 2, geometry.boardTop, geometry.board,
                geometry.cell)
            BoardCallout(fx.cheer, { fx.clockMs }, geometry.wellLeft + geometry.well / 2, geometry.boardTop, geometry.board, geometry.cell)
        }
    }
}

private fun describe(session: WordSession): String {
    val hud = session.hud
    return "Letter board, ${hud.found} of ${hud.target} words found"
}

// Input

/**
 * One finger, one straight line. The path follows the nearest of the eight rays, and what is lit when
 * the finger leaves is what counts. One or two letters are a slip and never reach the engine.
 */
private fun Modifier.wordInput(session: WordSession, touch: WordTouch, geometry: () -> WordGeometry): Modifier =
    pointerInput(session, touch) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val cell = geometry().cellAt(down.position.x, down.position.y)
            if (cell < 0 || !session.canPlay) return@awaitEachGesture
            down.consume()
            session.pressed()
            session.fx.land()
            touch.press(cell, geometry().size, session.juice)
            session.traced()
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    // A system cancel arrives as a release that is already consumed. Never act on it.
                    if (change.isConsumed && !change.pressed) break
                    change.consume()
                    if (!change.pressed) {
                        val path = touch.path
                        touch.clear()
                        if (path.length >= WordFairnessSpec.minSwipe) session.swipe(path, change.uptimeMillis - down.uptimeMillis)
                        break
                    }
                    if (touch.drag(geometry(), change.position.x, change.position.y)) session.traced()
                }
            } finally {
                touch.clear()
                session.released()
            }
        }
    }

// Drawing

/** Everything a letter stands on: the player's board surface, and the player's tiles on top of it. */
internal fun DrawScope.letterWell(art: WordArt, g: WordGeometry, density: Float) {
    val p = art.palette
    val floor = art.floor
    val bare = art.tiles.style == WordTileStyle.CLEAN_INK
    with(floor) { well(g.wellLeft, g.wellTop, g.well, g.corner) }
    if (!bare) {
        for (i in 0 until g.size * g.size) with(art.tiles) {
            tile(g.boardLeft + i % g.size * g.cell, g.boardTop + i / g.size * g.cell, i, (i / g.size + i % g.size) % 2 == 1)
        }
        return
    }
    when (floor.surface) {
        // The open page. A fine dot at every crossing keeps rows and columns apart without boxing the letters in.
        BoardSurface.RECESSED -> {
            val rim = density
            if (p.isLight) drawRoundRect(art.page, Offset(g.wellLeft + rim, g.wellTop + rim), Size(g.well - 2 * rim, g.well - 2 * rim),
                CornerRadius(g.corner - rim))
            for (row in 1 until g.size) for (col in 1 until g.size)
                drawCircle(p.raised, .9f * density, Offset(g.boardLeft + col * g.cell, g.boardTop + row * g.cell), alpha = .8f)
        }
        BoardSurface.CHECKER -> for (i in 0 until g.size * g.size) with(floor) {
            slot(g.boardLeft, g.boardTop, i % g.size, i / g.size, g.cell)
        }
        BoardSurface.SOFT_GLOW -> with(floor) { lines(g.boardLeft, g.boardTop, g.size, g.cell) }
    }
}

internal fun DrawScope.letters(grid: WordGrid, art: WordArt, g: WordGeometry) {
    val color = art.tiles.ink
    with(art.letters) { for (i in 0 until g.size * g.size) letter(grid.letter(i), g.centerX(i), g.centerY(i), color) }
}

/** Runes, then the pills of found words, then what the abilities have shown of the others. */
internal fun DrawScope.marks(engine: WordEngine, fx: WordFxController, closingMs: Float, art: WordArt, g: WordGeometry) {
    val puzzle = engine.puzzle
    if (puzzle.grid.size != g.size) return
    for (i in puzzle.bonusCells.indices) {
        val cell = puzzle.bonusCells[i]
        with(art) { rune(g.centerX(cell), g.centerY(cell), alpha = if (spent(engine, cell)) .4f else 1f) }
    }
    for (i in puzzle.words.indices) {
        val slot = engine.slot(i)
        if (slot < 0) continue
        val path = puzzle.words[i].path
        if (closingMs >= 0f && i == fx.foundIndex) closing(fx, closingMs, art, g) else foundPill(path, slot, 1f, art, g)
    }
    for (i in puzzle.words.indices) if (engine.reveal(i) > 0 && !engine.isFound(i)) hint(puzzle, i, engine.reveal(i), art, g)
}

private fun spent(engine: WordEngine, cell: Int): Boolean {
    for (i in engine.puzzle.words.indices) if (engine.isFound(i) && cell in engine.puzzle.words[i].path) return true
    return false
}

internal fun DrawScope.foundPill(path: WordPath, slot: Int, alpha: Float, art: WordArt, g: WordGeometry) {
    val hue = art.palette.blocks[slot]
    along(path, 0f, path.length - 1f, WordArt.FOUND, hue, WordArt.PILL * alpha, art, g)
    along(path, 0f, path.length - 1f, WordArt.FOUND, hue, .85f * alpha, art, g, art.edge)
}

/** The swiped capsule hardens into the word's own colour from the first letter to the last, and springs shut. */
private fun DrawScope.closing(fx: WordFxController, now: Float, art: WordArt, g: WordGeometry, alpha: Float = 1f) {
    val t = unit(now, 0f, fx.tier.lock)
    val p = art.palette
    val end = fx.found.length - 1f
    val hue = p.blocks[fx.slot]
    if (now >= fx.tier.lock && fx.juice.snap > 0f) {
        val swing = fx.juice.swing((now - fx.tier.lock) / fx.juice.settle)
        val half = WordArt.FOUND + fx.juice.snap * swing
        along(fx.found, 0f, end, half, hue, (WordArt.PILL + .3f * swing.coerceAtLeast(0f)) * alpha, art, g)
        along(fx.found, 0f, end, half, hue, .85f * alpha, art, g, art.edge)
        return
    }
    if (fx.tier.punch == 0f) {
        foundPill(fx.found, fx.slot, t, art, g)
        return
    }
    val swell = WordArt.LIVE + (WordArt.FOUND - WordArt.LIVE) * t
    along(fx.found, 0f, end, swell, p.accent, .3f * (1 - t), art, g)
    along(fx.found, 0f, end * t, swell, hue, WordArt.PILL + .3f * (1 - t), art, g)
    along(fx.found, 0f, end * t, swell, hue, .85f, art, g, art.edge)
}

internal fun DrawScope.solvedMarks(solved: WordPuzzle, fx: WordFxController, now: Float, art: WordArt, g: WordGeometry) {
    val alpha = 1 - unit(now, fx.clearedAt, fx.tier.fade * .7f)
    if (alpha <= 0f) return
    for (i in solved.words.indices) {
        val path = solved.words[i].path
        if (now < fx.pillLasts && i == fx.foundIndex) closing(fx, now, art, g, alpha)
        else foundPill(path, fx.solvedSlots[i].coerceAtLeast(0), alpha, art, g)
    }
}

/** What stays on the board after a hint. The player still has to make the swipe. */
private fun DrawScope.hint(puzzle: WordPuzzle, index: Int, level: Int, art: WordArt, g: WordGeometry) {
    val path = puzzle.words[index].path
    val p = art.palette
    if (level >= WordAbility.SOLAR_SWEEP.level) {
        along(path, 0f, path.length - 1f, WordArt.LIVE, p.nova, .17f, art, g)
        along(path, 0f, path.length - 1f, WordArt.LIVE, p.nova, .5f, art, g, art.hair)
    } else if (level >= WordAbility.HINT_LETTER.level) {
        along(path, 0f, 1f, WordArt.LIVE, p.ember, .28f, art, g)
        along(path, 0f, 1f, WordArt.LIVE, p.ember, .75f, art, g, art.hair)
    }
    val tint = when (level) {
        1 -> p.prism
        2 -> p.ember
        else -> p.nova
    }
    with(art) { beacon(g.centerX(path.start), g.centerY(path.start), tint) }
}

/** The live swipe, under the letters it takes in. It turns from grey to the accent once it is long enough to count. */
internal fun DrawScope.capsule(touch: WordTouch, art: WordArt, g: WordGeometry) {
    val path = touch.path
    if (!path.exists) return
    val p = art.palette
    val counts = path.length >= WordFairnessSpec.minSwipe
    val tint = if (counts) p.accent else p.subtext
    along(path, 0f, touch.reach, WordArt.LIVE, tint, if (counts) WordArt.SWIPE else .22f, art, g)
    along(path, 0f, touch.reach, WordArt.LIVE, tint, .95f, art, g, art.edge)
}

/** The letter under the finger, lifted off the page and lit from behind. */
internal fun DrawScope.fingertip(touch: WordTouch, grid: WordGrid, art: WordArt, g: WordGeometry) {
    val path = touch.path
    if (!path.exists) return
    val p = art.palette
    val counts = path.length >= WordFairnessSpec.minSwipe
    val tint = if (counts) p.accent else p.subtext
    val ray = path.direction
    // The glow leans after the finger. The disc snaps to its letter, so what is lit is what counts.
    val glow = Offset(g.centerX(path.start) + ray.dc * g.cell * touch.reach, g.centerY(path.start) + ray.dr * g.cell * touch.reach)
    drawCircle(tint, g.cell * .74f, glow, .12f)
    drawCircle(tint, g.cell * .6f, glow, .2f)
    // The letters behind it let go of the light one after another, and sink back into the page.
    for (i in 0 until path.length - 1) {
        val gone = touch.trailOf(i)
        if (gone >= 1f) continue
        val left = 1 - gone
        val at = Offset(g.centerX(path[i]), g.centerY(path[i]))
        drawCircle(tint, g.cell * (.3f + .17f * left), at, left)
        // The bright letter goes early and quickly. Half of it over the dark one below would be a grey nobody can read.
        with(art.letters) { letter(grid.letter(path[i]), at.x, at.y, p.ink, (left - .55f) / .15f, 1 + .16f * left) }
    }
    val spring = touch.springOf(path.length - 1)
    val juice = touch.juice
    val scale = 1 + juice.pop * juice.swing(spring)
    // The magnet: a new letter is pulled off its seat towards the last one and snaps back.
    val pull = if (path.length < 2 || spring >= 1f) 0f else .22f * juice.pop / .2f * (1 - spring) * (1 - spring) * (1 - spring)
    val x = g.centerX(path.end) - ray.dc * g.cell * pull
    val y = g.centerY(path.end) - ray.dr * g.cell * pull
    if (juice.halo > 0f && spring < 1f) {
        drawCircle(tint, g.cell * (.47f + juice.halo * spring * (2 - spring)), Offset(x, y), .75f * (1 - spring), art.ring(spring))
    }
    drawCircle(tint, g.cell * .47f * scale, Offset(x, y))
    with(art.letters) { letter(grid.letter(path.end), x, y, p.ink, scale = 1.16f * scale) }
}

/**
 * The letters in the finger's path, spelled out above the board where the hand does not cover
 * them. An arrow in front says the swipe runs against the grain of reading, and which way. It is
 * drawn and not composed, so following a finger costs one small canvas.
 */
@Composable
internal fun LiveSelection(session: WordSession, touch: WordTouch, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val density = LocalDensity.current.density
    val face = remember(density) { LetterFace(16 * density, face = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)) }
    val edge = remember(density) { Stroke(1.5f * density) }
    Canvas(modifier) {
        val path = touch.path
        val grid = session.engine?.puzzle?.grid
        if (path.exists && grid != null) {
            val swing = touch.juice.swing(touch.springOf(path.length - 1))
            spell(path, touch.direction, grid, face, p, edge, 1 + 1.6f * touch.juice.pop * swing)
        }
    }
}

/** [swell] is for the last letter, which has only just come in. */
internal fun DrawScope.spell(path: WordPath, ray: WordDirection?, grid: WordGrid, face: LetterFace, p: Palette, edge: Stroke, swell: Float = 1f) {
    val against = ray?.isReverse == true
    val step = minOf(19.dp.toPx(), (size.width - 60.dp.toPx()) / path.length)
    val arrow = if (against) 22.dp.toPx() else 0f
    val wide = path.length * step + arrow + 20.dp.toPx()
    val left = (size.width - wide) / 2
    val counts = path.length >= WordFairnessSpec.minSwipe
    val corner = CornerRadius(size.height / 2)
    drawRoundRect(if (counts) p.wash(p.accent, .24f) else p.card, Offset(left, 0f), Size(wide, size.height), corner)
    drawRoundRect(if (counts) p.accent else p.hairline, Offset(left, 0f), Size(wide, size.height), corner, edge)
    val y = size.height / 2
    val hinge = left + 21.dp.toPx()
    if (against) withTransform({
        translate(hinge, y)
        rotate(ray.degrees, Offset.Zero)
    }) {
        val tip = 6.dp.toPx()
        val line = 2.dp.toPx()
        drawLine(p.accent, Offset(-tip, 0f), Offset(tip, 0f), line, StrokeCap.Round)
        drawLine(p.accent, Offset(tip, 0f), Offset(tip * .3f, -tip * .7f), line, StrokeCap.Round)
        drawLine(p.accent, Offset(tip, 0f), Offset(tip * .3f, tip * .7f), line, StrokeCap.Round)
    }
    val first = left + 10.dp.toPx() + arrow + step / 2
    with(face) {
        for (i in 0 until path.length) letter(grid.letter(path[i]), first + i * step, y, if (counts) p.text else p.subtext,
            scale = if (i == path.length - 1) swell else 1f)
    }
}
