package dev.dyna.nullblock.ui.crystal

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dev.dyna.nullblock.crystal.*
import dev.dyna.nullblock.data.AppSettings
import dev.dyna.nullblock.data.JuiceLevel
import dev.dyna.nullblock.data.LiveHudMode
import dev.dyna.nullblock.ui.*
import dev.dyna.nullblock.ui.components.*
import dev.dyna.nullblock.ui.game.*
import dev.dyna.nullblock.ui.theme.LocalPalette
import dev.dyna.nullblock.ui.theme.Type

private val notches = Notches(CrystalAbility.SHATTER.cost, CrystalAbility.TRANSMUTE.cost)
private fun peak(hud: CrystalHud) = if (hud.maxDepth == 0) "–" else "${hud.maxDepth}×"

@Composable
fun CrystalScreen(session: CrystalSession, settings: AppSettings, onGame: (ActiveGame) -> Unit, onSeedSheet: () -> Unit,
    onNewRun: () -> Unit, modifier: Modifier = Modifier) {
    val engine = session.engine ?: return
    val hud = session.hud
    val mode = engine.info.mode
    val over = session.report != null
    val beating = session.report?.newBest == true || hud.moves > 0 && hud.score > session.priorBest
    val stage = LocalStage.current
    GameFrame(modifier, head = {
        GameHeader(ActiveGame.CRYSTAL, onGame, onSeedSheet, onNewRun)
        Segmented(CrystalMode.entries, mode, session::switchMode, Modifier.fillMaxWidth().padding(top = 5.dp), height = 34.dp,
            strong = true, fitted = true) { it.label }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { RollingScore(hud.score, engine.info.runId) }
            val left = hud.movesLeft
            if (left != null) MovesBadge(left, mode.moveBudget ?: left, over, engine.info.runId, settings.juice)
            else ChainBadge(hud.maxDepth, mode == CrystalMode.ZEN, engine.info.runId, settings.juice)
        }
        BestLine(session.best, beating) {
            if (settings.liveHud == LiveHudMode.MINIMAL)
                LiveStrip("SWAPS ${hud.validSwaps} · PEAK ${peak(hud)} · AVG ${pace(hud.avgThinkMs, 1)}")
        }
        if (settings.liveHud == LiveHudMode.NERD) TelemetryStrip(engine.info.seedCode, onSeedSheet) {
            StripCell("SWAPS", "${hud.validSwaps}", .87f)
            StripCell("MAX DEPTH", peak(hud), 1.42f)
            StripCell("CRAFTED", "${hud.crafted}", 1.14f)
            StripCell("MISSED", "${hud.missedCrafts}")
            StripCell("AVG", pace(hud.avgThinkMs))
        }
        if (mode == CrystalMode.BLITZ) {
            session.revision
            BlitzBar(session, mode.clockMs, engine.lastMove.timeBonusMs, hud.moves, Modifier.padding(top = 2.dp), badge = "1.5×")
        }
    }, foot = {
        // Tall phones have room to spare under a square board, and a wide window beside it. It keeps the run's trophies.
        val screen = LocalConfiguration.current
        if (stage.wide || mode != CrystalMode.ARCANE && (screen.screenHeightDp - screen.screenWidthDp) / stage.zoom >= 400) Shelf(hud)
        when {
            over && session.resultsHidden -> FinishedBar({ session.resultsHidden = false }, session::playAgain)
            mode == CrystalMode.ARCANE -> ArcanePanel(session, hud)
            mode == CrystalMode.ZEN -> ZenBar(engine.info.runId, "No limits, no clock", hud.moves > 0 && !over, session::forfeit)
            session.staleDaily != null -> StaleDailyBar(session.staleDaily?.short().orEmpty(), session::playAgain)
        }
        Spacer(Modifier.height(5.dp))
    }) { CrystalPlayfield(session, if (stage.wide) Modifier else Modifier.padding(top = 4.dp)) }
}

/** How far a badge jumps, by [JuiceLevel]. */
private val leaps = floatArrayOf(0f, .1f, .18f, .2f)

