package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.GhostPreview
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.ui.LocalStage
import dev.dyna.nullblock.ui.components.BoardFloor
import dev.dyna.nullblock.ui.components.rememberBoardFloor
import dev.dyna.nullblock.ui.pieceLabel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Board and tray share one input surface, so a piece travels between them without a seam.
 * Each canvas below is its own layer and reads only the state that changes it: pointer
 * motion re-records the lifted piece alone, a new snap target the ghost alone.
 */
@Composable
fun Playfield(session: GameSession, settings: AppSettings, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val density = LocalDensity.current.density
    val drag = remember(session) { DragController() }
    val scope = rememberCoroutineScope()

    BoxWithConstraints(modifier.semantics { contentDescription = describe(session) }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val beside = LocalStage.current.wide
        val geometry = remember(width, height, density, settings.trayLayout, beside) {
            PlayfieldGeometry(width, height, density, settings.trayLayout, beside)
        }
        val art = rememberBlockArt(geometry.cell)
        val inks = remember(geometry) { FxInk(geometry.cell) }
        val strokes = remember(density) { FieldStrokes(density) }
        val floor = rememberBoardFloor()
        val lifted = settings.thumbLift.dp * density
        val layer = Modifier.fillMaxSize().graphicsLayer()
        // The board and all that happens on it take the knock of a clear together. The tray holds still.
        val knocked = Modifier.fillMaxSize().graphicsLayer {
            val size = 1f + session.fx.knock(session.fx.clockMs)
            scaleX = size
            scaleY = size
            rotationZ = session.fx.rock(session.fx.clockMs)
            transformOrigin = TransformOrigin((geometry.wellLeft + geometry.well / 2) / this.size.width,
                (geometry.wellTop + geometry.well / 2) / this.size.height)
        }
        // Read at event time: a layout change mid-drag must not restart the gesture and drop the piece.
        val currentGeometry by rememberUpdatedState(geometry)
        val currentLift by rememberUpdatedState(lifted)
        val juice by rememberUpdatedState(BlockJuice.of(settings.juice, settings.fxIntensity))

        // An interrupted drag is a cancelled drag: tab switch, pause, or a run change. Clearing on the
        // way out is synchronous, so it can never catch a drag that began after the change.
        DisposableEffect(session.active, session.engine) { onDispose { drag.clear() } }
        val trigger = session.fx.trigger
        LaunchedEffect(session.fx, trigger) { session.fx.run(trigger) }
        LaunchedEffect(drag) { drag.sway.animate() }

        Box(Modifier.fillMaxSize().playfieldInput(session, drag, { currentGeometry }, { currentLift }, { juice.sway }, 6 * density) { from, to ->
            // One-shot: pick up in 120 ms, glide home in 170. The spring in the piece rides on top of either.
            scope.launch {
                if (to > from) {
                    juice.pickup?.let { launch { drag.spring(it) } }
                    animate(from, to, animationSpec = tween(120, easing = LinearOutSlowInEasing)) { value, _ -> drag.lift = value }
                } else {
                    val swung = drag.flex
                    animate(from, to, animationSpec = tween((170 * from).toInt().coerceAtLeast(1), easing = FastOutSlowInEasing)) { value, _ ->
                        drag.lift = value
                        drag.flex = if (from > 0f) swung * value / from else 0f
                    }
                    juice.putDown?.let { drag.spring(it) }
                    drag.clear()
                }
            }
        }) {
            Canvas(knocked) {
                session.revision
                session.engine?.let { board(it.board, art, floor, geometry, density, session.fx.seating) }
            }
            Canvas(layer) {
                session.revision
                session.engine?.let { tray(it, session, drag.slot, art, geometry, density, strokes) }
            }
            Canvas(knocked) {
                session.revision
                val game = session.engine ?: return@Canvas
                if (session.targeting == Targeting.PURGE) purgeAim(session, palette, geometry, density, strokes)
                val anchor = drag.anchor
                val piece = drag.piece
                if (anchor >= 0 && piece != null && settings.ghostPreview != GhostPreview.OFF) {
                    ghost(game.board, piece, anchor, settings.ghostPreview, palette, geometry, density, strokes, drag.sway.pulse)
                }
            }
            Canvas(knocked) {
                session.fx.trigger
                val now = session.fx.clockMs
                if (now >= 0f) drawFx(session.fx, now, art, inks, geometry)
            }
            Canvas(layer) {
                val piece = drag.piece
                if (drag.slot >= 0 && piece != null) floating(drag, piece, lifted, art, geometry, density)
            }
            if (settings.ghostPreview == GhostPreview.FULL) GhostCallout(session, drag, geometry, lifted)
            BoardCallout(session.fx.callout, { session.fx.clockMs }, geometry.wellLeft + geometry.well / 2, geometry.boardTop,
                geometry.board, geometry.cell)
        }
    }
}

