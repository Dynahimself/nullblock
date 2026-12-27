package dev.dyna.nullblock.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.engine.FairnessSpec
import dev.dyna.nullblock.engine.GameMode
import dev.dyna.nullblock.flux.Ability
import dev.dyna.nullblock.flux.Axis
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.theme.LocalJuiceLevel
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.LocalTap
import dev.dyna.nullblock.ui.theme.Palette
import dev.dyna.nullblock.ui.theme.Type
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin

@Composable
fun GameScreen(session: GameSession, settings: AppSettings, onGame: (ActiveGame) -> Unit, onSeedSheet: () -> Unit,
    onNewRun: () -> Unit, modifier: Modifier = Modifier) {
    val engine = session.engine ?: return
    val hud = session.hud
    val mode = engine.info.mode
    GameFrame(modifier, head = {
        GameHeader(ActiveGame.BLOCK, onGame, onSeedSheet, onNewRun)
        Segmented(playableModes, mode, session::switchMode, Modifier.fillMaxWidth().padding(top = 5.dp), height = 34.dp,
            strong = true, fitted = true) { it.label }
        ScoreBlock(session, hud, settings.liveHud == LiveHudMode.MINIMAL)
        if (settings.liveHud == LiveHudMode.NERD) NerdStrip(hud, engine.info.seedCode, onSeedSheet)
        if (mode == GameMode.BLITZ) {
            // The revision is what tells this row that another move has landed.
            session.revision
            BlitzBar(session, FairnessSpec.blitzBankMs, engine.lastMove.timeBonusMs, hud.moves, Modifier.padding(top = 2.dp))
        }
    }, foot = {
        when {
            session.report != null && session.resultsHidden -> FinishedBar({ session.resultsHidden = false }, session::playAgain)
            mode == GameMode.FLUX -> SurgePanel(session, hud)
            mode == GameMode.ZEN -> ZenBar(engine.info.runId, when (hud.zenReliefs) {
                0 -> "No game over in Zen"
                1 -> "1 relief so far"
                else -> "${hud.zenReliefs} reliefs so far"
            }, hud.moves > 0 && session.report == null, session::forfeit)
            session.staleDaily != null -> StaleDailyBar(session.staleDaily?.short().orEmpty(), session::playAgain)
        }
        Spacer(Modifier.height(5.dp))
    }, beside = (PlayfieldGeometry.TRAY + 14).dp) {
        // Drawn above its neighbours: a lifted piece may cross into the header or the Surge panel.
        Playfield(session, settings, Modifier.zIndex(1f).then(if (LocalStage.current.wide) Modifier else Modifier.padding(top = 4.dp)))
    }
}

@Composable
private fun ScoreBlock(session: GameSession, hud: Hud, strip: Boolean) {
    val beating = hud.moves > 0 && hud.score > session.priorBest
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { RollingScore(hud.score, session.engine?.info?.runId) }
        StreakBadge(hud.streak, hud.window)
    }
    BestLine(session.best, beating) { if (strip) MinimalStrip(hud) }
}

/** The run on the table, so that what the header remembers of one run is never held against the next. */
internal val LocalRunId = compositionLocalOf<String?> { null }

/**
 * The best score and the live figures share one line, which buys the board its height. The moment a run
 * passes a best it had to beat, the new words grow and catch the light, once. Arriving at a run
 * that is already ahead, or beating nothing at all, is no such moment.
 */
