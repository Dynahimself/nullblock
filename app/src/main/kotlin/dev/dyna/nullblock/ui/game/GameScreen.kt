package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.engine.FairnessSpec
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type
import kotlin.math.roundToLong

@Composable
fun GameScreen(session: GameSession, settings: AppSettings, onSeedSheet: () -> Unit, onNewRun: () -> Unit,
    modifier: Modifier = Modifier) {
    val engine = session.engine ?: return
    val hud = session.hud
    Column(modifier.fillMaxSize().padding(horizontal = 14.dp).padding(top = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Segmented(GameMode.entries, engine.info.mode, session::switchMode, Modifier.weight(1f), strong = true) { it.label }
            IconKey(Glyph.SEED, "Seed and fairness", onSeedSheet)
            IconKey(Glyph.RESTART, "New run", onNewRun)
        }
        ScoreBlock(session, hud, settings.liveHud == LiveHudMode.MINIMAL)
        if (settings.liveHud == LiveHudMode.NERD) NerdStrip(hud, engine.info.seedCode, onSeedSheet)
        // Drawn above its neighbours: a lifted piece may cross into the header or the Surge panel.
        Playfield(session, settings, Modifier.fillMaxWidth().weight(1f).zIndex(1f).padding(top = 6.dp))
        when {
            session.report != null && session.resultsHidden -> FinishedBar(session)
            engine.info.mode == GameMode.FLUX -> SurgePanel(session, hud)
            session.staleDaily != null -> StaleDailyBar(session)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ScoreBlock(session: GameSession, hud: Hud, strip: Boolean) {
    val p = LocalPalette.current
    val beating = session.report?.newBest == true || hud.score > 0 && hud.score == session.best && hud.moves > 0
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { RollingScore(hud.score, key = session.engine) }
        StreakBadge(hud.streak, hud.window)
    }
    // The best score and the live figures share one line, which buys the board its height.
    Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 6.dp).height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (beating) "New best" else if (session.best > 0) "Best ${grouped(session.best)}" else "First run", style = Type.strong,
            color = if (beating) p.warning else p.subtext, modifier = Modifier.weight(1f), maxLines = 1)
        if (strip) MinimalStrip(hud)
    }
}

/** Counts up for 220 ms after a change, then stops. A new run snaps instead of counting down. */
@Composable
private fun RollingScore(score: Long, key: Any?) {
    val shown = remember(key) { Animatable(score.toFloat()) }
    LaunchedEffect(key, score) {
        if (shown.value != score.toFloat()) shown.animateTo(score.toFloat(), tween(220, easing = LinearOutSlowInEasing))
    }
    // Float steps are exact to 16.7 million. Above that, only the settled value matters.
    val value by remember(shown, score) {
        derivedStateOf { if (shown.isRunning) shown.value.roundToLong() else score }
    }
    val description = remember(score) { "Score ${grouped(score)}" }
    Text(grouped(value), style = Type.score, color = LocalPalette.current.text, maxLines = 1,
        modifier = Modifier.clearAndSetSemantics { contentDescription = description })
}

@Composable
private fun StreakBadge(streak: Int, window: Int) {
    val p = LocalPalette.current
    val live = streak > 0
    Row(
        Modifier.height(44.dp).background(if (live) p.wash(p.accent, .2f) else p.card, RoundedCornerShape(13.dp))
            .border(1.dp, if (live) p.accent.copy(alpha = .65f) else p.hairline, RoundedCornerShape(13.dp))
            .padding(horizontal = 12.dp)
            .clearAndSetSemantics { contentDescription = "Streak $streak, $window moves left to extend it" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Streak", style = Type.tiny, color = if (live) p.text else p.faint)
            val density = LocalDensity.current
            val ring = remember(density) { Stroke(with(density) { 1.5.dp.toPx() }) }
            Canvas(Modifier.size(width = 34.dp, height = 8.dp)) {
                val r = size.height / 2
                for (i in 0 until FairnessSpec.streakWindow) {
                    val center = Offset(r + i * (size.width - 2 * r) / (FairnessSpec.streakWindow - 1), r)
                    if (i < window) drawCircle(p.accent, r, center)
                    else drawCircle(p.raised, r - 1.dp.toPx() * .75f, center,
                        style = ring)
                }
            }
        }
        Text(if (live) "×$streak" else "–", style = Type.hero, color = if (live) p.accent else p.faint)
    }
}

