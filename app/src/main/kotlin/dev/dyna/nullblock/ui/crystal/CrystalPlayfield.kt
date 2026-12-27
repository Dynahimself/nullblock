package dev.dyna.nullblock.ui.crystal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.dyna.nullblock.crystal.CrystalBoardView
import dev.dyna.nullblock.crystal.CrystalFairnessSpec
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.crystal.Grid
import dev.dyna.nullblock.engine.BoardBitmask
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.components.rememberBoardFloor
import dev.dyna.nullblock.ui.game.BoardCallout
import dev.dyna.nullblock.ui.game.FieldStrokes
import dev.dyna.nullblock.ui.theme.LocalPalette
import kotlin.math.abs

/**
 * The crystal board as five layers, each re-recorded only by the state it reads: the empty well
 * never, the gems while they move, the reticle on touch, the light while it glows.
 */
@Composable
fun CrystalPlayfield(session: CrystalSession, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val density = LocalDensity.current.density
    val touch = remember(session) { CrystalTouch() }
    val fx = session.fx

    BoxWithConstraints(modifier.semantics { contentDescription = describe(session) }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val geometry = remember(width, height, density) { CrystalGeometry(width, height, density) }
        val art = rememberCrystalArt(geometry.cell)
        val ink = remember(palette, geometry) { CrystalInk(palette, geometry.cell) }
        val strokes = remember(density) { FieldStrokes(density) }
        val floor = rememberBoardFloor()
        // Read at event time: a layout change must not restart a gesture in progress.
        val currentGeometry by rememberUpdatedState(geometry)

        DisposableEffect(session.active, session.engine) { onDispose { touch.clear() } }
        // Arming an ability puts the chosen gem down. The strike will move the board under it.
        DisposableEffect(session.aim) {
            if (session.aim != CrystalAim.NONE) touch.selected = -1
            onDispose {}
        }
        val trigger = fx.trigger
        LaunchedEffect(fx, trigger) { fx.run(trigger) }

        val shaken = Modifier.fillMaxSize().graphicsLayer {
            val now = fx.clockMs
            translationX = fx.shake(now, vertical = false) * density
            translationY = fx.shake(now, vertical = true) * density
            val zoom = fx.zoom(now)
            scaleX = zoom
            scaleY = zoom
            rotationZ = fx.twist(now)
        }
        Box(Modifier.fillMaxSize().crystalInput(session, touch) { currentGeometry }) {
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { crystalWell(floor, geometry, density) }
            Canvas(shaken) {
                session.revision
                fx.trigger
                val now = fx.boardMs
                if (now >= 0f) drawMotion(fx, now, art, ink, geometry, touch.held)
                else session.engine?.let { gems(it.board, touch.held, session.aim, art, geometry) }
            }
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                session.revision
                session.engine?.let { reticle(it.board, session, touch, art, geometry, density, strokes) }
            }
            Canvas(shaken) {
                fx.trigger
                val now = fx.clockMs
                if (now >= 0f) drawLight(fx, now, art, ink, geometry)
            }
            BoardCallout(fx.callout, { fx.clockMs }, geometry.wellLeft + geometry.well / 2, geometry.boardTop, geometry.board,
                geometry.cell)
            BoardCallout(fx.cheer, { fx.clockMs }, geometry.wellLeft + geometry.well / 2, geometry.boardTop, geometry.board,
                geometry.cell)
        }
    }
}

private fun describe(session: CrystalSession): String {
    val hud = session.hud
    val left = hud.movesLeft
    return "Crystal board, ${hud.validSwaps} swaps available" + if (left == null) "" else ", $left ${if (left == 1) "move" else "moves"} left"
}

// Input

/**
 * Swipe or tap-tap, whichever the hand prefers, with no mode between them. A press leans the gem.
 * Pushed far enough towards a neighbour it swaps at once, without waiting for release.
 */