@Composable
internal fun BestLine(best: Long, beating: Boolean, strip: @Composable () -> Unit) {
    val p = LocalPalette.current
    val run = LocalRunId.current
    val juice = HudJuice.of(LocalJuiceLevel.current)
    val toBeat = remember(run) { if (beating) 0L else best }
    val pulse = remember(run) { Animatable(0f) }
    LaunchedEffect(run, beating) {
        if (beating && toBeat > 0 && juice.best > 0f) {
            pulse.animateTo(1f, tween(HudJuice.BEST_MS, easing = LinearEasing))
            pulse.snapTo(0f)
        }
    }
    val band = with(LocalDensity.current) { 34.dp.toPx() }
    // White light would wash gold words off a pale page, so there the glint is the accent.
    val glint = remember(p, band) {
        val light = if (p.isLight) p.legible(p.accent, p.base) else p.specular
        Brush.horizontalGradient(0f to light.copy(alpha = 0f), .5f to light, 1f to light.copy(alpha = 0f), startX = 0f, endX = band)
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp).height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Text(if (beating) "New best" else if (best > 0) "Best ${grouped(best)}" else "First run", style = Type.strong,
                color = if (beating) p.legible(p.warning, p.base) else p.subtext, maxLines = 1, modifier = Modifier.graphicsLayer {
                    val t = pulse.value
                    val size = 1f + juice.best * sin(t * PI.toFloat())
                    scaleX = size
                    scaleY = size
                    transformOrigin = TransformOrigin(0f, .5f)
                }.drawWithCache {
                    val all = Rect(Offset.Zero, size)
                    val sheet = Paint()
                    onDrawWithContent {
                        val t = pulse.value
                        // The light falls on the letters alone, so for as long as it shines they get a sheet of their own.
                        if (t > 0f) drawContext.canvas.saveLayer(all, sheet)
                        drawContent()
                        if (t > 0f) {
                            translate(left = t * (size.width + band) - band) {
                                drawRect(glint, size = Size(band, size.height), blendMode = BlendMode.SrcAtop)
                            }
                            drawContext.canvas.restore()
                        }
                    }
                })
        }
        strip()
    }
}

/**
 * Counts up for a moment after a change, then stops. A new run snaps instead of counting down. Points
 * won also bounce the figure and, at its liveliest, gild it for a moment. All of that is drawing: the
 * only thing composed on the way is the number itself.
 */
@Composable
internal fun RollingScore(score: Long, runId: String?) {
    val p = LocalPalette.current
    val level = LocalJuiceLevel.current
    val scope = rememberCoroutineScope()
    val shown = remember(runId) { Animatable(score.toFloat()) }
    val bounce = remember(runId) { Strike() }
    val gilt = remember(runId) { Animatable(0f) }
    LaunchedEffect(runId, score) {
        val next = score.toFloat()
        if (shown.value == next) return@LaunchedEffect
        if (next > shown.value) {
            // Outside this effect, so that points on top of points never leave a figure hanging in mid-air.
            val juice = HudJuice.of(level)
            if (juice.score != null) scope.launch { bounce.hit(juice.score) }
            if (juice.gildMs > 0) scope.launch {
                gilt.snapTo(1f)
                gilt.animateTo(0f, tween(juice.gildMs))
            }
        }
        shown.animateTo(next, tween(HudJuice.of(level).rollMs, easing = LinearOutSlowInEasing))
    }
    // Float steps are exact to 16.7 million. Above that, only the settled value matters.
    val value by remember(shown, score) {
        derivedStateOf { if (shown.isRunning) shown.value.roundToLong() else score }
    }
    val description = remember(score) { "Score ${grouped(score)}" }
    val ink = remember(p, gilt) {
        val gold = p.legible(p.warning, p.base)
        ColorProducer { if (gilt.value == 0f) p.text else lerp(p.text, gold, gilt.value) }
    }
    BasicText(grouped(value), Modifier.clearAndSetSemantics { contentDescription = description }.bouncing(bounce), Type.score,
        maxLines = 1, color = ink)
}

/** Scales with [spring] from the left edge, and never past the room there is, so long figures stay out of what stands beside them. */
private fun Modifier.bouncing(spring: Strike) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {
        placeable.placeWithLayer(0, 0) {
            val room = constraints.maxWidth / placeable.width.coerceAtLeast(1).toFloat()
            val size = min(1f + spring.value, max(1f, room))
            scaleX = size
            scaleY = size
            transformOrigin = TransformOrigin(0f, .5f)
        }
    }
}

