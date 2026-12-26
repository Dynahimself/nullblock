package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.GhostPreview
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.ui.pieceLabel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
        val geometry = remember(width, height, density, settings.trayLayout) {
            PlayfieldGeometry(width, height, density, settings.trayLayout)
        }
        val art = rememberBlockArt(geometry.cell)
        val inks = remember(geometry) { FxInk(geometry.cell) }
        val strokes = remember(density) { FieldStrokes(density) }
        val lifted = settings.thumbLift.dp * density
        val layer = Modifier.fillMaxSize().graphicsLayer()
        // Read at event time: a layout change mid-drag must not restart the gesture and drop the piece.
        val currentGeometry by rememberUpdatedState(geometry)
        val currentLift by rememberUpdatedState(lifted)

        // An interrupted drag is a cancelled drag: tab switch, pause, or a run change. Clearing on the
        // way out is synchronous, so it can never catch a drag that began after the change.
        DisposableEffect(session.active, session.engine) { onDispose { drag.clear() } }
        val trigger = session.fx.trigger
        LaunchedEffect(session.fx, trigger) { session.fx.run(trigger) }

        Box(Modifier.fillMaxSize().playfieldInput(session, drag, { currentGeometry }, { currentLift }, 6 * density) { from, to ->
            // One-shot: pick up in 120 ms, glide home in 170.
            scope.launch {
                animate(from, to, animationSpec = if (to > from) tween(120, easing = LinearOutSlowInEasing)
                    else tween((170 * from).toInt().coerceAtLeast(1), easing = FastOutSlowInEasing)) { value, _ -> drag.lift = value }
                if (to == 0f) drag.clear()
            }
        }) {
            Canvas(layer) {
                session.revision
                session.engine?.let { board(it.board, art, geometry, density, strokes) }
            }
            Canvas(layer) {
                session.revision
                session.engine?.let { tray(it, session, drag.slot, art, geometry, density, strokes) }
            }
            Canvas(layer) {
                session.revision
                val game = session.engine ?: return@Canvas
                if (session.targeting == Targeting.PURGE) purgeAim(session, palette, geometry, density, strokes)
                val anchor = drag.anchor
                val piece = drag.piece
                if (anchor >= 0 && piece != null && settings.ghostPreview != GhostPreview.OFF) {
                    ghost(game.board, piece, anchor, settings.ghostPreview, palette, geometry, density, strokes)
                }
            }
            Canvas(layer) {
                session.fx.trigger
                val now = session.fx.clockMs
                if (now >= 0f) drawFx(session.fx, now, art, inks, geometry)
            }
            Canvas(layer) {
                val piece = drag.piece
                if (drag.slot >= 0 && piece != null) floating(drag, piece, lifted, art, geometry, density)
            }
            if (settings.ghostPreview == GhostPreview.FULL) GhostCallout(session, drag, geometry, lifted)
            ClearCallout(session.fx, geometry)
        }
    }
}

private fun describe(session: GameSession): String {
    val game = session.engine ?: return "Board loading"
    val pieces = (0..2).mapNotNull { game.piece(it) }.joinToString { pieceLabel(it.def.id) }
    return "Board, ${session.hud.occupancy} of 64 cells filled. Tray: $pieces"
}

