package dev.dyna.nullblock.ui.stats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.engine.*
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.game.ModeBadge
import dev.dyna.nullblock.ui.game.PieceGlyph
import dev.dyna.nullblock.ui.game.StatGrid
import dev.dyna.nullblock.ui.game.rememberBlockArt
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

internal const val PAGE = 50

@Composable
internal fun RunsView(queries: LabQueries, onOpen: (String) -> Unit) {
    var limit by remember(queries.filter) { mutableIntStateOf(PAGE) }
    // One extra row answers "is there more" without a second query.
    val query = rememberQuery(queries, limit) { queries.runs(limit + 1) }
    val runs = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (runs.isEmpty()) return EmptyLab(queries.filter.narrow)
    val best = remember(runs) { runs.maxOf { it.score } }
    RunList(runs, limit, { limit += PAGE }, query.stale, { it.runId }) { run ->
        RunRow(run.score, run.score == best, run.startedAtMs, { onOpen(run.runId) }, { ModeBadge(run.mode) },
            listOf(Figure("${run.moves}", "moves", 63f), Figure("${run.lines}", "lines", 54f), Figure("×${run.bestStreak}", "streak", 62f),
                Figure(duration(run.activePlayMs), "", 53f))) {
            if (run.lost) PieceGlyph(PieceCatalog[run.deathPieceId], 38.dp, maxCell = .24f,
                modifier = Modifier.semantics { contentDescription = "Ended by ${pieceLabel(run.deathPieceId)}" })
            else EndMark(run.ending)
        }
    }
}

/** Only a full board has a killer. Runs from before v2.0.0 carry no reason and always ended that way. */
private val RunSummaryItem.lost get() = mode != GameMode.ZEN && (deathReason ?: DeathReason.NO_SPACE) == DeathReason.NO_SPACE
private val RunSummaryItem.ending get() = when {
    deathReason == DeathReason.TIME_UP -> "Time's up"
    mode == GameMode.ZEN -> "Zen complete"
    deathReason == DeathReason.FORFEIT -> "Ended early"
    else -> "Run over"
}

@Composable
internal fun <T> RunList(runs: List<T>, limit: Int, onMore: () -> Unit, stale: Boolean, key: (T) -> String,
    row: @Composable (T) -> Unit) {
    LazyColumn(Modifier.fillMaxSize().alpha(if (stale) .55f else 1f),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(runs.subList(0, minOf(limit, runs.size)), key = key) { row(it) }
        if (runs.size > limit) item {
            KeyButton("SHOW $PAGE MORE", onMore, Modifier.fillMaxWidth())
        }
    }
}

/** One number of a run row. [width] is its share of the row: room for the longest value it is likely to hold. */
@Immutable
internal class Figure(val value: String, val unit: String, val width: Float)

@Composable
internal fun RunRow(score: Long, top: Boolean, startedAtMs: Long, onOpen: () -> Unit, badge: @Composable () -> Unit,
    figures: List<Figure>, tail: (@Composable () -> Unit)? = null, ending: @Composable () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.card)
            .border(1.dp, p.hairline.copy(alpha = .7f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "Open run", onClick = onOpen).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(grouped(score), style = Type.title, color = if (top) p.warning else p.text)
                badge()
                Text(whenPlayed(startedAtMs), style = Type.label, color = p.subtext, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            // Weighted columns line the same figure up from row to row.
            Row(Modifier.fillMaxWidth().padding(top = 7.dp), Arrangement.spacedBy(4.dp)) {
                for (figure in figures) {
                    Row(Modifier.weight(figure.width), Arrangement.spacedBy(3.dp)) {
                        Text(figure.value, style = Type.strong, color = p.text, maxLines = 1, modifier = Modifier.alignByBaseline())
                        Text(figure.unit, style = Type.label, color = p.subtext, maxLines = 1, modifier = Modifier.alignByBaseline())
                    }
                }
                if (tail != null) tail()
            }
        }
        // Endings differ in size. One slot for all of them keeps the figures in line.
        Box(Modifier.width(54.dp), Alignment.Center) { ending() }
    }
}