@Composable
private fun MinimalStrip(hud: Hud) {
    val p = LocalPalette.current
    Row(
        Modifier.height(24.dp).background(p.card, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("OCC ${(hud.occupancy * 100 + 32) / 64}% · HOLES ${hud.holes} · AVG ${decimal(hud.avgThinkMs / 1000)}s",
            style = Type.monoTiny.copy(fontSize = 11.sp), color = p.subtext, maxLines = 1)
    }
}

@Composable
private fun NerdStrip(hud: Hud, seed: String, onSeed: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(p.card)
            .border(1.dp, p.hairline, RoundedCornerShape(10.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val cells = listOf("OCC" to "${hud.occupancy}/64", "HOLES" to "${hud.holes}", "ROUGH" to "${hud.roughness}",
            "MAX" to "${hud.maxSquare}×${hud.maxSquare}", "AVG" to seconds(hud.avgThinkMs))
        for ((name, value) in cells) {
            Column(Modifier.weight(if (name == "OCC" || name == "AVG") 1.15f else 1f)) {
                // The square is drawn: as a character it looks like a missing glyph.
                if (name == "MAX") Row(Modifier.clearAndSetSemantics { contentDescription = "MAX□" },
                    Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Text(name, style = Type.monoTiny, color = p.subtext, maxLines = 1)
                    Box(Modifier.size(8.dp).background(p.accent.copy(alpha = .3f), RoundedCornerShape(2.dp))
                        .border(1.dp, p.accent, RoundedCornerShape(2.dp)))
                } else Text(name, style = Type.monoTiny, color = p.subtext, maxLines = 1)
                Text(value, style = Type.mono, color = p.text, maxLines = 1)
            }
        }
        Column(Modifier.fillMaxHeight().background(p.surface).clickable(role = Role.Button, onClickLabel = "Inspect seed",
            onClick = onSeed).padding(horizontal = 10.dp), verticalArrangement = Arrangement.Center) {
            Text("SEED", style = Type.monoTiny, color = p.subtext)
            Text(seed.take(7) + "…", style = Type.mono, color = p.accent, maxLines = 1)
        }
    }
}

// Flux

/** One fixed-height status line over the meter, so rescue and aiming never move the board. */
@Composable
private fun SurgePanel(session: GameSession, hud: Hud) {
    val p = LocalPalette.current
    val aiming = session.targeting
    Column(Modifier.fillMaxWidth().padding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            aiming != Targeting.NONE -> StatusLine(
                if (aiming == Targeting.ROTATE) "Tap a piece to rotate 90°"
                else "Tap a ${if (session.purgeAxis == Axis.ROW) "row" else "column"} to aim. " +
                    "${session.fill(session.purgeAxis, session.purgeIndex)} blocks here",
                p.wash(p.accent, .18f), p.text) {
                SmallPill("CANCEL") { session.aim(Targeting.NONE) }
            }
            hud.rescue -> StatusLine("BOARD LOCKED — USE SURGE RESCUE", p.danger, p.ink) {
                SmallPill("FORFEIT", session::forfeit)
            }
            else -> Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Surge", style = Type.strong, color = p.text, modifier = Modifier.weight(1f))
                Text("${hud.charge}", style = Type.stat, color = p.text)
                Text(" / 100", style = Type.label, color = p.subtext)
            }
        }
        SurgeMeter(hud.charge)
        if (aiming == Targeting.PURGE) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Segmented(Axis.entries, session.purgeAxis, session::aimPurge, Modifier.weight(1f), height = 46.dp) {
                    if (it == Axis.ROW) "ROW" else "COL"
                }
                KeyButton("FIRE PURGE", session::firePurge, Modifier.weight(1.25f), KeyTone.DANGER, height = 46.dp,
                    icon = Glyph.PURGE)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AbilityKey("ROTATE", Ability.ROTATE, Glyph.ROTATE, session.canRotate, aiming == Targeting.ROTATE,
                    Modifier.weight(1f)) { session.aim(if (aiming == Targeting.ROTATE) Targeting.NONE else Targeting.ROTATE) }
                AbilityKey("REROLL", Ability.REROLL, Glyph.REROLL, session.canReroll, false, Modifier.weight(1f)) {
                    session.reroll()
                }
                AbilityKey("PURGE", Ability.PURGE, Glyph.PURGE, session.canPurge, false, Modifier.weight(1f)) {
                    session.aim(Targeting.PURGE)
                }
            }
        }
    }
}