/** Every step up of the streak pops the badge and lights its rim, once. At its liveliest a warm gleam runs along the rim too. */
@Composable
private fun StreakBadge(streak: Int, window: Int) {
    val p = LocalPalette.current
    val run = LocalRunId.current
    val level = LocalJuiceLevel.current
    val scope = rememberCoroutineScope()
    val bounce = remember(run) { Strike() }
    val glow = remember(run) { Animatable(0f) }
    val last = remember(run) { intArrayOf(streak) }
    LaunchedEffect(run, streak) {
        val rose = streak > last[0]
        last[0] = streak
        val juice = HudJuice.of(level)
        if (rose && juice.streak != null) {
            scope.launch { bounce.hit(juice.streak) }
            scope.launch {
                glow.snapTo(1f)
                glow.animateTo(0f, tween(juice.glowMs, easing = LinearEasing))
            }
        }
    }
    val rim = with(LocalDensity.current) { remember(this) { Stroke(2.5.dp.toPx()) } }
    val wide = with(LocalDensity.current) { 64.dp.toPx() }
    val gleam = remember(p, wide) {
        val light = p.core(p.ember)
        Brush.horizontalGradient(0f to light.copy(alpha = 0f), .5f to light, 1f to light.copy(alpha = 0f), startX = 0f, endX = wide)
    }
    val live = streak > 0
    val ground = if (live) p.wash(p.accent, .2f) else p.card
    Row(
        Modifier.graphicsLayer {
            scaleX = 1f + bounce.value
            scaleY = 1f + bounce.value
            if (level == JuiceLevel.ARCADE) {
                rotationZ = -18 * bounce.value
                // It hangs at the right edge of the screen, so most of the growth goes left.
                transformOrigin = TransformOrigin(.8f, .5f)
            }
        }.drawWithContent {
            drawContent()
            if (glow.value > 0f) rimLight(glow.value, p, rim, if (level >= JuiceLevel.JUICY) gleam else null, wide)
        }.height(44.dp).background(ground, RoundedCornerShape(13.dp))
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
        Text(if (live) "×$streak" else "–", style = Type.hero, color = if (live) p.legible(p.accent, ground) else p.faint)
    }
}

/** The badge's rim, lit and leaving it as [glow] falls from one to zero. A [gleam] runs along it as well, [wide] pixels from end to end. */
private fun DrawScope.rimLight(glow: Float, p: Palette, rim: Stroke, gleam: Brush?, wide: Float) {
    val out = 5.dp.toPx() * (1 - glow)
    val round = CornerRadius(13.dp.toPx() + out)
    drawRoundRect(if (gleam != null) p.warning else p.accent, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), round, rim,
        alpha = glow * if (gleam != null) 1f else .8f)
    if (gleam == null) return
    // The rim stays where it is. Only the light moves.
    val left = (1 - glow) * (size.width + wide) - wide
    translate(left) { drawRoundRect(gleam, Offset(-left, 0f), size, CornerRadius(13.dp.toPx()), style = rim) }
}

@Composable
private fun MinimalStrip(hud: Hud) {
    LiveStrip("OCC ${(hud.occupancy * 100 + 32) / 64}% · HOLES ${hud.holes} · AVG ${pace(hud.avgThinkMs, 1)}")
}

