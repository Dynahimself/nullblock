package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.WordCategoryStat
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.label
import dev.dyna.nullblock.ui.words.tint

/** How speed changes with length, and how well each category is known. MIXED runs count towards all six. */
@Composable
internal fun WordMasteryView(queries: WordLabQueries) {
    val query = rememberQuery(queries) { queries.mastery() }
    val mastery = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (mastery.lengths.all { it.found == 0L }) return EmptyLab(queries.filter.narrow)
    LabScroll(query.stale) {
        Panel(padding = 12.dp) {
            val best = remember(mastery) { mastery.lengths.indices.maxBy { mastery.lengths[it].avgCharsPerSec } }
            var picked by remember(mastery) { mutableIntStateOf(best) }
            val length = mastery.lengths[picked]
            Heading("Speed by word length", trailing = "${length.length} letters: " +
                if (length.avgFindMs > 0) "${seconds(length.avgFindMs)} a word" else if (length.found > 0) "hinted only" else "none yet")
            Legend("Letters a second" to { DotKey(LocalPalette.current.data) }, "Words found below" to { })
            LengthBars(mastery.lengths, picked, { picked = it }, Modifier.height(150.dp))
        }
        for (pair in mastery.categories.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (stat in pair) CategoryCard(stat, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CategoryCard(stat: WordCategoryStat, modifier: Modifier) {
    val p = LocalPalette.current
    val seen = stat.found > 0
    val timed = stat.avgFindMs > 0
    val tint = stat.category.tint(p)
    Column(modifier.background(p.card, RoundedCornerShape(14.dp)).border(1.dp, p.hairline.copy(alpha = .7f), RoundedCornerShape(14.dp))
        .padding(11.dp).alpha(if (seen) 1f else .6f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            DotKey(tint, 9.dp)
            Text(stat.category.label, style = Type.strong, color = p.text, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
            Text(grouped(stat.found), style = Type.stat, color = p.text, maxLines = 1)
        }
        Row(Modifier.padding(top = 8.dp)) {
            for ((name, value) in listOf("Avg find" to if (timed) seconds(stat.avgFindMs) else "–",
                "Letters/s" to if (timed) decimal(stat.avgCharsPerSec) else "–",
                "Hinted" to if (seen) decimal(stat.hintSharePct, 0) + "%" else "–")) Column(Modifier.weight(1f)) {
                Text(value, style = Type.strong, color = p.text, maxLines = 1, softWrap = false)
                Text(name, style = Type.tiny, color = p.subtext, maxLines = 1, softWrap = false)
            }
        }
        Row(Modifier.padding(top = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(5.dp).background(p.surface, RoundedCornerShape(3.dp))) {
                if (seen) Box(Modifier.fillMaxWidth((stat.accuracy / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                    .background(tint, RoundedCornerShape(3.dp)))
            }
            Text(if (seen) decimal(stat.accuracy, 0) + "% hit" else "Not yet", style = Type.tiny, color = p.subtext, maxLines = 1)
        }
    }
}
