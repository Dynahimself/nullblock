package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

@Composable
internal fun BoardView(telemetry: TelemetryRepository, filter: StatsFilter) {
    val query = rememberQuery(filter) { telemetry.heatmap(filter) to telemetry.depthCurve(filter) }
    val (map, depth) = query.value ?: return if (query.failed) EmptyLab(filter, true) else Unit
    val total = map.cells.sumOf { it.toLong() }
    if (total == 0L) return EmptyLab(filter)
    val p = LocalPalette.current
    LabScroll(query.stale) {
        Panel {
            var selected by remember(map) { mutableIntStateOf(map.cells.indices.maxBy { map.cells[it] }) }
            Heading("Where blocks land", trailing = "Tap a cell")
            BoxWithConstraints(Modifier.padding(top = 10.dp)) {
                val side = minOf(maxWidth * .61f, 300.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Heatmap(map.cells, selected, { selected = it }, side)
                    Column(Modifier.weight(1f).height(side)) {
                        Text("Row ${selected / 8 + 1}", style = Type.strong, color = p.text)
                        Text("Column ${selected % 8 + 1}", style = Type.strong, color = p.text)
                        Text(grouped(map.cells[selected].toLong()), style = Type.stat, color = p.text,
                            modifier = Modifier.padding(top = 12.dp))
                        Text("blocks", style = Type.label, color = p.subtext)
                        Text(decimal(map.cells[selected] * 100.0 / total, 2) + "%", style = Type.stat, color = p.text,
                            modifier = Modifier.padding(top = 8.dp))
                        Text("of all", style = Type.label, color = p.subtext)
                        Spacer(Modifier.weight(1f))
                        HeatLegend(map.cells.min(), map.cells.max())
                    }
                }
            }
        }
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
