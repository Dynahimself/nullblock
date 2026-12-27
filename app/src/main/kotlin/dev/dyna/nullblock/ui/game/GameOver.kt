package dev.dyna.nullblock.ui.game

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.engine.DeathReason
import dev.dyna.nullblock.engine.FairnessSpec
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalJuiceLevel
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

/** The ARCADE entrance of the results, in milliseconds from the moment the card appears. */
private const val ACT_MS = 1050
private const val CARD_MS = 380f
private const val TALLY_FROM = 180f
private const val TALLY_MS = 560f
private const val STAMP_FROM = 740f
private const val STAMP_MS = 220f
private const val STATS_FROM = 240f

/**
 * How far one part of an ARCADE entrance is, from 0 to 1, when it starts [from] milliseconds in and takes [length].
 * Everywhere else the act is over before it began. Read it while drawing.
 */
private fun Animatable<Float, *>.part(from: Float, length: Float) = ((value * ACT_MS - from) / length).coerceIn(0f, 1f)

/** Counts the score up from nothing, once. All that is composed on the way is the figure. */
@Composable
private fun TallyScore(score: Long, style: TextStyle, act: Animatable<Float, *>) {
    val value by remember(score, act) {
        derivedStateOf {
            val left = 1 - act.part(TALLY_FROM, TALLY_MS)
            if (left == 0f) score else (score * (1.0 - left * left * left)).toLong()
        }
    }
    val spoken = remember(score) { grouped(score) }
    Text(grouped(value), style = style, color = LocalPalette.current.text, maxLines = 1,
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken })
}

/**
 * The one results card, for every game. It arrives after the last effect has played, so the final
 * move is seen before the score. [report] only keys the entrance, [delayMs] holds it back. In ARCADE the card
 * springs up, the score is counted out and the rest falls into place. Its buttons work from the start.
 */
@Composable
internal fun ResultCard(headline: String, report: Any, score: Long, best: Long, newBest: Boolean, seedCode: String,
    badge: @Composable () -> Unit, emblem: @Composable () -> Unit, stats: List<Pair<String, String>>,
    onPlayAgain: () -> Unit, onReplay: () -> Unit, onInspect: () -> Unit, onDismiss: () -> Unit, onCopied: () -> Unit,
    delayMs: Int) {
    val p = LocalPalette.current
    val lively = LocalJuiceLevel.current == JuiceLevel.ARCADE
    val entrance = rememberEntrance(report, delayMs, durationMs = if (lively) 150 else 240)
    val act = remember(report) { Animatable(if (lively) 0f else 1f) }
    LaunchedEffect(act) { if (act.value < 1f) act.animateTo(1f, tween(ACT_MS, delayMs, LinearEasing)) }
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = entrance.value }.background(p.veil)
            .absorbTouches().systemBarsPadding().padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).graphicsLayer {
                if (lively) {
                    val there = backOut(act.part(0f, CARD_MS))
                    translationY = (1 - there) * 130.dp.toPx()
                    scaleX = .82f + .18f * there
                    scaleY = scaleX
                    rotationZ = (1 - there) * -5f
                } else translationY = (1 - entrance.value) * 28.dp.toPx()
            }
                .background(p.card, RoundedCornerShape(24.dp)).border(1.dp, p.hairline, RoundedCornerShape(24.dp))
                .semantics { paneTitle = headline }.verticalScroll(rememberScrollState()).padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(headline, style = Type.title, color = p.text, modifier = Modifier.weight(1f))
                badge()
            }
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val figure = if (score < 1_000_000) Type.score else Type.hero
                    if (lively) TallyScore(score, figure, act) else Text(grouped(score), style = figure, color = p.text, maxLines = 1)
                    if (newBest) {
                        Text("NEW BEST", style = Type.key, color = p.ink, modifier = Modifier.padding(top = 6.dp)
                            .then(if (!lively) Modifier else Modifier.graphicsLayer {
                                // Stamped on once the score has been counted out.
                                val t = act.part(STAMP_FROM, STAMP_MS)
                                val size = 1 + 1.6f * (1 - backOut(t))
                                // There or not there: anything see-through would be cut off at its own edges.
                                alpha = if (t > 0f) 1f else 0f
                                scaleX = size
                                scaleY = size
                                rotationZ = -14 * (1 - backOut(t))
                                transformOrigin = TransformOrigin(.3f, .5f)
                            }).background(p.warning, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp, vertical = 5.dp))
                        if (best > 0) Text("Previous best ${grouped(best)}", style = Type.label, color = p.subtext,
                            modifier = Modifier.padding(top = 7.dp))
                    } else {
                        Text("Best ${grouped(best)}", style = Type.strong, color = p.subtext,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
                emblem()
            }
            StatGrid(Modifier.padding(top = 18.dp), stats, act = if (lively) act else null)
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

/** Columns divided by space alone. Values carry the weight, names stay quiet. With an [act] they pop up one by one. */
@Composable
fun StatGrid(modifier: Modifier = Modifier, stats: List<Pair<String, String>>, rowGap: Int = 12, columns: Int = 3,
    act: Animatable<Float, *>? = null) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(rowGap.dp)) {
        for ((y, row) in stats.chunked(columns).withIndex()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((x, stat) in row.withIndex()) {
                    val (name, value) = stat
                    Column(Modifier.weight(1f).then(if (act == null) Modifier else Modifier.graphicsLayer {
                        val t = act.part(STATS_FROM + (y * columns + x) * 55f, 230f)
                        alpha = if (t > 0f) 1f else 0f
                        scaleX = backOut(t).coerceAtLeast(.02f)
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(.2f, .5f)
                    })) {
                        Text(value, style = Type.stat, color = p.text, maxLines = 1)
                        Text(name, style = Type.label, color = p.subtext, maxLines = 1)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
