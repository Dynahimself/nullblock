package dev.dyna.nullblock.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.engine.DeathReason
import dev.dyna.nullblock.engine.FairnessSpec
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

@Composable
fun GameOverCard(report: RunReport, onPlayAgain: () -> Unit, onReplay: () -> Unit, onInspect: () -> Unit,
    onDismiss: () -> Unit, onCopied: () -> Unit, delayMs: Int = RESULTS_DELAY_MS) {
    val p = LocalPalette.current
    val headline = when (report.reason) {
        DeathReason.NO_SPACE -> "Run over"
        DeathReason.TIME_UP -> "Time's up"
        DeathReason.FORFEIT -> if (report.info.mode == GameMode.ZEN) "Zen complete" else "Session ended"
    }
    ResultCard(headline, report, report.score, report.best, report.newBest, report.info.seedCode,
        badge = { ModeBadge(report.info.mode, report.info.dailyDate?.let { " " + it.short() }.orEmpty()) },
        emblem = {
            val killer = report.killer
            when {
                killer != null -> Emblem("Killer piece", pieceLabel(killer.def.id), p.danger) {
                    PieceGlyph(killer, 74.dp, Modifier.padding(vertical = 4.dp))
                }
                report.reason == DeathReason.TIME_UP -> Emblem("${FairnessSpec.blitzBankMs / 1000}s BLITZ", "moves a minute", p.warning) {
                    EmblemFigure(decimal(perMinute(report.moves, report.activeMs)))
                }
                report.info.mode == GameMode.ZEN -> Emblem("Zen", if (report.zenReliefs == 1) "relief" else "reliefs", p.zen) {
                    EmblemFigure("${report.zenReliefs}")
                }
                else -> Emblem("Session", "Ended early", p.hairline) {
                    GlyphIcon(Glyph.PLAY, p.subtext, Modifier.padding(vertical = 14.dp), 38.dp)
                }
            }
        },
        stats = listOf("Moves" to "${report.moves}", "Lines" to "${report.lines}", "Peak streak" to "×${report.peakStreak}",
            "Avg think" to seconds(report.avgThinkMs), "Missed clears" to "${report.missedClears}",
            "Active time" to duration(report.activeMs)),
        onPlayAgain, onReplay, onInspect, onDismiss, onCopied, delayMs)
}

internal fun perMinute(count: Int, ms: Long) = if (ms <= 0) 0.0 else count * 60_000.0 / ms

/** The framed square beside the score. It says what ended the run, or what the run was about. */
@Composable
internal fun Emblem(title: String, caption: String, edge: Color, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.widthIn(min = 98.dp).background(p.well, RoundedCornerShape(16.dp))
            .border(1.dp, edge.copy(alpha = .55f), RoundedCornerShape(16.dp)).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = Type.tiny, color = p.legible(p.subtext, p.well), maxLines = 1)
        content()
        Text(caption, style = Type.label, color = p.text, maxLines = 1)
    }
}

@Composable
internal fun EmblemFigure(value: String) =
    Text(value, style = Type.hero, color = LocalPalette.current.text, modifier = Modifier.padding(vertical = 12.dp), maxLines = 1)

/** How long a finished board stands on its own before the results cover it. */
internal const val RESULTS_DELAY_MS = 480

/**
 * The one results card, for every game. It arrives after the last effect has played, so the final
 * move is seen before the score. [report] only keys the entrance, [delayMs] holds it back.
 */
@Composable
internal fun ResultCard(headline: String, report: Any, score: Long, best: Long, newBest: Boolean, seedCode: String,
    badge: @Composable () -> Unit, emblem: @Composable () -> Unit, stats: List<Pair<String, String>>,
    onPlayAgain: () -> Unit, onReplay: () -> Unit, onInspect: () -> Unit, onDismiss: () -> Unit, onCopied: () -> Unit,
    delayMs: Int) {
    val p = LocalPalette.current
    val entrance = rememberEntrance(report, delayMs, durationMs = 240)
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.background(p.veil)
            .absorbTouches().systemBarsPadding().padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).graphicsLayer { translationY = (1 - entrance.value) * 28.dp.toPx() }
                .background(p.card, RoundedCornerShape(24.dp)).border(1.dp, p.hairline, RoundedCornerShape(24.dp))
                .semantics { paneTitle = headline }.verticalScroll(rememberScrollState()).padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(headline, style = Type.title, color = p.text, modifier = Modifier.weight(1f))
                badge()
            }
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(grouped(score), style = if (score < 1_000_000) Type.score else Type.hero, color = p.text, maxLines = 1)
                    if (newBest) {
                        Text("NEW BEST", style = Type.key, color = p.ink, modifier = Modifier.padding(top = 6.dp)
                            .background(p.warning, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp, vertical = 5.dp))
                        if (best > 0) Text("Previous best ${grouped(best)}", style = Type.label, color = p.subtext,
                            modifier = Modifier.padding(top = 7.dp))
                    } else {
                        Text("Best ${grouped(best)}", style = Type.strong, color = p.subtext,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
                emblem()
            }
            StatGrid(Modifier.padding(top = 18.dp), stats)
            SeedChip(seedCode, onCopied, Modifier.fillMaxWidth().padding(top = 16.dp))
            KeyButton("PLAY AGAIN", onPlayAgain, Modifier.fillMaxWidth().padding(top = 14.dp), KeyTone.PRIMARY, height = 54.dp)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyButton("REPLAY SEED", onReplay, Modifier.weight(1f))
                KeyButton("INSPECT RUN", onInspect, Modifier.weight(1f))
            }
            // The quiet way out: no face and no lip, but a full-size target.
            Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(44.dp).clip(RoundedCornerShape(11.dp))
                .clickable(role = Role.Button, onClickLabel = "See the final board", onClick = onDismiss), Alignment.Center) {
                Text("DISMISS", style = Type.key, color = p.subtext)
            }
        }
    }
}

@Composable
fun ModeBadge(mode: GameMode, suffix: String = "") {
    val p = LocalPalette.current
    ModeChip(mode.label + suffix, when (mode) {
        GameMode.PURE -> p.blocks[0]
        GameMode.PURE_DAILY -> p.blocks[6]
        GameMode.FLUX -> p.blocks[7]
        GameMode.ZEN -> p.zen
        GameMode.BLITZ -> p.blocks[2]
    })
}

@Composable
internal fun ModeChip(text: String, tint: Color) {
    val p = LocalPalette.current
    Row(Modifier.background(p.wash(tint, .16f), RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(tint, RoundedCornerShape(2.dp)))
        Text(text, style = Type.key, color = p.text, maxLines = 1)
    }
}

/** Columns divided by space alone. Values carry the weight, names stay quiet. */
@Composable
fun StatGrid(modifier: Modifier = Modifier, stats: List<Pair<String, String>>, rowGap: Int = 12, columns: Int = 3) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(rowGap.dp)) {
        for (row in stats.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, value) in row) {
                    Column(Modifier.weight(1f)) {
                        Text(value, style = Type.stat, color = p.text, maxLines = 1)
                        Text(name, style = Type.label, color = p.subtext, maxLines = 1)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
