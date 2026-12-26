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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

/** Arrives after the last effect has played, so the losing move is seen before the score. */
@Composable
fun GameOverCard(report: RunReport, onPlayAgain: () -> Unit, onReplay: () -> Unit, onInspect: () -> Unit,
    onDismiss: () -> Unit, onCopied: () -> Unit) {
    val p = LocalPalette.current
    val entrance = rememberEntrance(report, delayMs = 480, durationMs = 240)
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.background(p.crust.copy(alpha = .8f))
            .absorbTouches().systemBarsPadding().padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).graphicsLayer { translationY = (1 - entrance.value) * 28.dp.toPx() }
                .background(p.card, RoundedCornerShape(24.dp)).border(1.dp, p.hairline, RoundedCornerShape(24.dp))
                .semantics { paneTitle = "Run over" }.verticalScroll(rememberScrollState()).padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val date = report.info.dailyDate?.let { " " + it.short() }.orEmpty()
                Text("Run over", style = Type.title, color = p.text, modifier = Modifier.weight(1f))
                ModeBadge(report.info.mode, date)
            }
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(grouped(report.score), style = Type.score, color = p.text, maxLines = 1)
                    if (report.newBest) {
                        Text("NEW BEST", style = Type.key, color = p.ink, modifier = Modifier.padding(top = 6.dp)
                            .background(p.warning, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp, vertical = 5.dp))
                        if (report.best > 0) Text("Previous best ${grouped(report.best)}", style = Type.label, color = p.subtext,
                            modifier = Modifier.padding(top = 7.dp))
                    } else {
                        Text("Best ${grouped(report.best)}", style = Type.strong, color = p.subtext,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Column(
                    Modifier.background(p.well, RoundedCornerShape(16.dp))
                        .border(1.dp, p.danger.copy(alpha = .55f), RoundedCornerShape(16.dp)).padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Killer piece", style = Type.tiny, color = p.subtext)
                    PieceGlyph(report.killer, 74.dp, Modifier.padding(vertical = 4.dp))
                    Text(pieceLabel(report.killer.def.id), style = Type.label, color = p.text, maxLines = 1)
                }
            }
            StatGrid(Modifier.padding(top = 18.dp), listOf(
                "Moves" to "${report.moves}", "Lines" to "${report.lines}", "Peak streak" to "×${report.peakStreak}",
                "Avg think" to seconds(report.avgThinkMs), "Missed clears" to "${report.missedClears}",
                "Active time" to duration(report.activeMs)))
            SeedChip(report.info.seedCode, onCopied, Modifier.fillMaxWidth().padding(top = 16.dp))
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
    val tint = when (mode) {
        GameMode.PURE -> p.blocks[0]
        GameMode.PURE_DAILY -> p.blocks[6]
        GameMode.FLUX -> p.blocks[7]
        GameMode.ZEN -> p.blocks[4]
        GameMode.BLITZ -> p.blocks[2]
    }
    Row(Modifier.background(p.wash(tint, .16f), RoundedCornerShape(7.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(tint, RoundedCornerShape(2.dp)))
        Text(mode.label + suffix, style = Type.key, color = p.text, maxLines = 1)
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
