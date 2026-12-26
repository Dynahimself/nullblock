package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

@Composable
internal fun BoardView(queries: LabQueries) {
    val query = rememberQuery(queries) { queries.board() }
    val (map, depth) = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (map.cells.all { it == 0 }) return EmptyLab(queries.filter.narrow)
    val p = LocalPalette.current
    LabScroll(query.stale) {
        HeatPanel("Where blocks land", map.cells, "blocks")
        Panel {
            val rows = map.rowClears.sum()
            val cols = map.colClears.sum()
            val all = (rows + cols).coerceAtLeast(1)
            Heading("Rows or columns", trailing = "${grouped((rows + cols).toLong())} lines cleared")
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
                val ceiling = maxOf(map.rowClears.max(), map.colClears.max())
                for ((name, counts, share) in listOf(Triple("Rows", map.rowClears, rows), Triple("Columns", map.colClears, cols))) {
                    Column(Modifier.weight(1f)) {
                        val tint = if (name == "Rows") p.data else p.accent
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DotKey(tint)
                            Text(name, style = Type.label, color = p.subtext, modifier = Modifier.padding(start = 6.dp).weight(1f))
                            Text(percent(share * 100.0 / all), style = Type.stat, color = p.text)
                        }
                        ClearBars(counts, name.take(1), ceiling, tint, Modifier.padding(top = 4.dp).height(58.dp))
                    }
                }
            }
        }
        Panel {
            val bins = depth.map { "${it.first}–${it.last}" }
            Heading("How the board fills up", trailing = "Average by move number")
            // Side by side over the same bins: two scales, so two charts, but one glance.
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Cells filled", style = Type.label, color = p.subtext)
                    BinLine(depth.map { it.avgOccupancy * 100 / 64 }, bins, "%", 0, p.data, Modifier.height(96.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Isolated holes", style = Type.label, color = p.subtext)
                    BinLine(depth.map { it.avgHoles }, bins, "", 1, p.accent, Modifier.height(96.dp))
                }
            }
        }
    }
}

/** An 8×8 heatmap with one cell read out beside it. [controls] sit between the title and the map. */
@Composable
internal fun HeatPanel(title: String, cells: IntArray, noun: String, controls: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Panel {
        var picked by remember { mutableIntStateOf(-1) }
        // Until a cell is tapped, the busiest one speaks for the board.
        val selected = if (picked >= 0) picked else cells.indices.maxBy { cells[it] }
        val total = cells.sumOf { it.toLong() }.coerceAtLeast(1)
        Heading(title, trailing = "Tap a cell")
        controls()
        BoxWithConstraints(Modifier.padding(top = 10.dp)) {
            val side = minOf(maxWidth * .61f, 300.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Heatmap(cells, selected, { picked = it }, side, "$title, busiest cell ${cells.max()} $noun")
                Column(Modifier.weight(1f).height(side)) {
                    Text("Row ${selected / 8 + 1}", style = Type.strong, color = p.text)
                    Text("Column ${selected % 8 + 1}", style = Type.strong, color = p.text)
                    Text(grouped(cells[selected].toLong()), style = Type.stat, color = p.text, modifier = Modifier.padding(top = 12.dp))
                    Text(noun, style = Type.label, color = p.subtext)
                    Text(decimal(cells[selected] * 100.0 / total, 2) + "%", style = Type.stat, color = p.text,
                        modifier = Modifier.padding(top = 8.dp))
                    Text("of all", style = Type.label, color = p.subtext)
                    Spacer(Modifier.weight(1f))
                    HeatLegend(cells.min(), cells.max())
                }
            }
        }
    }
}
