package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.TelemetryRepository
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.game.StatGrid
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import java.time.Instant

private class Overview(val stats: OverviewStats, val trend: List<ScoreTrendPoint>, val buckets: List<HistogramBucket>,
    val width: Int)

@Composable
internal fun OverviewView(telemetry: TelemetryRepository, filter: StatsFilter) {
    val query = rememberQuery(filter) {
        val stats = telemetry.overview(filter)
        val width = niceStep(stats.highScore.toDouble(), 14).toInt().coerceAtLeast(10)
        Overview(stats, telemetry.trend(filter), telemetry.histogram(filter, width), width)
    }
    val data = query.value
    if (query.failed || data != null && data.stats.totalRuns == 0L) return EmptyLab(filter, query.failed)
    if (data == null) return
    val p = LocalPalette.current
    val s = data.stats
    LabScroll(query.stale) {
        Panel(padding = 12.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, value) in listOf("High score" to grouped(s.highScore), "Average" to grouped(s.avgScore),
                    "Median" to grouped(s.medianScore))) {
                    Column(Modifier.weight(1f)) {
                        Text(value, style = Type.hero.copy(fontSize = Type.title.fontSize * 1.14f),
                            color = if (name == "High score") p.warning else p.text, maxLines = 1)
                        Text(name, style = Type.label, color = p.subtext)
                    }
                }
            }
            StatGrid(Modifier.padding(top = 10.dp), listOf(
                "Runs" to grouped(s.totalRuns), "Moves" to grouped(s.moves), "Lines" to grouped(s.lines),
                "Playtime" to duration(s.activePlayMs),
                "Lines/10 mv" to decimal(s.linesPerTenMoves), "Best streak" to "×${s.bestStreak}",
                "Perfect clears" to grouped(s.perfectClears), "Missed clears" to percent(s.missedClearRate),
                "Avg think" to seconds(s.avgThinkMs), "Median think" to seconds(s.medianThinkMs),
                "P95 think" to seconds(s.p95ThinkMs.toDouble()), "Switches/mv" to decimal(s.avgHesitationSwitches, 2)),
                rowGap = 7, columns = 4)
        }
        Panel(padding = 12.dp) {
            var picked by remember(data) { mutableIntStateOf(-1) }
            val run = data.trend.getOrNull(picked)
            Heading("Score by run", trailing = if (run == null) "Tap a run" else {
                val day = Instant.ofEpochMilli(run.startedAtMs).atZone(filter.zone).toLocalDate().short()
                "$day: ${grouped(run.score)}, avg ${grouped(run.rollingAvg)}"
            })
            Legend("Run" to { DotKey(p.data.copy(alpha = .7f)) }, "10-run average" to { LineKey(p.accent) },
                "Personal best" to { DotKey(p.warning) })
            ScoreTrend(data.trend, picked, { picked = if (picked == it) -1 else it }, Modifier.height(118.dp))
        }
        Panel(padding = 12.dp) {
            Heading("Score distribution", trailing = "${grouped(data.width.toLong())} points per bar")
            ScoreHistogram(data.buckets, data.width, s.medianScore, Modifier.padding(top = 4.dp).height(104.dp))
        }
    }
}