private fun describe(session: GameSession): String {
    val game = session.engine ?: return "Board loading"
    val pieces = (0..2).mapNotNull { game.piece(it) }.joinToString { pieceLabel(it.def.id) }
    return "Board, ${session.hud.occupancy} of 64 cells filled. Tray: $pieces"
}

private fun Modifier.playfieldInput(session: GameSession, drag: DragController, geometry: () -> PlayfieldGeometry,
    lifted: () -> Float, lean: () -> Float, slop: Float, animate: (Float, Float) -> Job): Modifier = pointerInput(session, drag) {
    var motion: Job? = null
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val at = down.position
        when (session.targeting) {
            Targeting.PURGE -> {
                fun pick(p: Offset) {
                    val cell = geometry().cellAt(p.x, p.y)
                    if (cell >= 0) session.selectPurge(if (session.purgeAxis == Axis.ROW) cell / 8 else cell % 8)
                }
                pick(at)
                down.consume()
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    pick(change.position)
                    change.consume()
                }
            }
            Targeting.ROTATE -> {
                val slot = geometry().slotAt(at.x, at.y)
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUp()) {
                        if (slot >= 0 && geometry().slotAt(change.position.x, change.position.y) == slot) session.rotate(slot)
                        change.consume()
                        break
                    }
                    if (!change.pressed) break
                }
            }
            Targeting.NONE -> {
                val slot = geometry().slotAt(at.x, at.y)
                val piece = if (slot >= 0) session.grab(slot) else null
                val game = session.engine
                if (piece != null && game != null) {
                    down.consume()
                    motion?.cancel()
                    drag.begin(slot, piece, game.board.findAllValidPlacements(piece.def), at.x, at.y, down.type == PointerType.Mouse)
                    motion = animate(0f, 1f)
                    var placed = false
                    try {
                        while (drag.held) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // A system cancel arrives as a release that is already consumed. Never drop on it.
                            if (change.isConsumed && !change.pressed) break
                            if (drag.move(change.position.x, change.position.y, geometry(), lifted(), slop, lean())) session.hover()
                            change.consume()
                            if (!change.pressed) {
                                val anchor = drag.anchor
                                if (anchor >= 0) session.fx.letGo(geometry().columnOf(piece.def, drag.x) - anchor % 8,
                                    geometry().rowOf(piece.def, drag.bottom(piece.def, geometry(), lifted())) - anchor / 8)
                                placed = anchor >= 0 && session.drop(slot, anchor / 8, anchor % 8, drag.switches)
                                break
                            }
                        }
                    } finally {
                        motion?.cancel()
                        if (placed || !drag.held) {
                            drag.clear()
                        } else {
                            drag.release()
                            motion = animate(drag.lift, 0f)
                        }
                    }
                }
            }
        }
    }
}

@Immutable
internal class FieldStrokes(density: Float) {
    val well = Stroke(density)
    val ghost = Stroke(1.75f * density)
    val highlight = Stroke(2 * density)
    val purge = Stroke(2.5f * density)
}

/** Filled cells in [open] are drawn empty, because something else is showing what lies there. */
internal fun DrawScope.board(board: BoardView, art: BlockArt, floor: BoardFloor, g: PlayfieldGeometry, density: Float, open: ULong = 0uL) {
    with(floor) {
        well(g.wellLeft, g.wellTop, g.well, 13 * density)
        lines(g.boardLeft, g.boardTop, 8, g.cell)
    }
    tiles(board, art, floor, g.boardLeft, g.boardTop, open)
}