@Composable
private fun AbilityKey(name: String, ability: Ability, icon: Glyph, ready: Boolean, armed: Boolean, modifier: Modifier,
    onClick: () -> Unit) {
    val p = LocalPalette.current
    val tint = when (ability) {
        Ability.ROTATE -> p.blocks[0]
        Ability.REROLL -> p.blocks[5]
        Ability.PURGE -> p.blocks[2]
    }
    KeyButton(name, onClick, modifier, enabled = ready, height = 46.dp, icon = icon, detail = "${ability.cost}",
        tint = if (armed) p.accent else tint)
}

@Composable
private fun StatusLine(text: String, fill: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color,
    action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(32.dp).background(fill, RoundedCornerShape(9.dp)).padding(start = 11.dp, end = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Type.key, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun SmallPill(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.height(26.dp).clip(RoundedCornerShape(7.dp)).background(p.crust)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Type.key, color = p.text)
    }
}

/** Twenty five-point segments with notches where each ability becomes affordable. */
@Composable
private fun SurgeMeter(charge: Int) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(17.dp).clearAndSetSemantics { contentDescription = "Surge $charge of 100" }) {
        val gap = 2.dp.toPx()
        val bar = 10.dp.toPx()
        val w = (size.width - 19 * gap) / 20
        val corner = CornerRadius(2.5.dp.toPx())
        for (i in 0 until 20) {
            val x = i * (w + gap)
            drawRoundRect(p.crust, Offset(x, 0f), Size(w, bar), corner)
            drawRoundRect(p.surface, Offset(x, 0f), Size(w, bar), corner)
            val part = ((charge - i * 5) / 5f).coerceIn(0f, 1f)
            if (part > 0f) {
                val tint = if (charge >= Ability.PURGE.cost) p.blocks[2] else if (charge >= Ability.REROLL.cost) p.blocks[5]
                    else if (charge >= Ability.ROTATE.cost) p.blocks[0] else p.subtext
                drawRoundRect(tint, Offset(x, 0f), Size(w * part, bar), corner)
            }
        }
        for (ability in Ability.entries) {
            val x = ability.cost / 5 * (w + gap) - gap / 2
            val on = charge >= ability.cost
            drawLine(if (on) p.text else p.faint, Offset(x, -1.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 2.dp.toPx())
            drawCircle(if (on) p.text else p.faint, 2.5.dp.toPx(), Offset(x, size.height - 2.5.dp.toPx()))
        }
    }
}

// Terminal and calendar bars

@Composable
private fun FinishedBar(session: GameSession) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyButton("RESULTS", { session.resultsHidden = false }, Modifier.weight(1f))
        KeyButton("PLAY AGAIN", session::playAgain, Modifier.weight(1f), KeyTone.PRIMARY)
    }
}

@Composable
private fun StaleDailyBar(session: GameSession) {
    val p = LocalPalette.current
    val date = session.staleDaily ?: return
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(p.card, RoundedCornerShape(12.dp))
        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("This is the ${date.short()} daily. A new one is ready.", style = Type.body, color = p.subtext,
            modifier = Modifier.weight(1f))
        KeyButton("PLAY TODAY", session::playAgain, tone = KeyTone.PRIMARY, height = 42.dp)
    }
}
