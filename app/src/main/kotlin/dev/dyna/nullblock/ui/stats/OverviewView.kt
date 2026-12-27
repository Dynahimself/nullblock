package dev.dyna.nullblock.ui.stats

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.telemetry.*
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.Heading
import dev.dyna.nullblock.ui.components.Panel
import dev.dyna.nullblock.ui.game.StatGrid
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import java.time.Instant
import java.time.ZoneId

internal class Scores(val trend: List<ScoreTrendPoint>, val buckets: List<HistogramBucket>, val width: Int)
internal class Overview(val stats: OverviewStats, val scores: Scores)
internal class CrystalScores(val stats: CrystalOverview, val scores: Scores)
internal class WordScores(val stats: WordOverview, val scores: Scores)

@Composable
internal fun OverviewView(queries: LabQueries) {
    val filter = queries.filter
    val query = rememberQuery(queries) { queries.overview() }
    val data = query.value
    if (query.failed || data != null && data.stats.totalRuns == 0L) return EmptyLab(filter.narrow, query.failed)
    if (data == null) return
    val s = data.stats
    LabScroll(query.stale) {
        SummaryPanel(s.highScore, s.avgScore, s.medianScore, listOf(
            "Runs" to grouped(s.totalRuns), "Moves" to grouped(s.moves), "Lines" to grouped(s.lines),
            "Playtime" to duration(s.activePlayMs),
            "Lines/10 mv" to decimal(s.linesPerTenMoves), "Best streak" to "×${s.bestStreak}",
            "Perfect clears" to grouped(s.perfectClears), "Missed clears" to percent(s.missedClearRate),
            "Avg think" to seconds(s.avgThinkMs), "Median think" to seconds(s.medianThinkMs),
            "P95 think" to seconds(s.p95ThinkMs.toDouble()), "Switches/mv" to decimal(s.avgHesitationSwitches, 2)))
        ScorePanels(data.scores, s.medianScore, filter.zone)
    }
}

@Composable
internal fun CrystalOverviewView(queries: CrystalLabQueries) {
    val filter = queries.filter
    val query = rememberQuery(queries) { queries.overview() }
    val data = query.value
    if (query.failed || data != null && data.stats.totalRuns == 0L) return EmptyLab(filter.narrow, query.failed)
    if (data == null) return
    val s = data.stats
    LabScroll(query.stale) {
        SummaryPanel(s.highScore, s.avgScore, s.medianScore, listOf(
            "Runs" to grouped(s.totalRuns), "Swaps" to grouped(s.moves), "Crystals" to grouped(s.crystals),
            "Active time" to duration(s.activePlayMs),
            "Peak chain" to "${s.maxDepth}×", "Avg chain" to decimal(s.avgDepth, 2) + "×",
            "Specials" to grouped(s.beams + s.novas + s.prisms), "Mega combos" to grouped(s.megaCombos),
            "Missed craft" to percent(s.missedCraftRate), "Shuffles" to grouped(s.shuffles),
            "Avg think" to seconds(s.avgThinkMs), "Swaps/run" to decimal(s.moves.toDouble() / s.totalRuns)))
        ScorePanels(data.scores, s.medianScore, filter.zone)
    }
}

@Composable
internal fun WordOverviewView(queries: WordLabQueries) {
    val filter = queries.filter
    val query = rememberQuery(queries) { queries.overview() }
    val data = query.value
    if (query.failed || data != null && data.stats.totalRuns == 0L) return EmptyLab(filter.narrow, query.failed)
    if (data == null) return
    val s = data.stats
    LabScroll(query.stale) {
        SummaryPanel(s.highScore, s.avgScore, s.medianScore, listOf(
            "Runs" to grouped(s.totalRuns), "Active time" to duration(s.activePlayMs), "Words" to grouped(s.words),
            "Waves" to grouped(s.waves),
            "Words/min" to decimal(s.wordsPerMinute), "Accuracy" to percent(s.accuracy), "False swipes" to grouped(s.falseSwipes),
            "Best streak" to "${s.bestStreak}",
            "Avg find" to seconds(s.avgFindMs), "Median find" to seconds(s.medianFindMs), "Hints" to grouped(s.hintsUsed),
            "Rune hits" to grouped(s.bonusCells)))
        ScorePanels(data.scores, s.medianScore, filter.zone)
    }
}

@Composable
private fun SummaryPanel(high: Long, average: Double, median: Double, stats: List<Pair<String, String>>) {
    val p = LocalPalette.current
    Panel(padding = 12.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((name, value) in listOf("High score" to grouped(high), "Average" to grouped(average), "Median" to grouped(median))) {
                Column(Modifier.weight(1f)) {
                    Text(value, style = Type.hero.copy(fontSize = Type.title.fontSize * 1.14f),
                        color = if (name == "High score") p.legible(p.warning) else p.text, maxLines = 1)
                    Text(name, style = Type.label, color = p.subtext)
                }
            }
        }
        StatGrid(Modifier.padding(top = 10.dp), stats, rowGap = 7, columns = 4)
    }
}

@Composable
private fun ScorePanels(scores: Scores, median: Double, zone: ZoneId) {
    val p = LocalPalette.current
    Panel(padding = 12.dp) {
        var picked by remember(scores) { mutableIntStateOf(-1) }
        val run = scores.trend.getOrNull(picked)
        Heading("Score by run", trailing = if (run == null) "Tap a run" else {
            val day = Instant.ofEpochMilli(run.startedAtMs).atZone(zone).toLocalDate().short()
            "$day: ${grouped(run.score)}, avg ${grouped(run.rollingAvg)}"
        })
        Legend("Run" to { DotKey(p.data.copy(alpha = .7f)) }, "10-run average" to { LineKey(p.accent) },
            "Personal best" to { DotKey(p.warning) })
        ScoreTrend(scores.trend, picked, { picked = if (picked == it) -1 else it }, Modifier.height(112.dp))
    }
    Panel(padding = 12.dp) {
        Heading("Score distribution", trailing = "${grouped(scores.width.toLong())} points per bar")
        ScoreHistogram(scores.buckets, scores.width, median, Modifier.padding(top = 4.dp).height(100.dp))
    }
}