/** Every cell of [board], filled or not. */
internal fun DrawScope.tiles(board: BoardView, art: BlockArt, floor: BoardFloor, left: Float, top: Float, open: ULong = 0uL) {
    val shown = board.mask.bits and open.inv()
    for (i in 0..63) {
        if ((shown shr i) and 1uL == 0uL) with(floor) { slot(left, top, i % 8, i / 8, art.cell) }
        else with(art) {
            drawTile(left + i % 8 * cell, top + i / 8 * cell, board.colorId(i).toInt(), board.special(i), board.armorHp(i).toInt())
        }
    }
}

private fun DrawScope.tray(game: GameEngine, session: GameSession, airborne: Int, art: BlockArt,
    g: PlayfieldGeometry, density: Float, strokes: FieldStrokes) {
    val p = art.palette
    val rotating = session.targeting == Targeting.ROTATE
    // Only a fresh deal animates the tray, so ordinary clears leave this layer alone.
    val fx = session.fx
    val dealt = fx.dealt
    val thrown = fx.juice.dealMs
    val pop = if (dealt != 0 && session.fx.clockMs >= 0f) (session.fx.clockMs / 210f).coerceIn(0f, 1f) else 1f
    for (slot in 0..2) {
        val left = g.slotLeft(slot)
        val top = g.slotTop(slot)
        val plate = Size(g.slotWidth, g.slotHeight)
        val corner = CornerRadius(12 * density)
        val turnable = rotating && session.rotatable(slot)
        drawRoundRect(p.card, Offset(left, top), plate, corner)
        if (turnable) {
            drawRoundRect(p.accent, Offset(left, top), plate, corner, alpha = .13f)
            drawRoundRect(p.accent, Offset(left, top), plate, corner, strokes.highlight)
        }
        val piece = game.piece(slot) ?: continue
        if (slot == airborne) continue
        val fits = game.board.findAllValidPlacements(piece.def) != 0uL
        val grown = if (dealt and (1 shl slot) != 0) {
            val t = 1 - pop
            1 - t * t * t
        } else 1f
        val s = g.trayCell(piece.def) / art.cell * (.72f + .28f * grown)
        val alpha = when {
            rotating && !turnable -> .2f
            !fits && !rotating -> .42f
            else -> 1f
        } * grown
        if (thrown > 0f && dealt and (1 shl slot) != 0 && fx.clockMs >= 0f) {
            thrown(piece, slot, if (slot == fx.turned) fx.clockMs else fx.clockMs - slot * thrown, slot == fx.turned,
                if (fits) 1f else .42f, art, g)
            continue
        }
        with(art) {
            drawPiece(piece, g.slotCenterX(slot) - piece.def.width * art.cell * s / 2,
                g.slotCenterY(slot) - piece.def.height * art.cell * s / 2, s, alpha)
        }
    }
}

/**
 * A piece on its way to its plate, [age] milliseconds into it: tossed up from below with a spin, a little too far and
 * back. One that was [turned] by the player stays where it is and swings round from how it lay before.
 */
private fun DrawScope.thrown(piece: TrayPiece, slot: Int, age: Float, turned: Boolean, alpha: Float, art: BlockArt, g: PlayfieldGeometry) {
    if (age <= 0f) return
    val t = (age / FxPlaybackController.DEAL_MS).coerceAtMost(1f)
    val there = backOut(t)
    val rest = g.trayCell(piece.def) / art.cell
    val s = rest * if (turned) 1f + .12f * sin(t * PI.toFloat()) else .4f + .6f * there
    withTransform({
        translate(g.slotCenterX(slot), g.slotCenterY(slot) + if (turned) 0f else (1 - there) * g.slotHeight * .95f)
        rotate((1 - there) * if (turned) -90f else if (slot == 2) 26f else -26f, Offset.Zero)
    }) {
        with(art) {
            drawPiece(piece, -piece.def.width * art.cell * s / 2, -piece.def.height * art.cell * s / 2, s,
                if (turned) alpha else alpha * (t * 4).coerceAtMost(1f))
        }
    }
}

