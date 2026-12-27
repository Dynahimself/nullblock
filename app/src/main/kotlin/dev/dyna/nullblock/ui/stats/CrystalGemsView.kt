package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.CrystalColorStat
import dev.dyna.nullblock.telemetry.MegaComboStat
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.crystal.ComboGlyph
import dev.dyna.nullblock.ui.crystal.CrystalGlyph
import dev.dyna.nullblock.ui.crystal.combos
import dev.dyna.nullblock.ui.crystal.label
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

@Composable
internal fun CrystalGemsView(queries: CrystalLabQueries) {
    val query = rememberQuery(queries) { queries.gems() }
    val mastery = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (mastery.colors.all { it.cleared == 0L && it.swaps == 0L }) return EmptyLab(queries.filter.narrow)
    LabScroll(query.stale) {
        Panel(padding = 12.dp) {
            GemHeader()
            val most = mastery.colors.maxOf { it.cleared }.coerceAtLeast(1)
            for (gem in mastery.colors) GemRow(gem, most)
        }
        Panel(padding = 12.dp) {
            Heading("Mega combos", trailing = "Average points and crystals")
            Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(7.dp)) {
                for (row in combos.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (kind in row) ComboCard(kind.let { k -> mastery.combos.firstOrNull { it.kind == k } ?: MegaComboStat(k, 0, 0.0, 0.0) },
                        Modifier.weight(1f))
                }
            }
        }
    }
}

private val columns: List<Pair<String, Dp>> = listOf("Led" to 30.dp, "Points" to 38.dp, "Chain" to 36.dp, "Craft" to 34.dp, "Missed" to 42.dp)

@Composable
private fun GemHeader() {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Text("Gem families", style = Type.heading, color = p.text, modifier = Modifier.weight(1f), maxLines = 1)
        for ((name, width) in columns) Text(name, style = Type.tiny, color = p.subtext, textAlign = TextAlign.End,
            maxLines = 1, softWrap = false, modifier = Modifier.width(width))
    }
}

/** Crystals destroyed as a bar in the gem's own hue, then what its swaps were worth on average. */
@Composable
private fun GemRow(gem: CrystalColorStat, most: Long) {
    val p = LocalPalette.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(p.hairline.copy(alpha = .6f)))
    Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
        CrystalGlyph(gem.color, 32.dp)
        Column(Modifier.weight(1f).padding(start = 8.dp), Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(gem.color.label, style = Type.label, color = p.text, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                Text(compact(gem.cleared.toDouble()), style = Type.label, color = p.subtext, maxLines = 1, softWrap = false)
            }
            Box(Modifier.fillMaxWidth().height(6.dp).background(p.surface, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(gem.cleared.toFloat() / most).fillMaxHeight()
                    .background(p.crystals[gem.color.ordinal], RoundedCornerShape(3.dp)))
            }
        }
        val led = gem.swaps > 0
        val values = listOf(compact(gem.swaps.toDouble()), if (led) grouped(gem.avgPoints) else "–",
            if (led) decimal(gem.avgDepth) + "×" else "–", if (led) decimal(gem.craftRate, 0) + "%" else "–",
            if (led) decimal(gem.missedCraftRate, 0) + "%" else "–")
        for ((i, value) in values.withIndex()) Text(value, style = Type.label, color = if (i == 0) p.text else p.subtext,
            textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(columns[i].second))
    }
}

@Composable
private fun ComboCard(combo: MegaComboStat, modifier: Modifier) {
    val p = LocalPalette.current
    val seen = combo.count > 0
    Column(modifier.background(p.well, RoundedCornerShape(12.dp))
        .border(1.dp, if (seen) p.hairline else p.hairline.copy(alpha = .4f), RoundedCornerShape(12.dp))
        .padding(horizontal = 4.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            ComboGlyph(combo.kind, 26.dp)
            Text("×${combo.count}", style = Type.stat, color = if (seen) p.text else p.legible(p.faint, p.well), maxLines = 1)
        }
        Text(combo.kind.label, style = Type.tiny, color = p.text, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 5.dp))
        Text(if (seen) "${grouped(combo.avgPoints)} pts · ${decimal(combo.avgCleared, 0)}" else "Not yet", style = Type.tiny,
            color = p.legible(p.subtext, p.well), maxLines = 1, softWrap = false)
    }
}
