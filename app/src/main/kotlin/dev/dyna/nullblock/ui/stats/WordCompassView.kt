package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.WordDirectionStat
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import dev.dyna.nullblock.ui.words.DirectionArrow
import dev.dyna.nullblock.words.WordDirection

/** Clockwise from north, as on any compass. */
private val rose = listOf(WordDirection.N, WordDirection.NE, WordDirection.E, WordDirection.SE, WordDirection.S, WordDirection.SW,
    WordDirection.W, WordDirection.NW)

/** Which of the eight ways a word can lie does the player see late? Hinted words are counted but not timed. */
@Composable
internal fun WordCompassView(queries: WordLabQueries) {
    val query = rememberQuery(queries) { queries.compass() }
    val data = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (data.all { it.found == 0L }) return EmptyLab(queries.filter.narrow)
    val p = LocalPalette.current
    val stats = remember(data) { rose.map { way -> data.first { it.direction == way } } }
    val timed = remember(stats) { stats.indices.filter { stats[it].avgCharsPerSec > 0 } }
    val fastest = remember(stats) { if (timed.size < 2) -1 else timed.maxBy { stats[it].avgCharsPerSec } }
    val slowest = remember(stats) { if (timed.size < 2) -1 else timed.minBy { stats[it].avgCharsPerSec } }
    var picked by remember(stats) { mutableIntStateOf(slowest) }
    LabScroll(query.stale) {
        Panel(padding = 12.dp) {
            Heading("Reading compass", trailing = "Letters a second")
            Text(if (slowest < 0) "Find words in a second direction to compare them." else insight(stats[slowest], stats[fastest]),
                style = Type.body, color = p.subtext, modifier = Modifier.padding(top = 3.dp))
            CompassRose(stats, fastest, slowest, picked, { picked = it }, Modifier.padding(top = 4.dp).height(228.dp))
        }
        Panel(padding = 10.dp) {
            TableRow(Modifier.padding(bottom = 3.dp), "Direction", HEADS, p.subtext, p.subtext)
            for (i in stats.indices) DirectionRow(stats[i], i == picked, when (i) {
                fastest -> p.success
                slowest -> p.danger
                else -> null
            }) { picked = i }
        }
    }
}

private fun insight(slow: WordDirectionStat, fast: WordDirectionStat) =
    "${slow.direction.spoken} is your blind spot: ${seconds(slow.avgFindMs)} a word, against ${seconds(fast.avgFindMs)} going " +
        "${fast.direction.spoken.lowercase()}."

private val WordDirection.spoken get() = when (this) {
    WordDirection.N -> "Up"
    WordDirection.NE -> "Up and right"
    WordDirection.E -> "Right"
    WordDirection.SE -> "Down and right"
    WordDirection.S -> "Down"
    WordDirection.SW -> "Down and left"
    WordDirection.W -> "Left"
    WordDirection.NW -> "Up and left"
}

private val HEADS = listOf("Found", "Share", "Avg", "Median", "Ch/s", "Rev")
private val WIDTHS: List<Dp> = listOf(38.dp, 38.dp, 47.dp, 47.dp, 34.dp, 30.dp)

@Composable
private fun TableRow(modifier: Modifier, name: String, values: List<String>, ink: Color, quiet: Color, lead: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        lead()
        Text(name, style = Type.label, color = ink, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
        for (i in values.indices) Text(values[i], style = Type.label, color = if (i == 4) ink else quiet, textAlign = TextAlign.End,
            maxLines = 1, softWrap = false, modifier = Modifier.width(WIDTHS[i]))
    }
}

@Composable
private fun DirectionRow(stat: WordDirectionStat, on: Boolean, status: Color?, onPick: () -> Unit) {
    val p = LocalPalette.current
    val timed = stat.avgCharsPerSec > 0
    TableRow(Modifier.height(29.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.wash(p.accent, .22f) else Color.Transparent)
        .selectable(on, role = Role.RadioButton, onClick = onPick), stat.direction.name, listOf(
        grouped(stat.found), decimal(stat.sharePct, 0) + "%", if (timed) seconds(stat.avgFindMs) else "–",
        if (timed) seconds(stat.medianFindMs) else "–", if (timed) decimal(stat.avgCharsPerSec) else "–", grouped(stat.reversedSwipes)),
        p.text, p.subtext) {
        DirectionArrow(stat.direction, status ?: p.subtext, 15.dp)
        Spacer(Modifier.width(8.dp))
    }
}