/**
 * One damped bounce each time [beat] climbs within a [run]: at most half a second of frames, then none.
 * A run that is opened, resumed or replaced never bounces, because its first beat is only where it stands.
 */
@Composable
private fun rememberLeap(run: String, beat: Int, juice: JuiceLevel): Animatable<Float, AnimationVector1D> {
    val leap = remember(run) { Animatable(0f) }
    val seen = remember(run) { intArrayOf(beat) }
    LaunchedEffect(run, beat) {
        val climbed = beat > seen[0]
        seen[0] = beat
        // The speed is chosen so that the first swing peaks at 1.
        if (climbed && juice != JuiceLevel.CALM) leap.animateTo(0f, spring(.4f, 600f), initialVelocity = 40f)
        else leap.snapTo(0f)
    }
    return leap
}

/**
 * The badge is one height in every mode, so switching modes moves nothing below it. Each time [beat]
 * climbs it jumps in place, as far as [juice] allows.
 */
@Composable
internal fun StatusBadge(name: String, value: String, tint: Color, live: Boolean, description: String, run: String, beat: Int,
    juice: JuiceLevel, meter: @Composable () -> Unit) {
    val p = LocalPalette.current
    val leap = rememberLeap(run, beat, juice)
    val ground = if (live) p.wash(tint, .2f) else p.card
    Row(
        Modifier.graphicsLayer {
            val scale = 1 + leaps[juice.ordinal] * leap.value
            scaleX = scale
            scaleY = scale
            if (juice == JuiceLevel.ARCADE) rotationZ = 3.5f * leap.value
            // It hangs at the right edge of the screen, so most of the growth goes left.
            transformOrigin = TransformOrigin(.8f, .5f)
        }.height(44.dp).background(ground, RoundedCornerShape(13.dp))
            .border(1.dp, if (live) tint.copy(alpha = .65f) else p.hairline, RoundedCornerShape(13.dp))
            .padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = description },
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(name, style = Type.tiny, color = if (live) p.text else p.subtext, maxLines = 1)
            meter()
        }
        Text(value, style = Type.hero, color = if (live) p.legible(tint, ground) else p.text, maxLines = 1)
    }
}

@Composable
private fun MovesBadge(left: Int, budget: Int, over: Boolean, run: String, juice: JuiceLevel) {
    val p = LocalPalette.current
    val tint = if (left <= 4) p.danger else if (left <= 8) p.warning else p.accent
    // Once at the warning, then with every one of the last four.
    val beat = if (over || left > 8) 0 else if (left > 4) 1 else 6 - left
    StatusBadge("Moves left", "$left", tint, left <= 8 && !over, if (left == 1) "1 move left" else "$left moves left", run, beat, juice) {
        Canvas(Modifier.size(width = 52.dp, height = 6.dp)) {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(p.raised, cornerRadius = round)
            if (left > 0) drawRoundRect(tint, size = Size(maxOf(size.height, size.width * left / budget), size.height),
                cornerRadius = round)
        }
    }
}

/** Without a move budget, the deepest chain is what there is to chase. */
@Composable
private fun ChainBadge(peak: Int, endless: Boolean, run: String, juice: JuiceLevel) {
    val p = LocalPalette.current
    StatusBadge(if (endless) "Endless · peak" else "Peak chain", if (peak == 0) "–" else "$peak×", p.accent, peak > 1,
        (if (endless) "Endless run. " else "") + "Peak chain $peak", run, maxOf(1, peak), juice) {
        Canvas(Modifier.size(width = 52.dp, height = 6.dp)) {
            val gap = 2.dp.toPx()
            val w = (size.width - 5 * gap) / 6
            for (i in 0 until 6) drawRoundRect(if (i < peak) p.accent else p.raised, Offset(i * (w + gap), 0f), Size(w, size.height),
                CornerRadius(1.5.dp.toPx()))
        }
    }
}