/** The landing footprint, plus every line that would clear. Prediction is plain bitboard math. */
internal fun DrawScope.ghost(board: BoardView, piece: TrayPiece, anchor: Int, level: GhostPreview, p: Palette,
    g: PlayfieldGeometry, density: Float, strokes: FieldStrokes, pulse: Float = 0f) {
    val footprint = piece.def.maskAt(anchor)
    val tint = p.blocks[piece.def.colorId.toInt()]
    if (level == GhostPreview.FULL) {
        val lines = BoardBitmask(board.mask.bits or footprint).detectCompletedLines()
        for (n in 0..7) {
            if (lines.rows and (1 shl n) != 0) lineGlow(g.boardLeft, g.boardTop + n * g.cell, g.board, g.cell, tint, density, strokes)
            if (lines.cols and (1 shl n) != 0) lineGlow(g.boardLeft + n * g.cell, g.boardTop, g.cell, g.board, tint, density, strokes)
        }
    }
    // A new place answers with a small jump of the footprint. It is the outline that jumps, never the place.
    val gap = g.cell * (.05f - .11f * pulse * pulse)
    val side = Size(g.cell - 2 * gap, g.cell - 2 * gap)
    val corner = CornerRadius(g.cell * .19f)
    val outline = strokes.ghost
    for (j in 0 until piece.def.cellCount) {
        val i = anchor + piece.def.offset(j)
        val at = Offset(g.boardLeft + i % 8 * g.cell + gap, g.boardTop + i / 8 * g.cell + gap)
        if (level == GhostPreview.FULL) drawRoundRect(tint, at, side, corner, alpha = .5f)
        drawRoundRect(if (level == GhostPreview.FULL) p.text else tint, at, side, corner, outline)
    }
}

private fun DrawScope.lineGlow(x: Float, y: Float, w: Float, h: Float, tint: Color, density: Float, strokes: FieldStrokes) {
    val bleed = 3 * density
    val corner = CornerRadius(9 * density)
    drawRoundRect(tint, Offset(x - bleed, y - bleed), Size(w + 2 * bleed, h + 2 * bleed), corner, alpha = .22f)
    drawRoundRect(tint, Offset(x, y), Size(w, h), corner, alpha = .34f)
    drawRoundRect(tint, Offset(x - density, y - density), Size(w + 2 * density, h + 2 * density), corner, strokes.highlight)
}

private fun DrawScope.purgeAim(session: GameSession, p: Palette, g: PlayfieldGeometry, density: Float, strokes: FieldStrokes) {
    val row = session.purgeAxis == Axis.ROW
    val at = session.purgeIndex * g.cell
    val x = g.boardLeft + if (row) 0f else at
    val y = g.boardTop + if (row) at else 0f
    val size = if (row) Size(g.board, g.cell) else Size(g.cell, g.board)
    // Dim everything that survives, so the target reads at a glance.
    drawRoundRect(p.crust, Offset(g.wellLeft, g.wellTop), if (row) Size(g.well, y - g.wellTop) else Size(x - g.wellLeft, g.well),
        CornerRadius(13 * density), alpha = .5f)
    if (row) drawRoundRect(p.crust, Offset(g.wellLeft, y + g.cell), Size(g.well, g.wellTop + g.well - y - g.cell),
        CornerRadius(13 * density), alpha = .5f)
    else drawRoundRect(p.crust, Offset(x + g.cell, g.wellTop), Size(g.wellLeft + g.well - x - g.cell, g.well),
        CornerRadius(13 * density), alpha = .5f)
    drawRoundRect(p.danger, Offset(x, y), size, CornerRadius(8 * density), alpha = .26f)
    drawRoundRect(p.danger, Offset(x - density, y - density), Size(size.width + 2 * density, size.height + 2 * density),
        CornerRadius(9 * density), strokes.purge)
}

