package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.CrystalBoardView
import dev.dyna.nullblock.crystal.CrystalMode
import dev.dyna.nullblock.data.CrystalTelemetryRepository
import dev.dyna.nullblock.telemetry.CrystalPostMortem
import dev.dyna.nullblock.telemetry.CrystalRunSummary
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.crystal.CrystalModeBadge
import dev.dyna.nullblock.ui.crystal.headline
import dev.dyna.nullblock.ui.crystal.label
import dev.dyna.nullblock.ui.crystal.rememberCrystalArt
import dev.dyna.nullblock.ui.crystal.slots
import dev.dyna.nullblock.ui.game.StatGrid
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

@Composable
internal fun CrystalRunsView(queries: CrystalLabQueries, onOpen: (String) -> Unit) {
    var limit by remember(queries.filter) { mutableIntStateOf(PAGE) }
    val query = rememberQuery(queries, limit) { queries.runs(limit + 1) }
    val runs = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (runs.isEmpty()) return EmptyLab(queries.filter.narrow)
    val best = remember(runs) { runs.maxOf { it.score } }
    RunList(runs, limit, { limit += PAGE }, query.stale, { it.runId }) { run ->
        RunRow(run.score, run.score == best, run.startedAtMs, { onOpen(run.runId) }, { CrystalModeBadge(run.mode) },
            listOf(Figure("${run.moves}", "swaps", 58f), Figure(grouped(run.crystals.toLong()), "gems", 66f), Figure("${run.maxDepth}×", "chain", 55f),
                Figure(duration(run.activePlayMs), "", 53f))) { EndMark(run.endReason.headline(run.mode)) }
    }
}

@Composable
fun CrystalPostMortemScreen(id: String, telemetry: CrystalTelemetryRepository, onBack: () -> Unit,
    onReplay: (CrystalRunSummary) -> Unit, onNotice: (String) -> Unit, modifier: Modifier = Modifier) {
    val query = rememberQuery(id) { telemetry.postMortem(id) }
    val run = query.value?.summary
    PostMortemPage(run?.startedAtMs, !query.stale, onBack, { if (run != null) onReplay(run) }, modifier,
        { if (run != null) CrystalModeBadge(run.mode, run.dailyDate?.let { " " + it.short() }.orEmpty()) }) {
        query.value?.let { CrystalPostMortem(it, onNotice) }
    }
}

@Composable
private fun CrystalPostMortem(post: CrystalPostMortem, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val run = post.summary
    val moves = post.moves
    val totals = post.finalState.totals
    LabScroll(stale = false) {
        Panel(padding = 12.dp) {
            BoxWithConstraints {
                val side = minOf(maxWidth * .6f, 260.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    FinalCrystals(post.finalState.board, side)
                    Column(Modifier.weight(1f).heightIn(min = side), Arrangement.SpaceBetween) {
                        Column {
                            Text(grouped(run.score), style = if (run.score < 100_000) Type.hero else Type.title, color = p.text, maxLines = 1)
                            Text("final score", style = Type.label, color = p.subtext)
                        }
                        Column {
                            Text("${run.maxDepth}×", style = Type.stat, color = p.text)
                            Text("peak chain", style = Type.label, color = p.subtext)
                        }
                        Column {
                            Text(run.endReason.headline(run.mode), style = Type.strong, color = p.text)
                            Text(run.mode.moveBudget?.let { "${run.moves} of $it swaps" } ?: "${run.moves} swaps",
                                style = Type.label, color = p.subtext)
                        }
                    }
                }
            }
        }
        if (moves.isNotEmpty()) Panel(padding = 12.dp) {
            var picked by remember(post) { mutableIntStateOf(-1) }
            val move = moves.getOrNull(picked)
            val pick = { i: Int -> picked = if (picked == i) -1 else i }
            Heading("Swap by swap", trailing = if (move == null) "Tap a swap" else
                "Swap ${move.index}: ${move.leadColor.label}, +${grouped(move.points)}")
            val points = remember(post) { moves.map { it.points.toDouble() } }
            val depths = remember(post) { moves.map { it.metrics.cascadeDepth.toDouble() } }
            val timings = remember(post) { moves.map { it.timing.thinkMs / 1000.0 } }
            val crafts = remember(post) { moves.indices.filter { moves[it].metrics.specialsCreatedCount > 0 } }
            Legend("Points" to { LineKey(p.data) }, "Special crafted" to { DotKey(p.accent, 6.dp) })
            MoveSeries(points, "", p.data, bars = false, picked, pick,
                Modifier.height(74.dp).semantics { contentDescription = "Points for each swap" }, axis = false, marks = crafts)
            SeriesTitle("Chain length", move?.let { "${it.metrics.cascadeDepth}×" })
            MoveSeries(depths, "×", p.accent, bars = true, picked, pick,
                Modifier.height(62.dp).semantics { contentDescription = "Chain length for each swap" }, axis = false, whole = true)
            SeriesTitle("Think time", move?.let { seconds(it.timing.thinkMs.toDouble()) })
            MoveSeries(timings, "s", p.subtext, bars = true, picked, pick,
                Modifier.height(74.dp).semantics { contentDescription = "Think time for each swap" })
        }
        Panel(padding = 12.dp) {
            StatGrid(stats = listOfNotNull("Crystals" to grouped(run.crystals.toLong()), "Specials" to "${run.specialsCrafted}",
                "Mega combos" to "${run.megaCombos}",
                "Avg think" to seconds(if (moves.isEmpty()) 0.0 else moves.sumOf { it.timing.thinkMs }.toDouble() / moves.size),
                "Missed crafts" to "${moves.count { it.metrics.missedSpecialCraft }}", "Active time" to duration(run.activePlayMs),
                "Set off" to "${totals.triggered}", "Shuffles" to "${totals.shuffles}",
                if (run.mode == CrystalMode.ARCANE) "Abilities used" to "${totals.abilities}"
                else "Changes of mind" to "${moves.sumOf { it.timing.hesitationSwitches }}"), rowGap = 9)
            SeedChip(run.seedCode, { onNotice("Seed copied") }, Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
private fun SeriesTitle(name: String, value: String?) = Text(if (value == null) name else "$name: $value", style = Type.label,
    color = LocalPalette.current.subtext, modifier = Modifier.padding(top = 5.dp, bottom = 1.dp))

/** The board a run ended on, in miniature. */
@Composable
internal fun FinalCrystals(board: CrystalBoardView, side: Dp) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val frame = with(density) { 4.dp.toPx() }
    val art = rememberCrystalArt((with(density) { side.toPx() } - 2 * frame) / 8)
    Canvas(Modifier.size(side).semantics { contentDescription = "Final board" }) {
        drawRoundRect(p.well, size = size, cornerRadius = CornerRadius(10.dp.toPx()))
        slots(p, frame, frame, art.cell)
        for (i in 0..63) with(art) { drawGem(frame + i % 8 * cell, frame + i / 8 * cell, board.color(i), board.special(i)) }
    }
}
