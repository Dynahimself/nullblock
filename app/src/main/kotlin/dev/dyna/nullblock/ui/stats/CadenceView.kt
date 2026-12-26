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
internal fun CadenceView(queries: LabQueries) {
    val query = rememberQuery(queries) { queries.cadence() }
    val (stats, hours) = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (stats.moves == 0L) return EmptyLab(queries.filter.narrow)
    LabScroll(query.stale) {
        DecisionPanel(stats.avgThinkMs, stats.medianThinkMs, stats.p95ThinkMs, "Last drop to next pickup")
        HabitPanels(stats.avgHesitationSwitches, "target changes per move", "Second thoughts between pickup and drop.",
            stats.missedClearRate, "missed clears")
        DayPanel(hours, "Moves")
    }
}

@Composable
internal fun CrystalCadenceView(queries: CrystalLabQueries) {
    val query = rememberQuery(queries) { queries.cadence() }
    val (stats, hours) = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (stats.moves == 0L) return EmptyLab(queries.filter.narrow)
    LabScroll(query.stale) {
        DecisionPanel(stats.avgThinkMs, stats.medianThinkMs, stats.p95ThinkMs, "Board settled to next touch")
        HabitPanels(stats.avgHesitationSwitches, "changes of mind per swap", "Crystals picked and dropped before a swap.",
            stats.missedCraftRate, "missed crafts")
        DayPanel(hours, "Swaps")
    }
}

@Composable
internal fun WordCadenceView(queries: WordLabQueries) {
    val query = rememberQuery(queries) { queries.cadence() }
    val (stats, hours) = query.value ?: return if (query.failed) EmptyLab(queries.filter.narrow, true) else Unit
    if (stats.words + stats.falseSwipes == 0L) return EmptyLab(queries.filter.narrow)
    LabScroll(query.stale) {
        DecisionPanel(stats.avgFindMs, stats.medianFindMs, stats.p95FindMs, "Last find to next find", "Time to find", "finds", "find")
        AimPanel(stats)
        DayPanel(hours, "Words", "Find")
    }
}

/** Speed on the left, and on the right what it costs in swipes that were no word. */
@Composable
private fun AimPanel(stats: WordOverview) {
    val p = LocalPalette.current
    Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Text(decimal(stats.wordsPerMinute), style = Type.hero, color = p.text)
            Text("words a minute", style = Type.label, color = p.subtext)
            Text("${grouped(stats.words)} words in ${duration(stats.activePlayMs)} of play.", style = Type.label, color = p.subtext,
                modifier = Modifier.padding(top = 8.dp))
        }
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Text(percent(stats.accuracy), style = Type.hero, color = p.text)
            Text("of swipes are words", style = Type.label, color = p.subtext)
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(6.dp).background(p.danger.copy(alpha = .45f), RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth((stats.accuracy / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                    .background(p.data, RoundedCornerShape(3.dp)))
            }
            Text("${grouped(stats.falseSwipes)} false swipes", style = Type.label, color = p.subtext, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun DecisionPanel(average: Double, median: Double, p95: Long, trailing: String, title: String = "Time to decide",
    many: String = "moves", one: String = "move") {
    val p = LocalPalette.current
    Panel {
        Heading(title, trailing = trailing)
        val slowest = p95.toDouble().coerceAtLeast(1.0)
        Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
            for ((name, note, value) in listOf(Triple("Median", "Half your $many are faster", median),
                Triple("Average", "Pulled up by long pauses", average),
                Triple("P95", "One $one in twenty is slower", p95.toDouble()))) {
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(name, style = Type.strong, color = p.text)
                        Text(note, style = Type.label, color = p.subtext, modifier = Modifier.padding(start = 8.dp).weight(1f))
                        Text(seconds(value), style = Type.stat, color = p.text)
                    }
                    Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(10.dp).background(p.surface, RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth((value / slowest).toFloat().coerceIn(.01f, 1f)).fillMaxHeight()
                            .background(p.data, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
private fun HabitPanels(switches: Double, switchName: String, note: String, missed: Double, missedName: String) {
    val p = LocalPalette.current
    Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Text(decimal(switches, 2), style = Type.hero, color = p.text)
            Text(switchName, style = Type.label, color = p.subtext)
            Text(note, style = Type.label, color = p.subtext, modifier = Modifier.padding(top = 8.dp))
        }
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            val (tint, word) = when {
                missed < 8 -> p.success to "Sharp"
                missed < 20 -> p.warning to "Some slip by"
                else -> p.danger to "Look twice"
            }
            Text(percent(missed), style = Type.hero, color = p.text)
            Text(missedName, style = Type.label, color = p.subtext)
            Row(Modifier.padding(top = 8.dp).background(p.wash(tint, .16f), RoundedCornerShape(7.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                DotKey(tint)
                Text(word, style = Type.strong, color = p.text)
            }
        }
    }
}

@Composable
private fun DayPanel(hours: List<HourOfDayStats>, moves: String, time: String = "Think") {
    val p = LocalPalette.current
    Panel {
        val peak = hours.filter { it.runs > 0 }.maxByOrNull { it.avgScore }
        var picked by remember(hours) { mutableIntStateOf(peak?.hour ?: 0) }
        val h = hours[picked]
        Heading("Your day", trailing = "Tap an hour")
        if (peak != null) {
            Text("You score highest around %02dh, averaging %s.".format(peak.hour, grouped(peak.avgScore)), style = Type.body,
                color = p.subtext, modifier = Modifier.padding(top = 4.dp))
        }
        HourMatrix(hours, picked, { picked = it }, Modifier.padding(top = 8.dp).height(150.dp), if (moves == "Words") moves else "Moves")
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(p.surface.copy(alpha = .55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            for ((name, value) in listOf("Hour" to "%02dh".format(h.hour), "Runs" to grouped(h.runs), "Avg score" to grouped(h.avgScore),
                moves to grouped(h.moves), time to seconds(h.avgThinkMs))) {
                Column(Modifier.weight(1f)) {
                    Text(value, style = Type.strong, color = p.text, maxLines = 1)
                    Text(name, style = Type.tiny, color = p.subtext, maxLines = 1)
                }
            }
        }
    }
}