internal fun DrawScope.floating(drag: DragController, piece: TrayPiece, lifted: Float, art: BlockArt,
    g: PlayfieldGeometry, density: Float) {
    val t = drag.lift
    val rest = g.trayCell(piece.def) / art.cell
    val scale = (rest + (1 - rest) * t) * (1 + drag.flex)
    val w = piece.def.width * art.cell
    val h = piece.def.height * art.cell
    val homeX = g.slotCenterX(drag.slot)
    val homeY = g.slotCenterY(drag.slot)
    val centerX = homeX + (drag.x - homeX) * t
    val centerY = homeY + (drag.bottom(piece.def, g, lifted) - h / 2 - homeY) * t
    val left = centerX - w * scale / 2
    val top = centerY - h * scale / 2
    val tilt = drag.sway.tilt * t
    if (tilt != 0f) {
        // It hangs from the hand, so the end near the thumb stays put and the far end lags.
        withTransform({ rotate(tilt, Offset(centerX, centerY + h * scale / 2)) }) { carried(piece, left, top, scale, t, art, density) }
    } else carried(piece, left, top, scale, t, art, density)
}

private fun DrawScope.carried(piece: TrayPiece, left: Float, top: Float, scale: Float, t: Float, art: BlockArt, density: Float) {
    // A flat contact shadow is enough to read as height, and costs one rect per cell.
    val drop = 7 * density * t
    val cell = art.cell * scale
    val shade = Size(cell * .94f, cell * .94f)
    for (j in 0 until piece.def.cellCount) {
        val o = piece.def.offset(j)
        drawRoundRect(art.palette.umbra, Offset(left + o % 8 * cell + drop * .35f, top + o / 8 * cell + drop), shade,
            CornerRadius(cell * .2f), alpha = art.palette.dropAlpha * t)
    }
    with(art) { drawPiece(piece, left, top, scale) }
}

/** Recompose only if the prediction changes, even when the snap target moves. */
@Composable
private fun GhostCallout(session: GameSession, drag: DragController, g: PlayfieldGeometry, lifted: Float) {
    val prediction by remember(session, drag) {
        derivedStateOf(structuralEqualityPolicy()) {
            val anchor = drag.anchor
            val piece = drag.piece
            val game = session.engine
            session.revision
            if (anchor < 0 || piece == null || game == null) null
            else Forecast.of(game, piece, anchor)
        }
    }
    val forecast = prediction ?: return
    val piece = drag.piece ?: return
    val p = LocalPalette.current
    val gap = with(LocalDensity.current) { 10.dp.toPx() }
    Row(
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(placeable.width, placeable.height) {
                // Placement reads the pointer, so following the finger never recomposes.
                val bottom = drag.bottom(piece.def, g, lifted)
                val over = bottom - piece.def.height * g.cell - gap - placeable.height
                val x = (drag.x - placeable.width / 2f).coerceIn(g.wellLeft, g.wellLeft + g.well - placeable.width)
                // A board as tall as the window has nothing over it, so there the words go under the piece.
                val y = if (!g.beside) over.coerceAtLeast(g.wellTop - placeable.height - gap) else if (over < 0) bottom + gap else over
                placeable.place(IntOffset(x.roundToInt(), y.roundToInt()))
            }
        }.background(p.crust, RoundedCornerShape(9.dp)).border(1.dp, p.hairline, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (forecast.perfect) Text("PERFECT!", style = Type.key, color = p.legible(p.warning, p.crust))
        Text(if (forecast.lines == 1) "+1 LINE" else "+${forecast.lines} LINES", style = Type.key, color = p.text)
        if (forecast.streak >= 2) Text("STREAK ×${forecast.streak}", style = Type.key, color = p.legible(p.accent, p.crust))
    }
}

internal data class Forecast(val lines: Int, val streak: Int, val perfect: Boolean) {
    companion object {
        /** Conservative in Flux: whole armour survives one hit, and chain reactions are not promised. */
        fun of(game: GameEngine, piece: TrayPiece, anchor: Int): Forecast? {
            val filled = game.board.mask.bits or piece.def.maskAt(anchor)
            val lines = BoardBitmask(filled).detectCompletedLines()
            if (lines.count == 0) return null
            var left = filled and lines.cells.inv()
            var hit = lines.cells
            while (left == 0uL && hit != 0uL) {
                val i = hit.countTrailingZeroBits()
                hit = hit and (hit - 1uL)
                if (game.board.armorHp(i).toInt() == 2) left = 1uL shl i
            }
            val carried = piece.special == SpecialTileType.ARMOR
            return Forecast(lines.count, game.comboStreak + 1, left == 0uL && !carried)
        }
    }
}
