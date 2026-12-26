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
internal fun CadenceView(telemetry: TelemetryRepository, filter: StatsFilter) {
    val query = rememberQuery(filter) { telemetry.overview(filter) to telemetry.hours(filter) }
    val (stats, hours) = query.value ?: return if (query.failed) EmptyLab(filter, true) else Unit
    if (stats.moves == 0L) return EmptyLab(filter)
    val p = LocalPalette.current
    LabScroll(query.stale) {
        Panel {
            Heading("Time to decide", trailing = "Last drop to next pickup")
            val slowest = stats.p95ThinkMs.toDouble().coerceAtLeast(1.0)
            Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(12.dp)) {
                for ((name, note, value) in listOf(Triple("Median", "Half your moves are faster", stats.medianThinkMs),
                    Triple("Average", "Pulled up by long pauses", stats.avgThinkMs),
                    Triple("P95", "One move in twenty is slower", stats.p95ThinkMs.toDouble()))) {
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
        Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(8.dp)) {
            Panel(Modifier.weight(1f).fillMaxHeight()) {
                Text(decimal(stats.avgHesitationSwitches, 2), style = Type.hero, color = p.text)
                Text("target changes per move", style = Type.label, color = p.subtext)
                Text("Second thoughts between pickup and drop.", style = Type.label,
                    color = p.faint, modifier = Modifier.padding(top = 8.dp))
            }
            Panel(Modifier.weight(1f).fillMaxHeight()) {
                val rate = stats.missedClearRate
                val (tint, word) = when {
                    rate < 8 -> p.success to "Sharp"
                    rate < 20 -> p.warning to "Some slip by"
                    else -> p.danger to "Look twice"
                }
                Text(percent(rate), style = Type.hero, color = p.text)
                Text("missed clears", style = Type.label, color = p.subtext)
                Row(Modifier.padding(top = 8.dp).background(p.wash(tint, .16f), RoundedCornerShape(7.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    DotKey(tint)
                    Text(word, style = Type.strong, color = p.text)
                }
            }
        }
        Panel {
            val peak = hours.filter { it.runs > 0 }.maxByOrNull { it.avgScore }
            var picked by remember(hours) { mutableIntStateOf(peak?.hour ?: 0) }
            val h = hours[picked]
            Heading("Your day", trailing = "Tap an hour")
            if (peak != null) {
                Text("You score highest around %02dh, averaging %s.".format(peak.hour, grouped(peak.avgScore)), style = Type.body,
                    color = p.subtext, modifier = Modifier.padding(top = 4.dp))
            }
            HourMatrix(hours, picked, { picked = it }, Modifier.padding(top = 8.dp).height(150.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(p.surface.copy(alpha = .55f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                for ((name, value) in listOf("Hour" to "%02dh".format(h.hour), "Runs" to grouped(h.runs), "Avg score" to grouped(h.avgScore),
                    "Moves" to grouped(h.moves), "Think" to seconds(h.avgThinkMs))) {
                    Column(Modifier.weight(1f)) {
                        Text(value, style = Type.strong, color = p.text, maxLines = 1)
                        Text(name, style = Type.tiny, color = p.subtext, maxLines = 1)
                    }
                }
            }
        }
    }
}