private fun Modifier.playfieldInput(session: GameSession, drag: DragController, geometry: () -> PlayfieldGeometry,
    lifted: () -> Float, slop: Float, animate: (Float, Float) -> Job): Modifier = pointerInput(session, drag) {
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
                    drag.begin(slot, piece, game.board.findAllValidPlacements(piece.def), at.x, at.y)
                    motion = animate(0f, 1f)
                    var placed = false
                    try {
                        while (drag.held) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // A system cancel arrives as a release that is already consumed. Never drop on it.
                            if (change.isConsumed && !change.pressed) break
                            if (drag.move(change.position.x, change.position.y, geometry(), lifted(), slop)) session.hover()
                            change.consume()
                            if (!change.pressed) {
                                val anchor = drag.anchor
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

private fun DrawScope.board(board: BoardView, art: BlockArt, g: PlayfieldGeometry, density: Float, strokes: FieldStrokes) {
    val p = art.palette
    val corner = CornerRadius(13 * density)
    drawRoundRect(p.well, Offset(g.wellLeft, g.wellTop), Size(g.well, g.well), corner)
    drawRoundRect(p.hairline, Offset(g.wellLeft, g.wellTop), Size(g.well, g.well), corner, strokes.well)
    val gap = g.cell * .045f
    val hollow = Size(g.cell - 2 * gap, g.cell - 2 * gap)
    val hollowCorner = CornerRadius(g.cell * .17f)
    val outline = if (p.patternCues) strokes.well else null
    for (i in 0..63) {
        val x = g.boardLeft + i % 8 * g.cell
        val y = g.boardTop + i / 8 * g.cell
        if ((board.mask.bits shr i) and 1uL == 0uL) {
            drawRoundRect(p.cell, Offset(x + gap, y + gap), hollow, hollowCorner)
            if (outline != null) drawRoundRect(p.surface, Offset(x + gap, y + gap), hollow, hollowCorner, outline)
        } else {
            with(art) { drawTile(x, y, board.colorId(i).toInt(), board.special(i), board.armorHp(i).toInt()) }
        }
    }
}

private fun DrawScope.tray(game: GameEngine, session: GameSession, airborne: Int, art: BlockArt,
    g: PlayfieldGeometry, density: Float, strokes: FieldStrokes) {
    val p = art.palette
    val rotating = session.targeting == Targeting.ROTATE
    // Only a fresh deal animates the tray, so ordinary clears leave this layer alone.
    val dealt = session.fx.dealt
    val pop = if (dealt != 0 && session.fx.clockMs >= 0f) (session.fx.clockMs / 210f).coerceIn(0f, 1f) else 1f
    for (slot in 0..2) {
        val left = g.slotLeft(slot)
        val plate = Size(g.slotWidth, g.trayHeight)
        val corner = CornerRadius(12 * density)
        val turnable = rotating && session.rotatable(slot)
        drawRoundRect(p.card, Offset(left, g.trayTop), plate, corner)
        if (turnable) {
            drawRoundRect(p.accent, Offset(left, g.trayTop), plate, corner, alpha = .13f)
            drawRoundRect(p.accent, Offset(left, g.trayTop), plate, corner, strokes.highlight)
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
        with(art) {
            drawPiece(piece, g.slotCenterX(slot) - piece.def.width * art.cell * s / 2,
                g.slotCenterY - piece.def.height * art.cell * s / 2, s, alpha)
        }
    }
}

/** The landing footprint, plus every line that would clear. Prediction is plain bitboard math. */
internal fun DrawScope.ghost(board: BoardView, piece: TrayPiece, anchor: Int, level: GhostPreview, p: Palette,
    g: PlayfieldGeometry, density: Float, strokes: FieldStrokes) {
    val footprint = piece.def.maskAt(anchor)
    val tint = p.blocks[piece.def.colorId.toInt()]
    if (level == GhostPreview.FULL) {
        val lines = BoardBitmask(board.mask.bits or footprint).detectCompletedLines()
        for (n in 0..7) {
            if (lines.rows and (1 shl n) != 0) lineGlow(g.boardLeft, g.boardTop + n * g.cell, g.board, g.cell, tint, density, strokes)
            if (lines.cols and (1 shl n) != 0) lineGlow(g.boardLeft + n * g.cell, g.boardTop, g.cell, g.board, tint, density, strokes)
        }
    }
    val gap = g.cell * .05f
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
    val scale = rest + (1 - rest) * t
    val w = piece.def.width * art.cell
    val h = piece.def.height * art.cell
    val homeX = g.slotCenterX(drag.slot)
    val homeY = g.slotCenterY
    val centerX = homeX + (drag.x - homeX) * t
    val centerY = homeY + (drag.y - lifted - h / 2 - homeY) * t
    val left = centerX - w * scale / 2
    val top = centerY - h * scale / 2
    // A flat contact shadow is enough to read as height, and costs one rect per cell.
    val drop = 7 * density * t
    val cell = art.cell * scale
    val shade = Size(cell * .94f, cell * .94f)
    for (j in 0 until piece.def.cellCount) {
        val o = piece.def.offset(j)
        drawRoundRect(Color.Black, Offset(left + o % 8 * cell + drop * .35f, top + o / 8 * cell + drop), shade,
            CornerRadius(cell * .2f), alpha = .34f * t)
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
                val top = drag.y - lifted - piece.def.height * g.cell - gap - placeable.height
                val x = (drag.x - placeable.width / 2f).coerceIn(g.wellLeft, g.wellLeft + g.well - placeable.width)
                placeable.place(IntOffset(x.roundToInt(), top.coerceAtLeast(g.wellTop - placeable.height - gap).roundToInt()))
            }
        }.background(p.crust, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (forecast.perfect) Text("PERFECT!", style = Type.key, color = p.warning)
        Text(if (forecast.lines == 1) "+1 LINE" else "+${forecast.lines} LINES", style = Type.key, color = p.text)
        if (forecast.streak >= 2) Text("STREAK ×${forecast.streak}", style = Type.key, color = p.accent)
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

/** The result, called out over the board while the effect plays. Never takes input. */
@Composable
private fun ClearCallout(fx: FxPlaybackController, g: PlayfieldGeometry) {
    val callout = fx.callout ?: return
    val p = LocalPalette.current
    Column(
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(placeable.width, placeable.height) {
                val y = g.boardTop + (callout.row * g.cell - placeable.height / 2f)
                    .coerceIn(g.cell * .3f, g.board - placeable.height - g.cell * .3f)
                placeable.placeWithLayer(((g.wellLeft * 2 + g.well - placeable.width) / 2).roundToInt(), y.roundToInt()) {
                    val now = fx.clockMs.coerceAtLeast(0f)
                    val grow = (now / 70f).coerceAtMost(1f)
                    val out = ((now - 400f) / 150f).coerceIn(0f, 1f)
                    alpha = grow * (1 - out)
                    val s = if (grow < 1f) .7f + .38f * grow else 1.08f - .08f * ((now - 70f) / 90f).coerceIn(0f, 1f)
                    scaleX = s
                    scaleY = s
                    translationY = -out * 14.dp.toPx()
                }
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        OutlinedText(callout.title, if (callout.big) Type.score else Type.hero,
            if (callout.title.startsWith("PERFECT")) p.warning else p.text)
        if (callout.detail.isNotEmpty()) OutlinedText(callout.detail, Type.title, p.accent)
    }
}

/** Lettering with a solid dark rim. It stays readable over any mix of tiles. */
@Composable
private fun OutlinedText(text: String, style: TextStyle, color: Color) {
    val rim = with(LocalDensity.current) { Stroke(7.dp.toPx(), join = StrokeJoin.Round) }
    Box(contentAlignment = Alignment.Center) {
        Text(text, style = style.copy(drawStyle = rim), color = LocalPalette.current.crust, textAlign = TextAlign.Center,
            modifier = Modifier.clearAndSetSemantics { })
        Text(text, style = style, color = color, textAlign = TextAlign.Center)
    }
}