/** The one-line HUD, in either game. */
@Composable
internal fun LiveStrip(text: String) {
    val p = LocalPalette.current
    Row(
        Modifier.height(24.dp).background(p.card, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { Text(text, style = stripStyle, color = p.subtext, maxLines = 1, softWrap = false) }
}

private val stripStyle = Type.monoTiny.copy(fontSize = 11.sp)

@Composable
private fun NerdStrip(hud: Hud, seed: String, onSeed: () -> Unit) = TelemetryStrip(seed, onSeed) {
    val p = LocalPalette.current
    StripCell("OCC", "${hud.occupancy}/64", 1.15f)
    StripCell("HOLES", "${hud.holes}")
    StripCell("ROUGH", "${hud.roughness}")
    Column(Modifier.weight(1f)) {
        // The square is drawn: as a character it looks like a missing glyph.
        Row(Modifier.clearAndSetSemantics { contentDescription = "MAX□" }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("MAX", style = Type.monoTiny, color = p.subtext, maxLines = 1)
            Box(Modifier.size(8.dp).background(p.accent.copy(alpha = .3f), RoundedCornerShape(2.dp))
                .border(1.dp, p.accent, RoundedCornerShape(2.dp)))
        }
        Text("${hud.maxSquare}×${hud.maxSquare}", style = Type.mono, color = p.text, maxLines = 1)
    }
    StripCell("AVG", pace(hud.avgThinkMs), 1.15f)
}

/** Every live figure in one row, with the seed at its end. */
@Composable
internal fun TelemetryStrip(seed: String, onSeed: () -> Unit, cells: @Composable RowScope.() -> Unit) {
    val p = LocalPalette.current
    val tap = LocalTap.current
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).background(p.card)
            .border(1.dp, p.hairline, RoundedCornerShape(10.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        cells()
        Column(Modifier.fillMaxHeight().background(p.surface).clickable(role = Role.Button, onClickLabel = "Inspect seed") {
            tap()
            onSeed()
        }.padding(horizontal = 10.dp), verticalArrangement = Arrangement.Center) {
            Text("SEED", style = Type.monoTiny, color = p.subtext)
            Text(seed.take(7) + "…", style = Type.mono, color = p.legible(p.accent, p.surface), maxLines = 1)
        }
    }
}

@Composable
internal fun RowScope.StripCell(name: String, value: String, weight: Float = 1f, tint: Color? = null) {
    val p = LocalPalette.current
    Column(Modifier.weight(weight)) {
        Text(name, style = Type.monoTiny, color = p.subtext, maxLines = 1, softWrap = false)
        Text(value, style = Type.mono, color = tint ?: p.text, maxLines = 1, softWrap = false)
    }
}

// Flux

/** One fixed-height status line over the meter, so rescue and aiming never move the board. */
@Composable
private fun SurgePanel(session: GameSession, hud: Hud) {
    val p = LocalPalette.current
    val aiming = session.targeting
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        when {
            aiming != Targeting.NONE -> StatusLine(
                if (aiming == Targeting.ROTATE) "Tap a piece to rotate 90°"
                else "Tap a ${if (session.purgeAxis == Axis.ROW) "row" else "column"} to aim. " +
                    "${session.fill(session.purgeAxis, session.purgeIndex)} blocks here",
                p.wash(p.accent, .18f), p.text) {
                SmallPill("CANCEL", { session.aim(Targeting.NONE) })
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

private val notches = Notches(Ability.ROTATE.cost, Ability.REROLL.cost, Ability.PURGE.cost)

/** What each ability costs. A stable type, so a move that leaves the charge alone skips the gauge. */
@Immutable
internal class Notches(vararg val costs: Int)

@Composable
private fun SurgeMeter(charge: Int) {
    val p = LocalPalette.current
    SurgeGauge(charge, notches, if (charge >= Ability.PURGE.cost) p.blocks[2]
        else if (charge >= Ability.REROLL.cost) p.blocks[5] else if (charge >= Ability.ROTATE.cost) p.blocks[0] else p.subtext)
}

/** Twenty five-point segments with a notch at each of [notches], where an ability becomes affordable. */
@Composable
internal fun SurgeGauge(charge: Int, notches: Notches, tint: Color) {
    val p = LocalPalette.current
    Canvas(Modifier.fillMaxWidth().height(17.dp).clearAndSetSemantics { contentDescription = "Surge $charge of 100" }) {
        val gap = 2.dp.toPx()
        val bar = 10.dp.toPx()
        val w = (size.width - 19 * gap) / 20
        val corner = CornerRadius(2.5.dp.toPx())
        for (i in 0 until 20) {
            val x = i * (w + gap)
            drawRoundRect(p.surface, Offset(x, 0f), Size(w, bar), corner)
            val part = ((charge - i * 5) / 5f).coerceIn(0f, 1f)
            if (part > 0f) drawRoundRect(tint, Offset(x, 0f), Size(w * part, bar), corner)
        }
        for (cost in notches.costs) {
            val x = cost / 5 * (w + gap) - gap / 2
            val on = charge >= cost
            drawLine(if (on) p.text else p.faint, Offset(x, -1.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 2.dp.toPx())
            drawCircle(if (on) p.text else p.faint, 2.5.dp.toPx(), Offset(x, size.height - 2.5.dp.toPx()))
        }
    }
}

// Terminal and calendar bars

@Composable
internal fun FinishedBar(onResults: () -> Unit, onPlayAgain: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyButton("RESULTS", onResults, Modifier.weight(1f))
        KeyButton("PLAY AGAIN", onPlayAgain, Modifier.weight(1f), KeyTone.PRIMARY)
    }
}

@Composable
internal fun StaleDailyBar(day: String, onPlayToday: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(p.card, RoundedCornerShape(12.dp))
        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("This is the $day daily. A new one is ready.", style = Type.body, color = p.subtext,
            modifier = Modifier.weight(1f))
        KeyButton("PLAY TODAY", onPlayToday, tone = KeyTone.PRIMARY, height = 42.dp)
    }
}
