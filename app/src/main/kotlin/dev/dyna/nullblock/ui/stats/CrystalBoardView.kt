package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.CrystalColor
import dev.dyna.nullblock.crystal.CrystalSpecial
import dev.dyna.nullblock.telemetry.CrystalOverview
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.crystal.CrystalGlyph
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

private enum class CellMetric { SWAPS, CLEARS }

@Composable
internal fun CrystalBoardView(queries: CrystalLabQueries) {
    val query = rememberQuery(queries) { queries.board() }
    val (stats, map) = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (stats.moves == 0L) return EmptyLab(queries.filter.narrow)
    var metric by remember { mutableStateOf(CellMetric.SWAPS) }
    LabScroll(query.stale) {
        HeatPanel(if (metric == CellMetric.SWAPS) "Where you swap" else "Where crystals clear",
            if (metric == CellMetric.SWAPS) map.swaps else map.clears, metric.name.lowercase()) {
            Segmented(CellMetric.entries, metric, { metric = it }, Modifier.fillMaxWidth().padding(top = 8.dp), height = 34.dp) { it.name }
        }
        BoardHealth(stats)
    }
}

@Composable
private fun BoardHealth(s: CrystalOverview) {
    val p = LocalPalette.current
    val crafted = s.beams + s.novas + s.prisms
    Panel {
        Heading("Board health")
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            for ((value, name) in listOf(decimal(s.avgValidSwaps) to "swaps open after a move", grouped(s.shuffles) to
                if (s.shuffles == 1L) "shuffle, no swap left" else "shuffles, no swap left")) {
                Column(Modifier.weight(1f)) {
                    Text(value, style = Type.hero, color = p.text, maxLines = 1)
                    Text(name, style = Type.label, color = p.subtext)
                }
            }
        }
        Heading("Specials crafted", Modifier.padding(top = 14.dp, bottom = 6.dp), trailing = "${grouped(crafted)} in all")
        val most = maxOf(s.beams, s.novas, s.prisms, 1)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CraftBar("Beams", s.beams, most, CrystalColor.SAPPHIRE, CrystalSpecial.BEAM_H)
            CraftBar("Novas", s.novas, most, CrystalColor.AMBER, CrystalSpecial.NOVA)
            CraftBar("Prisms", s.prisms, most, CrystalColor.AMETHYST, CrystalSpecial.PRISM)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).background(p.surface.copy(alpha = .55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Specials set off", style = Type.strong, color = p.text, modifier = Modifier.weight(1f))
            Text(grouped(s.triggered), style = Type.stat, color = p.text)
            if (crafted > 0) Text(" / ${grouped(crafted)} crafted", style = Type.label, color = p.subtext)
        }
    }
}

@Composable
private fun CraftBar(name: String, count: Long, most: Long, color: CrystalColor, special: CrystalSpecial) {
    val p = LocalPalette.current
    Row(Modifier.height(32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        CrystalGlyph(color, 30.dp, special = special)
        Text(name, style = Type.strong, color = p.text, modifier = Modifier.width(48.dp))
        Box(Modifier.weight(1f).height(10.dp).background(p.surface, RoundedCornerShape(4.dp))) {
            Box(Modifier.fillMaxWidth((count.toFloat() / most).coerceIn(if (count > 0) .015f else 0f, 1f)).fillMaxHeight()
                .background(p.data, RoundedCornerShape(4.dp)))
        }
        // A fixed column, so every bar ends at the same edge and the lengths compare.
        Text(grouped(count), style = Type.stat, color = p.text, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
    }
}