private fun Modifier.crystalInput(session: CrystalSession, touch: CrystalTouch, geometry: () -> CrystalGeometry): Modifier =
    pointerInput(session, touch) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val cell = geometry().cellAt(down.position.x, down.position.y)
            if (cell < 0 || !session.canPlay) return@awaitEachGesture
            down.consume()
            session.pressed()
            // A tap on a moving board asks it to hurry, and nothing more: the gem it lands on may be gone already.
            val hurrying = !session.fx.settled
            session.fx.hurry()
            try {
                if (session.aim == CrystalAim.NONE) swipeOrTap(session, touch, geometry, down, cell, hurrying)
                else takeAim(session, touch, geometry, down, cell)
            } finally {
                session.released()
            }
        }
    }

private suspend fun AwaitPointerEventScope.swipeOrTap(session: CrystalSession, touch: CrystalTouch, geometry: () -> CrystalGeometry,
    down: PointerInputChange, cell: Int, hurrying: Boolean) {
    if (!hurrying) session.touch()
    touch.press(cell)
    var fired = false
    var still = true
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            // A system cancel arrives as a release that is already consumed. Never act on it.
            if (change.isConsumed && !change.pressed) break
            change.consume()
            if (!change.pressed) {
                if (still && !fired && !hurrying) tap(session, touch, cell)
                break
            }
            if (fired) continue
            val g = geometry()
            val dx = change.position.x - down.position.x
            val dy = change.position.y - down.position.y
            touch.lean(dx / g.cell, dy / g.cell)
            if (maxOf(abs(dx), abs(dy)) >= g.cell * CrystalGeometry.SWIPE) still = false
            val to = g.swipeTarget(cell, dx, dy)
            if (to >= 0) {
                fired = true
                val lead = maxOf(abs(touch.leanX), abs(touch.leanY))
                touch.release()
                touch.selected = -1
                attempt(session, touch, cell, to, lead)
            }
        }
    } finally {
        touch.release()
    }
}

private fun tap(session: CrystalSession, touch: CrystalTouch, cell: Int) {
    val first = touch.selected
    if (first == cell) {
        touch.selected = -1
        return
    }
    if (first >= 0 && Grid.adjacent(first, cell)) {
        touch.selected = -1
        attempt(session, touch, first, cell, 0f)
        return
    }
    if (first >= 0) touch.switches++
    touch.selected = cell
    session.picked()
}

private fun attempt(session: CrystalSession, touch: CrystalTouch, from: Int, to: Int, lead: Float) = session.fx.whenSettled {
    if (session.canPlay) {
        if (session.swap(from, to, session.timing(touch.switches), lead)) touch.switches = 0 else touch.switches++
    }
}

/** Pressing shows what would be hit. Letting go fires, and letting go outside the board does not. */
private suspend fun AwaitPointerEventScope.takeAim(session: CrystalSession, touch: CrystalTouch, geometry: () -> CrystalGeometry,
    down: PointerInputChange, cell: Int) {
    touch.selected = -1
    touch.aimed = cell
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed && !change.pressed) break
            change.consume()
            val over = geometry().cellAt(change.position.x, change.position.y)
            if (!change.pressed) {
                if (over >= 0) session.fx.whenSettled { if (session.canPlay) session.strike(over) }
                break
            }
            touch.aimed = over
        }
    } finally {
        touch.aimed = -1
    }
}

// Drawing

/** The empty board. The gems lie on it in a layer of their own. */
internal fun DrawScope.crystalWell(floor: BoardFloor, g: CrystalGeometry, density: Float) = with(floor) {
    well(g.wellLeft, g.wellTop, g.well, 13 * density)
    slots(floor, g.boardLeft, g.boardTop, g.cell)
}

internal fun DrawScope.slots(floor: BoardFloor, left: Float, top: Float, cell: Float) = with(floor) {
    lines(left, top, 8, cell)
    for (i in 0..63) slot(left, top, i % 8, i / 8, cell)
}

private fun DrawScope.gems(board: CrystalBoardView, held: Int, aim: CrystalAim, art: CrystalArt, g: CrystalGeometry) {
    for (i in 0..63) {
        if (i == held) continue
        val special = board.special(i)
        // Specials cannot be transmuted, so they step back while that is what a tap would do.
        val alpha = if (aim == CrystalAim.TRANSMUTE && special != CrystalSpecial.NONE) .3f else 1f
        with(art) { drawGem(g.boardLeft + i % 8 * g.cell, g.boardTop + i / 8 * g.cell, board.color(i), special, alpha = alpha) }
    }
}