/** What this run has crafted so far, on the kind of tray Block keeps its pieces in. */
@Composable
private fun Shelf(hud: CrystalHud) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(72.dp).clearAndSetSemantics {
        contentDescription = "Crafted ${hud.beams} beams, ${hud.novas} novas, ${hud.prisms} prisms. ${hud.megaCombos} mega combos"
    }, Arrangement.spacedBy(8.dp)) {
        val slot = Modifier.weight(1f).fillMaxHeight()
        Trophy("Beam", hud.beams, slot) { CrystalGlyph(CrystalColor.SAPPHIRE, 34.dp, special = CrystalSpecial.BEAM_H) }
        Trophy("Nova", hud.novas, slot) { CrystalGlyph(CrystalColor.AMBER, 34.dp, special = CrystalSpecial.NOVA) }
        Trophy("Prism", hud.prisms, slot) { CrystalGlyph(CrystalColor.AMETHYST, 34.dp, special = CrystalSpecial.PRISM) }
        Trophy("Combo", hud.megaCombos, slot) { ComboGlyph(MegaComboKind.CROSS_CLEAVE, 28.dp) }
    }
}

@Composable
private fun Trophy(name: String, count: Int, modifier: Modifier, glyph: @Composable () -> Unit) {
    val p = LocalPalette.current
    val won = count > 0
    Column(modifier.background(p.card, RoundedCornerShape(13.dp))
        .border(1.dp, if (won) p.hairline else p.hairline.copy(alpha = .5f), RoundedCornerShape(13.dp)),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(Modifier.height(34.dp).alpha(if (won) 1f else .55f), Alignment.Center) { glyph() }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$count", style = Type.strong, color = if (won) p.text else p.faint, maxLines = 1, modifier = Modifier.alignByBaseline())
            Text(if (count == 1) name else name + "s", style = Type.label, color = p.subtext, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
        }
    }
}

// Arcane

/** As in Flux, one fixed-height line over the meter carries the aim, so arming never moves the board. */
@Composable
private fun ArcanePanel(session: CrystalSession, hud: CrystalHud) {
    val p = LocalPalette.current
    val aim = session.aim
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (aim != CrystalAim.NONE) StatusLine(
            if (aim == CrystalAim.SHATTER) "Tap any crystal to shatter it" else "Tap a plain crystal to transmute",
            p.wash(if (aim == CrystalAim.SHATTER) p.danger else p.accent, .2f), p.text) {
            SmallPill("CANCEL", { session.aimAt(CrystalAim.NONE) })
        } else Row(Modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Arcane surge", style = Type.strong, color = p.text, modifier = Modifier.weight(1f))
            Text("${hud.charge}", style = Type.stat, color = p.text)
            Text(" / ${CrystalFairnessSpec.maxCharge}", style = Type.label, color = p.subtext)
        }
        SurgeGauge(hud.charge, notches, if (hud.charge >= CrystalAbility.TRANSMUTE.cost) p.accent
            else if (hud.charge >= CrystalAbility.SHATTER.cost) p.danger else p.subtext)
        if (aim == CrystalAim.TRANSMUTE) Segmented(transmutations, session.transmuteTo, { session.transmuteTo = it },
            Modifier.fillMaxWidth(), height = 46.dp) {
            when (it) {
                null -> "AUTO"
                CrystalSpecial.BEAM_H -> "BEAM H"
                CrystalSpecial.BEAM_V -> "BEAM V"
                else -> it.name
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyButton("SHATTER", { session.aimAt(if (aim == CrystalAim.SHATTER) CrystalAim.NONE else CrystalAim.SHATTER) },
                Modifier.weight(1f), enabled = session.affords(CrystalAbility.SHATTER), height = 46.dp, icon = Glyph.SHATTER,
                detail = "${CrystalAbility.SHATTER.cost}", tint = p.danger)
            KeyButton("TRANSMUTE", { session.aimAt(CrystalAim.TRANSMUTE) }, Modifier.weight(1.2f),
                enabled = session.affords(CrystalAbility.TRANSMUTE), height = 46.dp, icon = Glyph.TRANSMUTE,
                detail = "${CrystalAbility.TRANSMUTE.cost}", tint = p.accent)
        }
    }
}

private val transmutations = listOf(null, CrystalSpecial.BEAM_H, CrystalSpecial.BEAM_V, CrystalSpecial.NOVA)