/** How a run ended when no piece is to blame: two short words in the space a killer would take. */
@Composable
internal fun EndMark(ending: String) {
    val p = LocalPalette.current
    Box(Modifier.width(54.dp).height(38.dp).background(p.well, RoundedCornerShape(9.dp)), Alignment.Center) {
        Text(ending.replace(' ', '\n'), style = Type.tiny, color = p.subtext, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun RunPostMortemScreen(id: String, telemetry: TelemetryRepository, onBack: () -> Unit, onReplay: (RunSummaryItem) -> Unit,
    onNotice: (String) -> Unit, modifier: Modifier = Modifier) {
    val query = rememberQuery(id) { telemetry.postMortem(id) }
    val run = query.value?.summary
    PostMortemPage(run?.startedAtMs, !query.stale, onBack, { if (run != null) onReplay(run) }, modifier,
        { if (run != null) ModeBadge(run.mode, run.dailyDate?.let { " " + it.short() }.orEmpty()) }) {
        query.value?.let { PostMortem(it, onNotice) }
    }
}

/** The frame around either game's analysis. [startedAtMs] is null until the run is loaded. */
@Composable
internal fun PostMortemPage(startedAtMs: Long?, settled: Boolean, onBack: () -> Unit, onReplay: () -> Unit, modifier: Modifier,
    badge: @Composable () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize().padding(top = 8.dp)) {
        Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            IconKey(Glyph.BACK, "Back to runs", onBack)
            Column(Modifier.weight(1f)) {
                Text("Run post-mortem", style = Type.title, color = p.text)
                if (startedAtMs != null) Text(whenPlayed(startedAtMs), style = Type.label, color = p.subtext)
            }
            badge()
        }
        if (startedAtMs != null) {
            Box(Modifier.weight(1f)) { content() }
            // Pinned, so a rematch is one tap away from anywhere in the analysis.
            KeyButton("REPLAY SEED", onReplay, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                KeyTone.PRIMARY, icon = Glyph.RESTART)
        } else if (settled) Text("This run is no longer in the database.", style = Type.body, color = p.subtext,
            modifier = Modifier.padding(20.dp))
    }
}

@Composable
private fun PostMortem(post: RunPostMortem, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val run = post.summary
    val think = remember(post) { if (post.moves.isEmpty()) 0.0 else post.moves.sumOf { it.timing.thinkMs }.toDouble() / post.moves.size }
    LabScroll(stale = false) {
        Panel {
            val board = post.finalState.board
            val left = post.finalState.tray.filterNotNull()
            val stuck = run.lost && left.all { board.findAllValidPlacements(it.def) == 0uL }
            BoxWithConstraints {
                val side = minOf(maxWidth * .6f, 260.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    DeathBoard(board, side)
                    Column(Modifier.weight(1f).heightIn(min = side), Arrangement.SpaceBetween) {
                        Column {
                            Text(grouped(run.score), style = Type.hero, color = p.text, maxLines = 1)
                            Text("final score", style = Type.label, color = p.subtext)
                        }
                        Column {
                            Text("${board.mask.bits.countOneBits()}/64", style = Type.stat, color = p.text)
                            Text("cells filled", style = Type.label, color = p.subtext)
                        }
                        Column {
                            Text(if (run.lost) pieceLabel(run.deathPieceId) else run.ending, style = Type.strong, color = p.text,
                                maxLines = 2)
                            Text(if (run.lost) "ended the run" else if (run.mode != GameMode.ZEN) "no piece to blame"
                                else if (run.zenReliefs == 1) "after 1 relief" else "after ${run.zenReliefs} reliefs",
                                style = Type.label, color = p.subtext)
                        }
                    }
                }
            }
            Text(if (!stuck) "Left in the tray" else if (left.size == 1) "Last piece, with nowhere to go" else "None of these fit",
                style = Type.label, color = p.subtext, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for (slot in 0..2) {
                    val piece = post.finalState.tray[slot]
                    Box(Modifier.weight(1f).height(56.dp).background(p.well, RoundedCornerShape(11.dp)).border(1.dp,
                        if (piece != null && stuck) p.danger.copy(alpha = .45f) else p.hairline.copy(alpha = .5f),
                        RoundedCornerShape(11.dp)), Alignment.Center) {
                        if (piece != null) PieceGlyph(piece, 46.dp, maxCell = .22f)
                    }
                }
            }
        }
        if (post.moves.isNotEmpty()) Panel {
            var picked by remember(post) { mutableIntStateOf(-1) }
            val move = post.moves.getOrNull(picked)
            Heading("Move by move", trailing = if (move == null) "Tap a move" else "Move ${move.index}: " +
                "${pieceLabel(move.pieceId)}, +${move.points}")
            Legend("Board filled" to { LineKey(p.data) }, "Line clear" to { DotKey(p.accent, 6.dp) })
            val pick = { i: Int -> picked = if (picked == i) -1 else i }
            val occupancy = remember(post) { post.moves.map { it.metrics.occupancyRatio * 100 } }
            val clears = remember(post) { post.moves.indices.filter { post.moves[it].lines.count > 0 } }
            val timings = remember(post) { post.moves.map { it.timing.thinkMs / 1000.0 } }
            MoveSeries(occupancy, "%", p.data, bars = false, picked, pick,
                Modifier.height(92.dp).semantics { contentDescription = "Board occupancy after each move" }, ceiling = 100.0, axis = false,
                marks = clears)
            Text("Think time" + if (move == null) "" else ": " + seconds(move.timing.thinkMs.toDouble()), style = Type.label,
                color = p.subtext, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
            MoveSeries(timings, "s", p.subtext, bars = true, picked, pick,
                Modifier.height(92.dp).semantics { contentDescription = "Think time for each move" })
        }
        Panel {
            StatGrid(stats = listOf("Moves" to "${run.moves}", "Lines" to "${run.lines}", "Peak streak" to "×${run.bestStreak}",
                "Avg think" to seconds(think), "Missed clears" to "${post.moves.count { it.metrics.missedClear }}",
                "Active time" to duration(run.activePlayMs), "Perfect clears" to "${run.perfectClears}",
                "Target changes" to "${post.moves.sumOf { it.timing.hesitationSwitches }}",
                "Abilities used" to "${post.finalState.totals.abilities}"))
            SeedChip(run.seedCode, { onNotice("Seed copied") }, Modifier.fillMaxWidth().padding(top = 14.dp))
        }
    }
}

@Composable
internal fun DeathBoard(board: BoardView, side: Dp) {
    val p = LocalPalette.current
    val px = with(LocalDensity.current) { side.toPx() }
    val frame = with(LocalDensity.current) { 4.dp.toPx() }
    val art = rememberBlockArt((px - 2 * frame) / 8)
    Canvas(Modifier.size(side).semantics { contentDescription = "Final board" }) {
        drawRoundRect(p.well, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        val gap = art.cell * .05f
        for (i in 0..63) {
            val x = frame + i % 8 * art.cell
            val y = frame + i / 8 * art.cell
            if ((board.mask.bits shr i) and 1uL != 0uL) {
                with(art) { drawTile(x, y, board.colorId(i).toInt(), board.special(i), board.armorHp(i).toInt()) }
            } else drawRoundRect(p.cell, Offset(x + gap, y + gap), Size(art.cell - 2 * gap, art.cell - 2 * gap), CornerRadius(art.cell * .17f))
        }
    }
}