/**
 * The gem under the finger, the chosen gem, or the blast an armed ability would cause. The engine's
 * board is already the final one, so nothing is read from it until the playback has caught up.
 */
internal fun DrawScope.reticle(board: CrystalBoardView, session: CrystalSession, touch: CrystalTouch, art: CrystalArt,
    g: CrystalGeometry, density: Float, strokes: FieldStrokes) {
    val p = art.palette
    val aim = session.aim
    if (aim != CrystalAim.NONE) {
        val tint = if (aim == CrystalAim.SHATTER) p.danger else p.accent
        drawRoundRect(tint, Offset(g.wellLeft, g.wellTop), Size(g.well, g.well), CornerRadius(13 * density), strokes.highlight)
        val cell = touch.aimed
        if (cell < 0 || session.fx.moving) return
        val special = board.special(cell)
        val barred = aim == CrystalAim.TRANSMUTE && special != CrystalSpecial.NONE
        if (!barred) {
            val result = if (aim == CrystalAim.SHATTER) special else session.transmuteTo ?: CrystalFairnessSpec.transmuteDefault(cell)
            var reach = blast(board, cell, result)
            while (reach != 0uL) {
                frame(g, reach.countTrailingZeroBits(), density, tint, .26f)
                reach = reach and (reach - 1uL)
            }
            if (aim == CrystalAim.TRANSMUTE) with(art) {
                drawGem(g.boardLeft + cell % 8 * g.cell, g.boardTop + cell / 8 * g.cell, board.color(cell), result, 1.12f)
            }
        }
        frame(g, cell, density, if (barred) p.faint else tint, 0f, strokes)
        return
    }
    val chosen = touch.selected
    if (chosen >= 0 && !session.fx.moving) {
        // Where a second tap would swap. Outlines only: these gems are being weighed up, not marked.
        if (chosen % 8 > 0) frame(g, chosen - 1, density, p.accent, 0f, strokes, .5f)
        if (chosen % 8 < 7) frame(g, chosen + 1, density, p.accent, 0f, strokes, .5f)
        if (chosen > 7) frame(g, chosen - 8, density, p.accent, 0f, strokes, .5f)
        if (chosen < 56) frame(g, chosen + 8, density, p.accent, 0f, strokes, .5f)
        frame(g, chosen, density, p.accent, .24f, strokes)
        // A hint may lean the very gem that was chosen. It must not stand still on top of itself.
        if (touch.held != chosen && session.fx.hintFrom < 0) with(art) {
            drawGem(g.boardLeft + chosen % 8 * g.cell, g.boardTop + chosen / 8 * g.cell, board.color(chosen), board.special(chosen), 1.08f)
        }
    }
    val held = touch.held
    if (held >= 0 && !session.fx.moving) with(art) {
        drawGem(g.boardLeft + (held % 8 + touch.leanX) * g.cell, g.boardTop + (held / 8 + touch.leanY) * g.cell, board.color(held),
            board.special(held), 1.1f)
    }
}

/** Cells [special] would clear from [cell], itself included. */
internal fun blast(board: CrystalBoardView, cell: Int, special: CrystalSpecial): ULong = (1uL shl cell) or when (special) {
    CrystalSpecial.NONE -> 0uL
    CrystalSpecial.BEAM_H -> BoardBitmask.row(cell / 8)
    CrystalSpecial.BEAM_V -> BoardBitmask.col(cell % 8)
    CrystalSpecial.NOVA -> Grid.box(cell, 1)
    CrystalSpecial.PRISM -> board.plane(board.color(cell))
}

private fun DrawScope.frame(g: CrystalGeometry, cell: Int, density: Float, tint: Color, fill: Float, strokes: FieldStrokes? = null,
    edge: Float = 1f) {
    val inset = density
    val at = Offset(g.boardLeft + cell % 8 * g.cell + inset, g.boardTop + cell / 8 * g.cell + inset)
    val side = Size(g.cell - 2 * inset, g.cell - 2 * inset)
    val corner = CornerRadius(g.cell * .2f)
    if (fill > 0f) drawRoundRect(tint, at, side, corner, alpha = fill)
    if (strokes != null) drawRoundRect(tint, at, side, corner, if (edge < 1f) strokes.well else strokes.purge, edge)
}
